package com.music.myusiq.utils

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.music.myusiq.utils.AppLog as Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class CloudMetadata(
    val album: String?,
    val year: String?,
    val genre: String?,
    val artworkUrl: String?,
    val foundArtist: String? = null,
    val foundTitle: String? = null,
    val lyrics: String? = null,
    val matchConfidence: Double = 1.0,
    val durationMs: Long? = null,
    /** Provider's short audio preview, used to verify the recording's waveform. */
    val previewUrl: String? = null,
    /** True when spectral-chroma alignment confirmed this is the local recording. */
    val audioVerified: Boolean = false,
)

object CloudMetadataResolver {

    // Single pooled HTTP client shared by every provider; connection reuse
    // across the Janitor's many lookups beats per-call HttpURLConnections
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    /** GET returning the body on 2xx, null otherwise (callers log their own context). */
    private fun httpGet(url: String, headers: Map<String, String> = emptyMap()): String? {
        // Offline only: every Janitor/lyrics/art lookup goes through this call.
        if (!OfflineGate.networkAllowed()) return null
        return try {
            val request = Request.Builder().url(url).apply {
                headers.forEach { (k, v) -> header(k, v) }
            }.build()
            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        } catch (e: Exception) {
            Log.d("CloudMetadata", "HTTP GET failed for '$url': ${e.message}")
            null
        }
    }

    /**
     * Fills the blank fields of [primary] from [extra]. A field the primary
     * source already has is never overwritten, so merging an iTunes match with
     * a MusicBrainz lookup keeps the best value from each.
     */
    fun mergeMetadata(primary: CloudMetadata, extra: CloudMetadata?): CloudMetadata {
        if (extra == null) return primary
        fun present(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }
        return primary.copy(
            album = present(primary.album) ?: present(extra.album),
            year = present(primary.year) ?: present(extra.year),
            genre = present(primary.genre) ?: present(extra.genre),
            artworkUrl = present(primary.artworkUrl) ?: present(extra.artworkUrl),
            foundArtist = present(primary.foundArtist) ?: present(extra.foundArtist),
            foundTitle = present(primary.foundTitle) ?: present(extra.foundTitle),
            lyrics = present(primary.lyrics) ?: present(extra.lyrics),
            durationMs = primary.durationMs ?: extra.durationMs,
            previewUrl = present(primary.previewUrl) ?: present(extra.previewUrl),
        )
    }

    /** True when a provider left a field that another provider may know. */
    fun needsEnrichment(meta: CloudMetadata): Boolean =
        meta.foundTitle.isNullOrBlank() ||
            meta.foundArtist.isNullOrBlank() ||
            meta.album.isNullOrBlank() ||
            meta.year.isNullOrBlank() ||
            meta.genre.isNullOrBlank() ||
            meta.artworkUrl.isNullOrBlank()

