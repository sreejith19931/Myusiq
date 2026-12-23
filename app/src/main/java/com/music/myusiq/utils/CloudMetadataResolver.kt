package com.music.myusiq.utils

import com.music.myusiq.utils.AppLog as Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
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
    val durationMs: Long? = null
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
        candidateAlbum: String = ""
    ): Boolean {
        val pureTitle = if (cleanTitle.contains(" - ")) cleanTitle.substringAfter(" - ").trim() else cleanTitle
        val pureArtist = if (cleanArtist.isBlank() && cleanTitle.contains(" - ")) cleanTitle.substringBefore(" - ").trim() else cleanArtist

        val normCleanTitle = normalizeForMatching(pureTitle)
        val normCleanArtist = normalizeForMatching(pureArtist)
        val normCandArtist = normalizeForMatching(candidateArtist)

        // Different recording versions are different releases: never accept
        // an Unplugged/Live/Remix/etc. candidate for a plain title (or the
        // other way around), regardless of how similar the title text is.
        if (versionQualifiers(pureTitle) != versionQualifiers(candidateTitle)) return false

        val titleScore = calculateTokenSimilarity(pureTitle, candidateTitle)
        val artistScore = calculateTokenSimilarity(pureArtist, candidateArtist)

        val hasCleanAlbum = cleanAlbum.isNotBlank() && !ArtworkUtils.isGenericAlbum(cleanAlbum)
        val hasCandAlbum = candidateAlbum.isNotBlank() && !ArtworkUtils.isGenericAlbum(candidateAlbum)

        if (hasCleanAlbum && hasCandAlbum) {
            if (versionQualifiers(cleanAlbum) != versionQualifiers(candidateAlbum)) return false
            val albumSim = calculateTokenSimilarity(cleanAlbum, candidateAlbum)
            if (albumSim < 0.35) {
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

    private fun fetchItunesMetadata(searchTerm: String, cleanTitle: String, cleanArtist: String): CloudMetadata? {
        if (searchTerm.isBlank()) return null
        enforceRateLimit(150L)
        return try {
            val query = URLEncoder.encode(searchTerm, "UTF-8").replace("+", "%20")
            val response = httpGet("https://itunes.apple.com/search?term=$query&entity=song&limit=5")
                ?: return null

            run {
                val json = JSONObject(response)
                val results = json.getJSONArray("results")

                var bestCandidate: CloudMetadata? = null
                var maxScore = -1.0

                for (i in 0 until results.length()) {
                    val item = results.getJSONObject(i)
                    val foundArtist = item.optString("artistName").takeIf { it.isNotBlank() } ?: continue
                    val foundTitle = item.optString("trackName").takeIf { it.isNotBlank() } ?: continue

                    if (isAcceptableMatch(cleanTitle, cleanArtist, foundTitle, foundArtist)) {
                        val titleSim = calculateTokenSimilarity(cleanTitle, foundTitle)
                        val artistSim = if (cleanArtist.isNotBlank()) calculateTokenSimilarity(cleanArtist, foundArtist) else 1.0
                        val score = (titleSim * 0.6) + (artistSim * 0.4)

                        if (score > maxScore) {
                            maxScore = score
                            val album = item.optString("collectionName").takeIf { it.isNotBlank() }
                            val releaseDate = item.optString("releaseDate")
                            val year = if (releaseDate.length >= 4) releaseDate.substring(0, 4) else null
                            val genre = item.optString("primaryGenreName").takeIf { it.isNotBlank() }
                            val lowResArt = item.optString("artworkUrl100")
                            val highResArt = if (lowResArt.isNotBlank()) lowResArt.replace(Regex("""\d+x\d+bb"""), "1000x1000bb") else null
                            val durationMs = item.optLong("trackTimeMillis", -1L).takeIf { it > 0 }

                            bestCandidate = CloudMetadata(album, year, genre, highResArt, foundArtist, foundTitle, matchConfidence = score, durationMs = durationMs)
                        }
                    }
                }
                return bestCandidate
            }
        } catch (e: Exception) {
            Log.d("CloudMetadata", "iTunes search failed for '$searchTerm': ${e.message}")
            null
        }
    }

    private fun fetchDeezerMetadata(searchTerm: String, cleanTitle: String, cleanArtist: String): CloudMetadata? {
        if (searchTerm.isBlank()) return null
        enforceRateLimit(150L)
        return try {
            val query = URLEncoder.encode(searchTerm, "UTF-8").replace("+", "%20")
            val response = httpGet("https://api.deezer.com/search?q=$query")
                ?: return null

            run {
                val json = JSONObject(response)
                val data = json.optJSONArray("data") ?: return null

                var bestCandidate: CloudMetadata? = null
                var maxScore = -1.0

                for (i in 0 until data.length()) {
                    val item = data.getJSONObject(i)
                    val foundTitle = item.optString("title").takeIf { it.isNotBlank() } ?: continue
                    val artistObj = item.optJSONObject("artist")
                    val foundArtist = artistObj?.optString("name")?.takeIf { it.isNotBlank() } ?: continue

                    if (isAcceptableMatch(cleanTitle, cleanArtist, foundTitle, foundArtist)) {
                        val titleSim = calculateTokenSimilarity(cleanTitle, foundTitle)
                        val artistSim = if (cleanArtist.isNotBlank()) calculateTokenSimilarity(cleanArtist, foundArtist) else 1.0
                        val score = (titleSim * 0.6) + (artistSim * 0.4)

                        if (score > maxScore) {
                            maxScore = score
                            val albumObj = item.optJSONObject("album")
                            val album = albumObj?.optString("title")?.takeIf { it.isNotBlank() }
                            val highResArt = albumObj?.optString("cover_xl")
                                ?.ifBlank { albumObj.optString("cover_big") }
                                ?.takeIf { it.isNotBlank() }
                            val durSec = item.optLong("duration", -1L)
                            val durationMs = if (durSec > 0) durSec * 1000L else null

                            bestCandidate = CloudMetadata(album, null, null, highResArt, foundArtist, foundTitle, matchConfidence = score, durationMs = durationMs)
                        }
                    }
                }
                return bestCandidate
            }
        } catch (e: Exception) {
            Log.d("CloudMetadata", "Deezer search failed for '$searchTerm': ${e.message}")
            null
        }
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

            run {
                val json = JSONObject(response)
                val recordings = json.optJSONArray("recordings") ?: return null

                var bestCandidate: CloudMetadata? = null
                var maxScore = -1.0

                for (i in 0 until recordings.length()) {
                    val item = recordings.getJSONObject(i)
                    val foundTitle = item.optString("title").takeIf { it.isNotBlank() } ?: continue
                    val artistCredit = item.optJSONArray("artist-credit")
                    val foundArtist = if (artistCredit != null && artistCredit.length() > 0) {
                        artistCredit.getJSONObject(0).optString("name").takeIf { it.isNotBlank() }
                    } else null
                    if (foundArtist == null) continue

                    if (isAcceptableMatch(cleanTitle, cleanArtist, foundTitle, foundArtist)) {
                        val titleSim = calculateTokenSimilarity(cleanTitle, foundTitle)
                        val artistSim = if (cleanArtist.isNotBlank()) calculateTokenSimilarity(cleanArtist, foundArtist) else 1.0
                        val score = (titleSim * 0.6) + (artistSim * 0.4)

                        if (score > maxScore) {
                            maxScore = score
                            val releases = item.optJSONArray("releases")
                            var album: String? = null
                            var year: String? = null
                            if (releases != null && releases.length() > 0) {
                                val rel = releases.getJSONObject(0)
                                album = rel.optString("title").takeIf { it.isNotBlank() }
                                val relDate = rel.optString("date")
                                if (relDate.length >= 4) year = relDate.substring(0, 4)
                            }
                            
                            val tags = item.optJSONArray("tags")
                            val genre = if (tags != null && tags.length() > 0) {
                                tags.getJSONObject(0).optString("name").takeIf { it.isNotBlank() }
                            } else null

                            bestCandidate = CloudMetadata(
                                album = album,
                                year = year,
                                genre = genre,
                                artworkUrl = null,
                                foundArtist = foundArtist,
                                foundTitle = foundTitle,
                                matchConfidence = score
                            )
                        }
                    }
                }
                return bestCandidate
            }
        } catch (e: Exception) {
            Log.d("CloudMetadata", "MusicBrainz search failed for '$cleanTitle': ${e.message}")
            null
        }
    }

    suspend fun fetchMusicBrainzByMbid(mbid: String): CloudMetadata? {
        if (mbid.isBlank()) return null
        enforceRateLimit(250L)
        return try {
            val response = httpGet(
                "https://musicbrainz.org/ws/2/recording/$mbid?inc=artists+releases+tags&fmt=json",
                headers = mapOf("User-Agent" to "MyusiqMusicPlayer/1.0 (android.app@myusiq.internal)")
            ) ?: return null

            run {
                val item = JSONObject(response)
                val foundTitle = item.optString("title").takeIf { it.isNotBlank() } ?: return null
                val artistCredit = item.optJSONArray("artist-credit")
                val foundArtist = if (artistCredit != null && artistCredit.length() > 0) {
                    artistCredit.getJSONObject(0).optString("name").takeIf { it.isNotBlank() }
                } else null

                val releases = item.optJSONArray("releases")
                var album: String? = null
                var year: String? = null
                if (releases != null && releases.length() > 0) {
                    val rel = releases.getJSONObject(0)
                    album = rel.optString("title").takeIf { it.isNotBlank() }
                    val relDate = rel.optString("date")
                    if (relDate.length >= 4) year = relDate.substring(0, 4)
                }

                val tags = item.optJSONArray("tags")
                val genre = if (tags != null && tags.length() > 0) {
                    tags.getJSONObject(0).optString("name").takeIf { it.isNotBlank() }
                } else null

                var artworkUrl: String? = null
                if (foundArtist != null) {
                    val itunes = fetchItunesMetadata("$foundArtist $foundTitle", foundTitle, foundArtist)
                    artworkUrl = itunes?.artworkUrl
                }

                return CloudMetadata(
                    album = album,
                    year = year,
                    genre = genre,
                    artworkUrl = artworkUrl,
                    foundArtist = foundArtist ?: "Unknown Artist",
                    foundTitle = foundTitle,
                    matchConfidence = 0.95
                )
            }
        } catch (e: Exception) {
            Log.d("CloudMetadata", "MusicBrainz MBID lookup failed for '$mbid': ${e.message}")
            null
        }
    }

    private fun fetchLrcLibLyrics(artist: String, title: String): String? {
        val encArtist = URLEncoder.encode(artist, "UTF-8").replace("+", "%20")
        val encTitle = URLEncoder.encode(title, "UTF-8").replace("+", "%20")

        // 1. Try exact endpoint
        try {
            httpGet("https://lrclib.net/api/get?artist_name=$encArtist&track_name=$encTitle")?.let { response ->
                val json = JSONObject(response)
                val syncedLyrics = json.optString("syncedLyrics")
                val plainLyrics = json.optString("plainLyrics")
                val result = syncedLyrics.ifBlank { plainLyrics }
                if (result.isNotBlank()) return result
            }
        } catch (e: Exception) {
            Log.d("CloudMetadata", "LRCLIB exact get failed for '$artist - $title': ${e.message}")
        }

        // 2. Fallback to search endpoint
        return try {
            val response = httpGet("https://lrclib.net/api/search?track_name=$encTitle&artist_name=$encArtist")
                ?: return null
            val array = JSONArray(response)
            if (array.length() > 0) {
                val first = array.getJSONObject(0)
                val syncedLyrics = first.optString("syncedLyrics")
                val plainLyrics = first.optString("plainLyrics")
                syncedLyrics.ifBlank { plainLyrics }.takeIf { it.isNotBlank() }
            } else null
        } catch (e: Exception) {
            Log.d("CloudMetadata", "LRCLIB search fallback failed for '$artist - $title': ${e.message}")
            null
        }
    }

    private val searchCache = android.util.LruCache<String, List<CloudMetadata>>(100)

    private fun searchiTunes(query: String, cleanTitle: String, cleanArtist: String, country: String?): List<CloudMetadata> {
        val candidates = mutableListOf<CloudMetadata>()
        try {
            val q = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
            val countryParam = country?.let { "&country=$it" } ?: ""
            val response = httpGet("https://itunes.apple.com/search?term=$q&entity=song&limit=10$countryParam")
                ?: return candidates

            run {
                val json = JSONObject(response)
                val results = json.getJSONArray("results")

                for (i in 0 until results.length()) {
                    val item = results.getJSONObject(i)
                    val foundArtist = item.optString("artistName").takeIf { it.isNotBlank() } ?: continue
                    val foundTitle = item.optString("trackName").takeIf { it.isNotBlank() } ?: continue
                    val album = item.optString("collectionName").takeIf { it.isNotBlank() }
                    val releaseDate = item.optString("releaseDate")
                    val year = if (releaseDate.length >= 4) releaseDate.substring(0, 4) else null
                    val genre = item.optString("primaryGenreName").takeIf { it.isNotBlank() }
                    val lowResArt = item.optString("artworkUrl100")
                    val highResArt = if (lowResArt.isNotBlank()) lowResArt.replace(Regex("\\d+x\\d+bb"), "1000x1000bb") else null
                    val durationMs = item.optLong("trackTimeMillis", -1L).takeIf { it > 0 }

                    val titleSim = if (cleanTitle.isNotBlank()) calculateTokenSimilarity(cleanTitle, foundTitle) else 0.8
                    val artistSim = if (cleanArtist.isNotBlank()) calculateTokenSimilarity(cleanArtist, foundArtist) else 0.8
                    val score = (titleSim * 0.6) + (artistSim * 0.4)

                    candidates.add(CloudMetadata(album, year, genre, highResArt, foundArtist, foundTitle, matchConfidence = score, durationMs = durationMs))
                }
            }
        } catch (_: Exception) {}
        return candidates
    }

    suspend fun searchMultiple(query: String, cleanTitle: String = "", cleanArtist: String = ""): List<CloudMetadata> {
        val cacheKey = "${query.trim().lowercase()}|${cleanTitle.trim().lowercase()}|${cleanArtist.trim().lowercase()}"
        synchronized(searchCache) {
            searchCache.get(cacheKey)?.let { return it }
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
                        val json = JSONObject(response)
                        val data = json.optJSONArray("data")
                        if (data != null) {
                            for (i in 0 until data.length()) {
                                val item = data.getJSONObject(i)
                                val foundTitle = item.optString("title").takeIf { it.isNotBlank() } ?: continue
                                val artistObj = item.optJSONObject("artist")
                                val foundArtist = artistObj?.optString("name")?.takeIf { it.isNotBlank() } ?: continue
                                val albumObj = item.optJSONObject("album")
                                val album = albumObj?.optString("title")?.takeIf { it.isNotBlank() }
                                val highResArt = albumObj?.optString("cover_xl")
                                    ?.ifBlank { albumObj.optString("cover_big") }
                                    ?.takeIf { it.isNotBlank() }
                                val durSec = item.optLong("duration", -1L)
                                val durationMs = if (durSec > 0) durSec * 1000L else null

                                val titleSim = if (cleanTitle.isNotBlank()) calculateTokenSimilarity(cleanTitle, foundTitle) else 0.8
                                val artistSim = if (cleanArtist.isNotBlank()) calculateTokenSimilarity(cleanArtist, foundArtist) else 0.8
                                val score = (titleSim * 0.6) + (artistSim * 0.4)

                                candidates.add(CloudMetadata(album, null, null, highResArt, foundArtist, foundTitle, matchConfidence = score, durationMs = durationMs))
                            }
                        }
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
                    searchCache.put(cacheKey, enriched)
                }
            }
            enriched
        }
    }
}