    private val enrichmentCache = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, CloudMetadata>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CloudMetadata>?): Boolean =
                size > 256
        }
    )

    /**
     * Fills every missing field (year, genre, album, cover) for a candidate by
     * asking the other providers for the same title and artist. iTunes returns
     * all four, MusicBrainz adds year/genre/album, and Deezer adds album/cover.
     */
    suspend fun enrich(
        meta: CloudMetadata,
        fallbackTitle: String = "",
        fallbackArtist: String = "",
    ): CloudMetadata {
        if (!needsEnrichment(meta)) return meta
        val title = meta.foundTitle?.takeIf { it.isNotBlank() } ?: fallbackTitle.trim()
        if (title.isBlank()) return meta
        val artistKey = meta.foundArtist?.trim().orEmpty()
        val key = "${title.lowercase()}|${artistKey.lowercase()}"
        synchronized(enrichmentCache) {
            enrichmentCache[key]?.let { cached -> return mergeMetadata(meta, cached) }
        }
        return withContext(Dispatchers.IO) {
            val full = enrichBlocking(meta, title, artistKey.ifBlank { fallbackArtist.trim() })
            synchronized(enrichmentCache) { enrichmentCache[key] = full }
            mergeMetadata(meta, full)
        }
    }

    /** Blocking enrichment (call from an IO context or from [enrich]). */
    private fun enrichBlocking(meta: CloudMetadata, fallbackTitle: String = "", fallbackArtist: String = ""): CloudMetadata {
        val title = meta.foundTitle?.takeIf { it.isNotBlank() } ?: fallbackTitle.trim()
        if (title.isBlank()) return meta
        val artist = meta.foundArtist?.takeIf { it.isNotBlank() } ?: fallbackArtist.trim()
        val query = if (artist.isNotBlank()) "$artist $title" else title
        var out = meta

        fun missingCore(): Boolean =
            out.year.isNullOrBlank() || out.genre.isNullOrBlank() || out.album.isNullOrBlank()
        fun missingArt(): Boolean = out.artworkUrl.isNullOrBlank()

        if (missingCore() || missingArt()) {
            fetchItunesMetadata(query, title, artist)?.let { out = mergeMetadata(out, it) }
        }
        if (missingCore() || missingArt()) {
            try {
                enforceRateLimit(150L)
                val india = searchiTunes(query, title, artist, country = "IN")
                    .filter { isAcceptableMatch(title, artist, it.foundTitle ?: "", it.foundArtist ?: "") }
                    .maxByOrNull { it.matchConfidence }
                if (india != null) out = mergeMetadata(out, india)
            } catch (_: Exception) {}
        }
        if (missingCore()) {
            fetchMusicBrainzMetadata(title, artist)?.let { out = mergeMetadata(out, it) }
        }
        if (missingArt() || out.album.isNullOrBlank()) {
            fetchDeezerMetadata(query, title, artist)?.let { out = mergeMetadata(out, it) }
        }
        return out
    }

    fun extractOfflineFallbackMetadata(path: String, originalTitle: String, originalArtist: String, originalAlbum: String): CloudMetadata {
        val file = File(path)
        val fileNameWithoutExt = file.nameWithoutExtension
        val parentDir = file.parentFile?.name ?: ""
        val grandParentDir = file.parentFile?.parentFile?.name ?: ""

        var fallbackTitle = originalTitle
        var fallbackArtist = if (!isGenericArtist(originalArtist)) originalArtist else ""
        var fallbackAlbum = if (!ArtworkUtils.isGenericAlbum(originalAlbum)) originalAlbum else ""

        if (fileNameWithoutExt.contains(" - ")) {
            val parts = fileNameWithoutExt.split(" - ", limit = 2)
            if (parts.size == 2) {
                if (fallbackArtist.isBlank()) fallbackArtist = parts[0].trim()
                fallbackTitle = parts[1].trim()
            }
        } else if (fileNameWithoutExt.contains("_") && !fileNameWithoutExt.contains(" ")) {
            val parts = fileNameWithoutExt.split("_", limit = 2)
            if (parts.size == 2) {
                if (fallbackArtist.isBlank()) fallbackArtist = parts[0].replace(".", " ").trim()
                fallbackTitle = parts[1].replace(".", " ").trim()
            }
        }

        if (fallbackAlbum.isBlank() && parentDir.isNotBlank() && !ArtworkUtils.isGenericAlbum(parentDir)) {
            fallbackAlbum = parentDir
        }
        if (fallbackArtist.isBlank() && grandParentDir.isNotBlank() && !ArtworkUtils.isGenericAlbum(grandParentDir)) {
            fallbackArtist = grandParentDir
        }

        val cleanedTitle = YouTubeTitleCleaner.cleanTitle(fallbackTitle).ifBlank { fileNameWithoutExt }
        val cleanedArtist = YouTubeTitleCleaner.cleanArtist(fallbackArtist)
        val cleanedAlbum = YouTubeTitleCleaner.cleanAlbum(fallbackAlbum)

        return CloudMetadata(
            album = cleanedAlbum,
            year = null,
            genre = null,
            artworkUrl = null,
            foundArtist = cleanedArtist,
            foundTitle = cleanedTitle,
            matchConfidence = 0.50
        )
    }

    fun cleanArtist(artist: String): String {
        val cleaned = YouTubeTitleCleaner.cleanArtist(artist)
        return if (cleaned == "Unknown Artist") "" else cleaned
    }

    fun isGenericArtist(artist: String): Boolean {
        return YouTubeTitleCleaner.isGenericArtistName(artist)
    }

    private val rateLimiterLock = Any()
    private var lastRequestTimestamp = 0L

    private fun enforceRateLimit(minDelayMs: Long = 150L) {
        synchronized(rateLimiterLock) {
            val now = System.currentTimeMillis()
            val elapsed = now - lastRequestTimestamp
            if (elapsed < minDelayMs) {
                try {
                    Thread.sleep(minDelayMs - elapsed)
                } catch (_: Exception) {}
            }
            lastRequestTimestamp = System.currentTimeMillis()
        }
    }

    internal fun normalizeForMatching(str: String): String {
        return str.lowercase(java.util.Locale.ROOT)
            .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    /**
     * Recording-version qualifiers ("unplugged", "live", "remix", "slowed",
     * ...). Two titles with different sets describe different recordings even
     * when one title is a prefix of the other, so they must never be merged
     * or treated as the same match.
     */
    private val VERSION_QUALIFIERS: List<Pair<Regex, String>> = listOf(
        Regex("""\bunplugged\b""") to "unplugged",
        Regex("""\bacoustic\b""") to "acoustic",
        Regex("""\blive\b""") to "live",
        Regex("""\bremix(?:ed)?\b""") to "remix",
        Regex("""\binstrumental\b""") to "instrumental",
        Regex("""\bkaraoke\b""") to "karaoke",
        Regex("""\bcover\b""") to "cover",
        Regex("""\breprise\b""") to "reprise",
        Regex("""\bdemo\b""") to "demo",
        Regex("""\borchestral\b|\bsymphonic\b""") to "orchestral",
        Regex("""\b8d\b""") to "8d",
        Regex("""\bsped\s*up\b|\bspeed\s*up\b""") to "spedup",
        Regex("""\bslowed\b""") to "slowed",
        Regex("""\breverb\b""") to "reverb",
        Regex("""\bnightcore\b""") to "nightcore",
        Regex("""\bextended\b""") to "extended",
        Regex("""\bradio\s+edit\b|\bedit\b""") to "edit",
        Regex("""\bmashup\b|\bmedley\b""") to "mashup",
        Regex("""\bbass\s+boosted\b""") to "bassboosted",
        Regex("""\blo\s*fi\b""") to "lofi",
        Regex("""\ba\s*cappella\b|\bacapella\b""") to "acapella",
        Regex("""\bflute\b""") to "flute",
        Regex("""\bpiano\b""") to "piano",
        Regex("""\bviolin\b""") to "violin",
        Regex("""\bfemale\b""") to "female",
        Regex("""\bmale\b""") to "male",
    )

    /** Canonical version qualifiers present in [text]; empty for a plain title. */
    internal fun versionQualifiers(text: String): Set<String> {
        val norm = normalizeForMatching(text)
        if (norm.isBlank()) return emptySet()
        val found = mutableSetOf<String>()
        for ((regex, tag) in VERSION_QUALIFIERS) {
            if (regex.containsMatchIn(norm)) found.add(tag)
        }
        return found
    }

    /**
     * Title or album text with parenthetical tags (source, language, year)
     * and recording-version qualifiers removed, normalised to lowercase words.
     */
    internal fun baseTitle(text: String): String {
        val withoutParens = text.replace(Regex("""[\(\[\{].*?[\)\]\}]"""), " ")
        var norm = normalizeForMatching(withoutParens)
        for ((regex, _) in VERSION_QUALIFIERS) {
            norm = regex.replace(norm, " ")
        }
        return norm.replace(Regex("""\s+"""), " ").trim()
    }

    /**
     * Loose "same song, possibly another recording version" check used only
     * alongside a verified waveform. Compares base titles so "Alaakaa Loova
     * Unplugged (From ...)" and "Alaakaa Loova (From ...) [Tamil]" agree,
     * while unrelated songs still do not.
     */
    internal fun baseCompatible(a: String, b: String): Boolean {
        val baseA = baseTitle(a)
        val baseB = baseTitle(b)
        if (baseA.isBlank() || baseB.isBlank()) return false
        if (baseA == baseB) return true

        val tokensA = baseA.split(" ").filter { it.isNotBlank() }.toSet()
        val tokensB = baseB.split(" ").filter { it.isNotBlank() }.toSet()
        if (tokensA.isEmpty() || tokensB.isEmpty()) return false
        val intersection = tokensA.intersect(tokensB).size.toDouble()
        val minSize = minOf(tokensA.size, tokensB.size).toDouble()
        if (minSize <= 0.0) return false

        // A single shared word ("Love", "Intro") is not evidence that two
        // titles describe the same song: require at least two shared words.
        if (intersection < 2.0) return false
        val containment = intersection / minSize
        val contains = baseA.length >= 4 && baseB.length >= 4 &&
            (baseA.contains(baseB) || baseB.contains(baseA))
        return containment >= 0.75 || contains || calculateTokenSimilarity(baseA, baseB) >= 0.45
    }

    private val LANGUAGE_MARKERS = setOf(
        "tamil", "telugu", "hindi", "malayalam", "kannada", "english",
        "bengali", "marathi", "punjabi", "gujarati", "odia", "urdu",
    )

    private fun languageMarkers(text: String): Set<String> =
        normalizeForMatching(text)
            .split(" ")
            .filter { it in LANGUAGE_MARKERS }
            .toSet()

    /**
     * Album context for an audio-identified replacement. The track's title
     * may be wrong, so the album is the remaining text anchor; require a near
     * exact album (ignoring punctuation) in the same recording version and
     * language so a Telugu/Hindi soundtrack or another release cannot slip in.
     */
    internal fun sameAlbumForAudioReplacement(localAlbum: String, candidateAlbum: String?): Boolean {
        if (localAlbum.isBlank() || ArtworkUtils.isGenericAlbum(localAlbum)) return false
        if (candidateAlbum.isNullOrBlank() || ArtworkUtils.isGenericAlbum(candidateAlbum)) return false
        if (languageMarkers(localAlbum) != languageMarkers(candidateAlbum)) return false
        if (versionQualifiers(localAlbum) != versionQualifiers(candidateAlbum)) return false
        // The title cleaner removes parentheticals such as
        // "(Original Motion Picture Soundtrack)" from the local album before
        // searching, while providers return the full name. Compare the album
        // core after those tags, keeping the language/version checks above.
        fun albumCore(text: String): String =
            normalizeForMatching(text.replace(Regex("""[\(\[\{].*?[\)\]\}]"""), " "))
                .replace(Regex("""\s+"""), " ")
                .trim()
        val localCore = albumCore(localAlbum)
        val candidateCore = albumCore(candidateAlbum)
        if (localCore.isBlank() || candidateCore.isBlank()) return false
        if (localCore == candidateCore) return true
        return calculateTokenSimilarity(localCore, candidateCore) >= 0.85
    }

    internal fun calculateTokenSimilarity(s1: String, s2: String): Double {
        val norm1 = normalizeForMatching(s1)
        val norm2 = normalizeForMatching(s2)
        if (norm1 == norm2) return 1.0
        if (norm1.isBlank() || norm2.isBlank()) return 0.0

        val tokens1 = norm1.split(" ").filter { it.isNotBlank() }.toSet()
        val tokens2 = norm2.split(" ").filter { it.isNotBlank() }.toSet()

        if (tokens1.isEmpty() || tokens2.isEmpty()) return 0.0

        val intersection = tokens1.intersect(tokens2).size.toDouble()
        val union = tokens1.union(tokens2).size.toDouble()
        val jaccard = if (union > 0) intersection / union else 0.0

        // Containment is only a full-title match when both sides name the
        // same recording version. "Alaakaa Loova Unplugged" must not score
        // 0.8 against the plain "Alaakaa Loova".
        val sameVersion = versionQualifiers(s1) == versionQualifiers(s2)
        val containsScore = if (sameVersion && norm1.length >= 4 && norm2.length >= 4 &&
            (norm1.contains(norm2) || norm2.contains(norm1))
        ) 0.8 else 0.0

        return maxOf(jaccard, containsScore)
    }

    fun isAcceptableMatch(
        cleanTitle: String,
        cleanArtist: String,
        candidateTitle: String,
        candidateArtist: String,
        cleanAlbum: String = "",
        candidateAlbum: String = "",
        /**
         * Relaxes recording-version/album-qualifier checks. Only the Janitor's
         * caller may set this, and only for candidates whose audio waveform
         * has been verified against the local track.
         */
        ignoreVersion: Boolean = false,
    ): Boolean {
        val pureTitle = if (cleanTitle.contains(" - ")) cleanTitle.substringAfter(" - ").trim() else cleanTitle
        val pureArtist = if (cleanArtist.isBlank() && cleanTitle.contains(" - ")) cleanTitle.substringBefore(" - ").trim() else cleanArtist

        val normCleanTitle = normalizeForMatching(pureTitle)
        val normCleanArtist = normalizeForMatching(pureArtist)
        val normCandArtist = normalizeForMatching(candidateArtist)

        // Different recording versions are different releases: never accept
        // an Unplugged/Live/Remix/etc. candidate for a plain title (or the
        // other way around), regardless of how similar the title text is.
        if (!ignoreVersion && versionQualifiers(pureTitle) != versionQualifiers(candidateTitle)) return false

        val strictTitleScore = calculateTokenSimilarity(pureTitle, candidateTitle)
        val titleScore = if (ignoreVersion && baseCompatible(pureTitle, candidateTitle)) {
            maxOf(strictTitleScore, 0.8)
        } else {
            strictTitleScore
        }
        val artistScore = calculateTokenSimilarity(pureArtist, candidateArtist)

        val hasCleanAlbum = cleanAlbum.isNotBlank() && !ArtworkUtils.isGenericAlbum(cleanAlbum)
        val hasCandAlbum = candidateAlbum.isNotBlank() && !ArtworkUtils.isGenericAlbum(candidateAlbum)

        if (hasCleanAlbum && hasCandAlbum) {
            if (!ignoreVersion && versionQualifiers(cleanAlbum) != versionQualifiers(candidateAlbum)) return false
            val albumSim = calculateTokenSimilarity(cleanAlbum, candidateAlbum)
            val relaxedAlbumOk = ignoreVersion && baseCompatible(cleanAlbum, candidateAlbum)
            if (albumSim < 0.35 && !relaxedAlbumOk) {
                return false // Album mismatch -> would attach the wrong album and artwork
            }
        }

        val isGenericTitleLocal = normCleanTitle.matches(Regex("(?i)^(track|audio|sound|recording)[_\\s\\-]*\\d*$")) || normCleanTitle.length < 3
        val isGenericArtistLocal = isGenericArtist(pureArtist) || normCleanArtist.isBlank()

        // 1. Reject if local title is generic and artist is generic
        if (isGenericTitleLocal && isGenericArtistLocal) {
            return false
        }

        // 2. If local artist is known, candidate artist MUST match local artist
        if (!isGenericArtistLocal) {
            val artistMatches = artistScore >= 0.35 ||
                    (normCandArtist.isNotBlank() && normCleanArtist.isNotBlank() && (normCandArtist.contains(normCleanArtist) || normCleanArtist.contains(normCandArtist)))

            if (!artistMatches) return false

            return titleScore >= 0.45
        }

        // 3. Local artist is unknown/generic, but local title is specific
        return titleScore >= 0.55
    }

    suspend fun resolve(title: String, artist: String): CloudMetadata? {
        return withContext(Dispatchers.IO) {
            try {
                val (extractedArtist, extractedTitle) = YouTubeTitleCleaner.cleanAndSplit(title)
                val cleanTitle = extractedTitle.ifBlank { YouTubeTitleCleaner.cleanTitle(title) }
                val cleanArtist = if (!isGenericArtist(artist)) {
                    artist
                } else if (extractedArtist != "Unknown Artist" && !isGenericArtist(extractedArtist)) {
                    extractedArtist
                } else ""

                var metadata: CloudMetadata? = null

                // 1. Try search with cleanArtist + cleanTitle
                if (cleanArtist.isNotBlank()) {
                    val queryTerm = "$cleanArtist $cleanTitle"
                    metadata = fetchItunesMetadata(queryTerm, cleanTitle, cleanArtist)
                        ?: fetchDeezerMetadata(queryTerm, cleanTitle, cleanArtist)
                        ?: fetchMusicBrainzMetadata(cleanTitle, cleanArtist)
                }

                // 2. Fallback: Search with cleanTitle alone
                if (metadata == null && cleanTitle.isNotBlank()) {
                    metadata = fetchItunesMetadata(cleanTitle, cleanTitle, cleanArtist)
                        ?: fetchDeezerMetadata(cleanTitle, cleanTitle, cleanArtist)
                        ?: fetchMusicBrainzMetadata(cleanTitle, cleanArtist)
                }

                // 3. Last fallback: Search raw clean title
                if (metadata == null) {
                    val rawClean = title.replace(Regex("(?i)\\.mp3|\\.m4a|\\.flac|\\.wav|\\.aac|\\.ogg|\\.wma"), "").trim()
                    if (rawClean.isNotBlank() && rawClean != cleanTitle) {
                        metadata = fetchItunesMetadata(rawClean, cleanTitle, cleanArtist)
                            ?: fetchDeezerMetadata(rawClean, cleanTitle, cleanArtist)
                            ?: fetchMusicBrainzMetadata(rawClean, cleanArtist)
                    }
                }

                // No lyrics fetch here: the review sheet has no field for them,
                // so every match spent a request on a payload that was thrown
                // away. Lyrics come from files already on the phone.
                metadata?.let { enrichBlocking(it, cleanTitle, cleanArtist) }
            } catch (e: Exception) {
                Log.e("CloudMetadata", "Error resolving metadata for $title", e)
                null
            }
        }
    }

    // ------------------------------------------------------ provider payloads
    // Payloads come from public endpoints, so every field is read defensively:
    // a missing/wrong-typed field, a non-object root or an HTML error page
    // yields null/empty instead of throwing. Parsing is pure and internal so
    // unit tests can feed real payloads without a network.

    private const val MAX_PROVIDER_PAYLOAD_CHARS = 2_000_000

    private fun parseObject(body: String): JsonObject? {
        if (body.isBlank() || body.length > MAX_PROVIDER_PAYLOAD_CHARS) return null
        return runCatching {
            JsonParser.parseString(body).takeIf { it.isJsonObject }?.asJsonObject
        }.getOrNull()
    }

    private fun JsonObject?.string(name: String): String? =
        this?.get(name)?.takeIf { it.isJsonPrimitive }
            ?.let { runCatching { it.asString }.getOrNull() }
            ?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject?.long(name: String): Long? =
        this?.get(name)?.takeIf { it.isJsonPrimitive }
            ?.let { runCatching { it.asLong }.getOrNull() }

    private fun JsonObject?.obj(name: String): JsonObject? =
        this?.get(name)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject?.array(name: String): JsonArray? =
        this?.get(name)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonArray?.objects(): List<JsonObject> =
        this?.filter { it.isJsonObject }?.map { it.asJsonObject } ?: emptyList()

    private fun highResArtwork(lowResArt: String?): String? =
        lowResArt?.replace(Regex("""\d+x\d+bb"""), "1000x1000bb")

    internal fun parseItunesSearch(body: String, cleanTitle: String, cleanArtist: String): CloudMetadata? {
        val results = parseObject(body)?.array("results")?.objects() ?: return null
        var best: CloudMetadata? = null
        var maxScore = -1.0
        for (item in results) {
            val foundArtist = item.string("artistName") ?: continue
            val foundTitle = item.string("trackName") ?: continue
            if (!isAcceptableMatch(cleanTitle, cleanArtist, foundTitle, foundArtist)) continue
            val titleSim = calculateTokenSimilarity(cleanTitle, foundTitle)
            val artistSim = if (cleanArtist.isNotBlank()) calculateTokenSimilarity(cleanArtist, foundArtist) else 1.0
            val score = (titleSim * 0.6) + (artistSim * 0.4)
            if (score > maxScore) {
                maxScore = score
                val releaseDate = item.string("releaseDate").orEmpty()
                val year = if (releaseDate.length >= 4) releaseDate.substring(0, 4) else null
                best = CloudMetadata(
                    album = item.string("collectionName"),
                    year = year,
                    genre = item.string("primaryGenreName"),
                    artworkUrl = highResArtwork(item.string("artworkUrl100")),
                    foundArtist = foundArtist,
                    foundTitle = foundTitle,
                    matchConfidence = score,
                    durationMs = item.long("trackTimeMillis")?.takeIf { it > 0 },
                    previewUrl = item.string("previewUrl"),
                )
            }
        }
        return best
    }

    private fun fetchItunesMetadata(searchTerm: String, cleanTitle: String, cleanArtist: String): CloudMetadata? {
        if (searchTerm.isBlank()) return null
        enforceRateLimit(150L)
        return try {
            val query = URLEncoder.encode(searchTerm, "UTF-8").replace("+", "%20")
            val response = httpGet("https://itunes.apple.com/search?term=$query&entity=song&limit=5")
                ?: return null
            parseItunesSearch(response, cleanTitle, cleanArtist)
        } catch (e: Exception) {
            Log.d("CloudMetadata", "iTunes search failed for '$searchTerm': ${e.message}")
            null
        }
    }

    internal fun parseDeezerSearch(body: String, cleanTitle: String, cleanArtist: String): CloudMetadata? {
        val data = parseObject(body)?.array("data")?.objects() ?: return null
        var best: CloudMetadata? = null
        var maxScore = -1.0
        for (item in data) {
            val foundTitle = item.string("title") ?: continue
            val artistObj = item.obj("artist")
            val foundArtist = artistObj.string("name") ?: continue
            if (!isAcceptableMatch(cleanTitle, cleanArtist, foundTitle, foundArtist)) continue
            val titleSim = calculateTokenSimilarity(cleanTitle, foundTitle)
            val artistSim = if (cleanArtist.isNotBlank()) calculateTokenSimilarity(cleanArtist, foundArtist) else 1.0
            val score = (titleSim * 0.6) + (artistSim * 0.4)
            if (score > maxScore) {
                maxScore = score
                val albumObj = item.obj("album")
                val durSec = item.long("duration") ?: -1L
                best = CloudMetadata(
                    album = albumObj.string("title"),
                    year = null,
                    genre = null,
                    artworkUrl = albumObj.string("cover_xl") ?: albumObj.string("cover_big"),
                    foundArtist = foundArtist,
                    foundTitle = foundTitle,
                    matchConfidence = score,
                    durationMs = if (durSec > 0) durSec * 1000L else null,
                    previewUrl = item.string("preview"),
                )
            }
        }
        return best
    }

    private fun fetchDeezerMetadata(searchTerm: String, cleanTitle: String, cleanArtist: String): CloudMetadata? {
        if (searchTerm.isBlank()) return null
        enforceRateLimit(150L)
        return try {
            val query = URLEncoder.encode(searchTerm, "UTF-8").replace("+", "%20")
            val response = httpGet("https://api.deezer.com/search?q=$query")
                ?: return null
            parseDeezerSearch(response, cleanTitle, cleanArtist)
        } catch (e: Exception) {
            Log.d("CloudMetadata", "Deezer search failed for '$searchTerm': ${e.message}")
            null
        }
    }

    internal fun parseMusicBrainzSearch(body: String, cleanTitle: String, cleanArtist: String): CloudMetadata? {
        val recordings = parseObject(body)?.array("recordings")?.objects() ?: return null
        var best: CloudMetadata? = null
        var maxScore = -1.0
        for (item in recordings) {
            val foundTitle = item.string("title") ?: continue
            val foundArtist = item.array("artist-credit")?.objects()?.firstOrNull()?.string("name") ?: continue
            if (!isAcceptableMatch(cleanTitle, cleanArtist, foundTitle, foundArtist)) continue
            val titleSim = calculateTokenSimilarity(cleanTitle, foundTitle)
            val artistSim = if (cleanArtist.isNotBlank()) calculateTokenSimilarity(cleanArtist, foundArtist) else 1.0
            val score = (titleSim * 0.6) + (artistSim * 0.4)
            if (score > maxScore) {
                maxScore = score
                val release = item.array("releases")?.objects()?.firstOrNull()
                val releaseDate = release.string("date").orEmpty()
                best = CloudMetadata(
                    album = release.string("title"),
                    year = if (releaseDate.length >= 4) releaseDate.substring(0, 4) else null,
                    genre = item.array("tags")?.objects()?.firstOrNull()?.string("name"),
                    artworkUrl = null,
                    foundArtist = foundArtist,
                    foundTitle = foundTitle,
                    matchConfidence = score,
                )
            }
        }
        return best
    }

    private fun fetchMusicBrainzMetadata(cleanTitle: String, cleanArtist: String): CloudMetadata? {
        if (cleanTitle.isBlank()) return null
        enforceRateLimit(250L)
        return try {
            val queryStr = if (cleanArtist.isNotBlank()) {
                "recording:\"$cleanTitle\" AND artist:\"$cleanArtist\""
            } else {
                "recording:\"$cleanTitle\""
            }
            val query = URLEncoder.encode(queryStr, "UTF-8").replace("+", "%20")
            val response = httpGet(
                "https://musicbrainz.org/ws/2/recording?query=$query&fmt=json&limit=5",
                headers = mapOf("User-Agent" to "MyusiqMusicPlayer/1.0 (android.app@myusiq.internal)")
            ) ?: return null
            parseMusicBrainzSearch(response, cleanTitle, cleanArtist)
        } catch (e: Exception) {
            Log.d("CloudMetadata", "MusicBrainz search failed for '$cleanTitle': ${e.message}")
            null
        }
    }

    internal fun parseMusicBrainzRecording(body: String): CloudMetadata? {
        val item = parseObject(body) ?: return null
        val foundTitle = item.string("title") ?: return null
        val foundArtist = item.array("artist-credit")?.objects()?.firstOrNull()?.string("name")
        val release = item.array("releases")?.objects()?.firstOrNull()
        val releaseDate = release.string("date").orEmpty()
        return CloudMetadata(
            album = release.string("title"),
            year = if (releaseDate.length >= 4) releaseDate.substring(0, 4) else null,
            genre = item.array("tags")?.objects()?.firstOrNull()?.string("name"),
            artworkUrl = null,
            foundArtist = foundArtist ?: "Unknown Artist",
            foundTitle = foundTitle,
            matchConfidence = 0.95,
        )
    }

    suspend fun fetchMusicBrainzByMbid(mbid: String): CloudMetadata? {
        if (mbid.isBlank()) return null
        enforceRateLimit(250L)
        return try {
            val response = httpGet(
                "https://musicbrainz.org/ws/2/recording/$mbid?inc=artists+releases+tags&fmt=json",
                headers = mapOf("User-Agent" to "MyusiqMusicPlayer/1.0 (android.app@myusiq.internal)")
            ) ?: return null
            val parsed = parseMusicBrainzRecording(response) ?: return null
            var artworkUrl: String? = null
            var previewUrl: String? = null
            val artist = parsed.foundArtist
            if (!artist.isNullOrBlank() && artist != "Unknown Artist") {
                val itunes = fetchItunesMetadata("$artist ${parsed.foundTitle}", parsed.foundTitle.orEmpty(), artist)
                artworkUrl = itunes?.artworkUrl
                previewUrl = itunes?.previewUrl
            }
            parsed.copy(artworkUrl = artworkUrl, previewUrl = previewUrl)
        } catch (e: Exception) {
            Log.d("CloudMetadata", "MusicBrainz MBID lookup failed for '$mbid': ${e.message}")
            null
        }
    }

    private val searchCache = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, List<CloudMetadata>>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<CloudMetadata>>?): Boolean =
                size > 100
        }
    )

    internal fun parseItunesCandidates(body: String, cleanTitle: String, cleanArtist: String): List<CloudMetadata> {
        val results = parseObject(body)?.array("results")?.objects() ?: return emptyList()
        return results.mapNotNull { item ->
            val foundArtist = item.string("artistName") ?: return@mapNotNull null
            val foundTitle = item.string("trackName") ?: return@mapNotNull null
            val releaseDate = item.string("releaseDate").orEmpty()
            val titleSim = if (cleanTitle.isNotBlank()) calculateTokenSimilarity(cleanTitle, foundTitle) else 0.8
            val artistSim = if (cleanArtist.isNotBlank()) calculateTokenSimilarity(cleanArtist, foundArtist) else 0.8
            CloudMetadata(
                album = item.string("collectionName"),
                year = if (releaseDate.length >= 4) releaseDate.substring(0, 4) else null,
                genre = item.string("primaryGenreName"),
                artworkUrl = highResArtwork(item.string("artworkUrl100")),
                foundArtist = foundArtist,
                foundTitle = foundTitle,
                matchConfidence = (titleSim * 0.6) + (artistSim * 0.4),
                durationMs = item.long("trackTimeMillis")?.takeIf { it > 0 },
                previewUrl = item.string("previewUrl"),
            )
        }
    }

    internal fun parseDeezerCandidates(body: String, cleanTitle: String, cleanArtist: String): List<CloudMetadata> {
        val data = parseObject(body)?.array("data")?.objects() ?: return emptyList()
        return data.mapNotNull { item ->
            val foundTitle = item.string("title") ?: return@mapNotNull null
            val artistObj = item.obj("artist")
            val foundArtist = artistObj.string("name") ?: return@mapNotNull null
            val albumObj = item.obj("album")
            val durSec = item.long("duration") ?: -1L
            val titleSim = if (cleanTitle.isNotBlank()) calculateTokenSimilarity(cleanTitle, foundTitle) else 0.8
            val artistSim = if (cleanArtist.isNotBlank()) calculateTokenSimilarity(cleanArtist, foundArtist) else 0.8
            CloudMetadata(
                album = albumObj.string("title"),
                year = null,
                genre = null,
                artworkUrl = albumObj.string("cover_xl") ?: albumObj.string("cover_big"),
                foundArtist = foundArtist,
                foundTitle = foundTitle,
                matchConfidence = (titleSim * 0.6) + (artistSim * 0.4),
                durationMs = if (durSec > 0) durSec * 1000L else null,
                previewUrl = item.string("preview"),
            )
        }
    }

    private fun searchiTunes(
        query: String,
        cleanTitle: String,
        cleanArtist: String,
        country: String?,
        limit: Int = 10,
    ): List<CloudMetadata> {
        return try {
            val q = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
            val countryParam = country?.let { "&country=$it" } ?: ""
            val response = httpGet("https://itunes.apple.com/search?term=$q&entity=song&limit=$limit$countryParam")
                ?: return emptyList()
            parseItunesCandidates(response, cleanTitle, cleanArtist)
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun searchMultiple(query: String, cleanTitle: String = "", cleanArtist: String = ""): List<CloudMetadata> {
        val cacheKey = "${query.trim().lowercase()}|${cleanTitle.trim().lowercase()}|${cleanArtist.trim().lowercase()}"
        synchronized(searchCache) {
            searchCache[cacheKey]?.let { return it }
        }

        return withContext(Dispatchers.IO) {
            val candidates = mutableListOf<CloudMetadata>()

            // iTunes storefront defaults to the US catalogue, which is sparse
            // for regional music; if the US search misses, retry the Indian
            // storefront before falling through to Deezer.
            try {
                enforceRateLimit(150L)
                candidates += searchiTunes(query, cleanTitle, cleanArtist, country = null)
                val bestTitleSim = candidates.maxOfOrNull { meta ->
                    if (cleanTitle.isNotBlank()) calculateTokenSimilarity(cleanTitle, meta.foundTitle ?: "") else 0.8
                } ?: 0.0
                if (bestTitleSim < 0.6) {
                    enforceRateLimit(150L)
                    candidates += searchiTunes(query, cleanTitle, cleanArtist, country = "IN")
                }
            } catch (_: Exception) {}

            if (candidates.size < 5) {
                try {
                    val q = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
                    val response = httpGet("https://api.deezer.com/search?q=$q")
                    if (response != null) {
                        candidates += parseDeezerCandidates(response, cleanTitle, cleanArtist)
                    }
                } catch (_: Exception) {}
            }

            val resultList = candidates.distinctBy { "${it.foundTitle?.lowercase()}|${it.foundArtist?.lowercase()}" }
                .sortedByDescending { it.matchConfidence }

            // Fill missing year/genre/album/cover before returning, so a
            // Deezer result or a sparse iTunes result never reaches the review
            // sheet with "still missing: Genre".
            val enriched = resultList.mapIndexed { index, meta ->
                if (index < 5 && needsEnrichment(meta)) enrichBlocking(meta, cleanTitle, cleanArtist) else meta
            }

            if (enriched.isNotEmpty()) {
                synchronized(searchCache) {
                    searchCache[cacheKey] = enriched
                }
            }
            enriched
        }
    }

    /**
     * Artist-only catalog recall, used when a file's title/artist tags and its
     * audio disagree. Searching by the artist (no title) can surface the
     * recording the file actually holds, including a different single by the
     * same artist. Results are limited to the searched artist's context and are
     * never auto-applied by themselves: callers must still require a matching
     * length and a waveform-verified preview.
     */
    suspend fun searchCatalogByArtist(artist: String): List<CloudMetadata> {
        val cleanArtist = artist.trim()
        if (cleanArtist.isBlank() || !OfflineGate.networkAllowed()) return emptyList()
        val normArtist = normalizeForMatching(cleanArtist)
        if (normArtist.isBlank()) return emptyList()
        val cacheKey = "artist|$normArtist"
        synchronized(searchCache) {
            searchCache[cacheKey]?.let { return it }
        }
        return withContext(Dispatchers.IO) {
            val candidates = mutableListOf<CloudMetadata>()
            // Fetch a wide window from both storefronts: the Indian catalogue
            // often appends the wanted single after the US results, so keeping
            // only the first 25 raw hits silently dropped real recordings.
            try {
                enforceRateLimit(150L)
                candidates += searchiTunes(cleanArtist, "", cleanArtist, country = null, limit = 50)
            } catch (_: Exception) {}
            try {
                enforceRateLimit(150L)
                candidates += searchiTunes(cleanArtist, "", cleanArtist, country = "IN", limit = 50)
            } catch (_: Exception) {}
            if (candidates.size < 5) {
                try {
                    val q = URLEncoder.encode(cleanArtist, "UTF-8").replace("+", "%20")
                    val response = httpGet("https://api.deezer.com/search?q=$q")
                    if (response != null) {
                        candidates += parseDeezerCandidates(response, "", cleanArtist)
                    }
                } catch (_: Exception) {}
            }
            val onArtist = candidates.filter { meta ->
                val name = meta.foundArtist?.trim().orEmpty()
                val normName = normalizeForMatching(name)
                if (normName.isBlank()) return@filter false
                normName.contains(normArtist) || normArtist.contains(normName) ||
                    calculateTokenSimilarity(cleanArtist, name) >= 0.35
            }.distinctBy {
                "${it.foundTitle?.trim()?.lowercase()}|${it.foundArtist?.trim()?.lowercase()}|${it.durationMs ?: 0L}"
            }
            // Cap only after the artist filter; callers still apply their own
            // duration and audio checks, so do not pre-truncate by provider rank.
            val enriched = onArtist.take(60).mapIndexed { index, meta ->
                if (index < 8 && needsEnrichment(meta)) {
                    enrichBlocking(meta, meta.foundTitle.orEmpty(), cleanArtist)
                } else {
                    meta
                }
            }
            if (enriched.isNotEmpty()) {
                synchronized(searchCache) {
                    searchCache[cacheKey] = enriched
                }
            }
            enriched
        }
    }
}
