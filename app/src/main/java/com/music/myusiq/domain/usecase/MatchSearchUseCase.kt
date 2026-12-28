package com.music.myusiq.domain.usecase

import android.content.Context
import com.music.myusiq.domain.models.AudioIdentitySource
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.SuggestedMetadataItem
import com.music.myusiq.utils.CloudMetadata
import com.music.myusiq.utils.CloudMetadataResolver
import com.music.myusiq.utils.GenreNormalizer
import com.music.myusiq.utils.OfflineGate
import com.music.myusiq.utils.YearParser
import com.music.myusiq.utils.YouTubeTitleCleaner
import com.music.myusiq.utils.ArtworkUtils
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.File

/**
 * Use case for searching metadata matches across external databases (iTunes, Deezer, MusicBrainz).
 * Matches are evaluated against acoustic fingerprint properties (e.g. track duration, waveform signature)
 * and sanitized title/artist text.
 */
import kotlin.math.abs

/** Delimiters that separate the billed artists of a multi-artist tag. */
private val ARTIST_DELIMITERS = Regex(
    """\s*(?:&|,|;|/|\bfeat\.?\b|\bfeaturing\b|\bwith\b|\band\b|\bx\b)\s*""",
    RegexOption.IGNORE_CASE,
)

/** Extracts the primary (first billed) artist from a multi-artist tag. */
private fun primaryArtistName(artist: String): String =
    artist.split(ARTIST_DELIMITERS).map { it.trim() }.firstOrNull { it.isNotBlank() }.orEmpty()

/** Recall terms for an artist: the full tag plus its primary artist. */
private fun artistRecallTerms(cleanArtist: String): List<String> {
    val terms = mutableListOf<String>()
    val full = cleanArtist.trim()
    if (full.isNotBlank()) terms.add(full)
    val primary = primaryArtistName(full)
    if (primary.isNotBlank() && terms.none { it.equals(primary, ignoreCase = true) }) {
        terms.add(primary)
    }
    return terms
}

/** True when [candidateArtist] is the same artist context as [term]. */
private fun sameArtistName(term: String, candidateArtist: String): Boolean {
    if (term.isBlank() || candidateArtist.isBlank()) return false
    if (CloudMetadataResolver.calculateTokenSimilarity(term, candidateArtist) >= 0.35) return true
    val normTerm = CloudMetadataResolver.normalizeForMatching(term)
    val normCandidate = CloudMetadataResolver.normalizeForMatching(candidateArtist)
    if (normTerm.isBlank() || normCandidate.isBlank()) return false
    return normCandidate.contains(normTerm) || normTerm.contains(normCandidate)
}

/** Clean title/artist/album derived from a track's tags and filename. */
private fun cleanSongFields(song: Song): Triple<String, String, String> {
    val genericArtistTag = YouTubeTitleCleaner.isGenericArtistName(song.artist)
    // Only split "Artist - Title" when the artist tag itself is missing or
    // generic. A real title can contain " - " (for example a subtitle inside
    // brackets), and splitting it there truncates the song name.
    val (extractedArtist, extractedTitle) = if (genericArtistTag) {
        YouTubeTitleCleaner.cleanAndSplit(song.title)
    } else {
        Pair("Unknown Artist", YouTubeTitleCleaner.cleanTitle(song.title))
    }
    val cleanTitle = extractedTitle
        .ifBlank { YouTubeTitleCleaner.cleanTitle(song.title) }
        .ifBlank { YouTubeTitleCleaner.cleanFilename(song.path) }
    val cleanArtist = if (!genericArtistTag) {
        YouTubeTitleCleaner.cleanArtist(song.artist)
    } else if (extractedArtist != "Unknown Artist" &&
        !YouTubeTitleCleaner.isGenericArtistName(extractedArtist)
    ) {
        extractedArtist
    } else ""
    val cleanAlbum = YouTubeTitleCleaner.cleanAlbum(song.album)
        .takeIf { !YouTubeTitleCleaner.isGenericAlbumName(it) } ?: ""
    return Triple(cleanTitle, cleanArtist, cleanAlbum)
}

class MatchSearchUseCase(
    private val previewLoader: PreviewWaveformLoader = RemotePreviewWaveformLoader,
    private val localFingerprintLoader: LocalFingerprintLoader = RemoteLocalFingerprintLoader,
) {

    private data class AudioRecallScore(
        val meta: CloudMetadata,
        val waveformScore: Float?,
        val chromaScore: Float?,
    )

    private data class Candidate(
        val index: Int,
        val meta: CloudMetadata,
        val durationMs: Long?,
        val durationBonus: Float,
        /** Passed only the relaxed version/album check; needs verified audio. */
        val rescued: Boolean,
    )

    /**
     * Score raw provider results with the local waveform and drop candidates
     * whose preview clearly belongs to another recording. Verified previews
     * come first (best correlation first), then unverified ones in provider
     * order. Without usable local audio the list is returned unchanged.
     */
    suspend fun verifiedCandidates(
        context: Context?,
        trackWaveform: String?,
        trackDurationMs: Long,
        candidates: List<CloudMetadata>,
    ): List<CloudMetadata> {
        if (candidates.isEmpty()) return candidates
        // A candidate whose known length clearly differs from the local track
        // is another recording; never offer it, even before audio analysis.
        val durationFiltered = if (trackDurationMs > 0L) {
            candidates.filter { meta ->
                val candidateMs = meta.durationMs
                if (candidateMs != null && candidateMs > 0L) {
                    durationMatches(trackDurationMs, candidateMs)
                } else {
                    true
                }
            }
        } else {
            candidates
        }
        if (durationFiltered.isEmpty()) return durationFiltered
        val usable = WaveformMatch.usableTrackWaveform(trackWaveform)
        if (usable == null || trackDurationMs <= 0L) return durationFiltered
        // Score every candidate, not just the first few: dropping the rest
        // silently could hide the one verified match.
        val scored = coroutineScope {
            durationFiltered.map { meta ->
                async {
                    val url = meta.previewUrl
                    val score = if (url.isNullOrBlank()) {
                        null
                    } else {
                        try {
                            val preview = previewLoader.load(context, url)
                            WaveformMatch.score(usable, trackDurationMs, preview)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    }
                    meta to score
                }
            }.awaitAll()
        }
        val kept = scored.filter { WaveformMatch.verdict(it.second) != WaveformVerdict.MISMATCH }
        val verified = kept
            .filter { WaveformMatch.verdict(it.second) == WaveformVerdict.VERIFIED }
            .sortedByDescending { it.second ?: 0f }
        val unverified = kept.filter { WaveformMatch.verdict(it.second) != WaveformVerdict.VERIFIED }
        return (verified + unverified).map { it.first }
    }

    companion object {
        /** Minimum score for a match to be applied without user review. */
        const val AUTO_FIX_MIN_CONFIDENCE = 0.85f
        /** Length difference treated as the same recording. */
        const val DURATION_NEAR_MS = 3_000L
        /** Largest difference that still earns a small confidence bonus. */
        const val DURATION_GOOD_MS = 10_000L
        /** Cap on previews checked in one artist-catalog identity recall. */
        const val MAX_AUDIO_IDENTITY_CANDIDATES = 8

        /**
         * Tight length gate for audio-identified replacements: 3 s or 1% of
         * the track. The general tolerance (10 s / 5%) was wide enough to let
         * a different song of a similar length enter the recall pool.
         */
        const val AUDIO_IDENTITY_DURATION_TOLERANCE_MS = 3_000L

        /** Hard length tolerance: 10 s or 5% of the track, whichever is larger. */
        fun durationTolerance(localMs: Long): Long = maxOf(10_000L, localMs / 20)

        fun audioIdentityDurationTolerance(localMs: Long): Long =
            maxOf(AUDIO_IDENTITY_DURATION_TOLERANCE_MS, localMs / 100)

        /** True only when the candidate length agrees closely enough for an audio identity. */
        fun audioIdentityDurationMatches(localMs: Long, candidateMs: Long?): Boolean {
            if (localMs <= 0 || candidateMs == null || candidateMs <= 0) return false
            return abs(localMs - candidateMs) <= audioIdentityDurationTolerance(localMs)
        }

        /**
         * True only when both lengths are known and close enough to be the
         * same recording. A missing length is not proof: it cannot auto-fix.
         */
        fun durationMatches(localMs: Long, candidateMs: Long?): Boolean {
            if (localMs <= 0 || candidateMs == null || candidateMs <= 0) return false
            return abs(localMs - candidateMs) <= durationTolerance(localMs)
        }

        /** True when both titles name the same recording version. */
        fun sameVersion(titleA: String, titleB: String): Boolean =
            CloudMetadataResolver.versionQualifiers(titleA) ==
                CloudMetadataResolver.versionQualifiers(titleB)

        /**
         * Auto-fix needs a complete high-confidence match, a verified duration
         * and the same recording version as the local track.
         */
        fun canAutoFix(song: Song, match: SuggestedMetadataItem): Boolean {
            // An audio-identified replacement overrides the file's own tags, so
            // it must always be confirmed by the user rather than auto-applied.
            if (match.audioReplacement) return false
            if (match.confidenceScore < AUTO_FIX_MIN_CONFIDENCE) return false
            // Audio that was checked and did not match must never be auto-applied.
            // A candidate that carried a preview URL but could not be checked
            // (download/decode failed) is unverified too, so it is not auto-applied.
            if (match.waveformMatchScore != null) {
                if (match.waveformMatchScore < WaveformMatch.VERIFY_THRESHOLD) return false
            } else if (!match.previewUrl.isNullOrBlank()) {
                return false
            }
            if (!durationMatches(song.duration.toLong(), match.durationMs)) return false
            if (match.suggestedTitle.isBlank() || match.suggestedArtist.isBlank() ||
                match.suggestedAlbum.isBlank()
            ) return false
            return sameVersion(song.title, match.suggestedTitle)
        }
    }

    /**
     * Scores recalled audio-identity candidates: the coarse envelope score is
     * kept as evidence, while the spectral-chroma alignment is the decisive
     * check (it needs both a local fingerprint and a preview fingerprint).
     */
    private suspend fun scoreAudioIdentityCandidates(
        context: Context?,
        eligible: List<CloudMetadata>,
        usableWaveform: String?,
        localDuration: Long,
        localFingerprint: ChromaFingerprint?,
    ): List<AudioRecallScore> = coroutineScope {
        eligible.map { meta ->
            async {
                val url = meta.previewUrl
                var waveformScore: Float? = null
                var chromaScore: Float? = null
                if (!url.isNullOrBlank()) {
                    try {
                        val preview = previewLoader.load(context, url)
                        waveformScore = WaveformMatch.score(usableWaveform, localDuration, preview)
                        chromaScore = ChromaMatch.score(localFingerprint, preview?.fingerprint)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
                AudioRecallScore(meta, waveformScore, chromaScore)
            }
        }.awaitAll()
    }

    /** Catalog search for one artist term; failures are treated as no results. */
    private suspend fun searchArtistCatalog(term: String): List<CloudMetadata> {
        if (term.isBlank()) return emptyList()
        return try {
            CloudMetadataResolver.searchCatalogByArtist(term)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun identityKey(meta: CloudMetadata): String =
        "${meta.foundTitle?.trim()?.lowercase()}|${meta.foundArtist?.trim()?.lowercase()}|" +
            "${meta.album?.trim()?.lowercase()}|${meta.durationMs ?: 0L}"

    private fun titleDurationKey(meta: CloudMetadata): String =
        "${meta.foundTitle?.trim()?.lowercase()}|${meta.durationMs ?: 0L}"

    /**
     * Online search used by "Search Online & Fix Metadata" and the Janitor's
     * manual/bulk online search. It runs the same audio-identity process as
     * the scan instead of trusting keyword hits alone:
     *
     *  1. Keyword results for [query] are kept as a fallback.
     *  2. The album context and the artist catalog (including the primary
     *     artist of a multi-artist tag) are searched for same-length
     *     candidates.
     *  3. Every candidate's preview is checked with spectral-chroma alignment
     *     against the local file; only verified recordings are marked
     *     [CloudMetadata.audioVerified] and promoted to the top, best chroma
     *     score first, with confidence raised to 1.0.
     *
     * Without a usable local waveform/fingerprint nothing can be audio
     * verified, so the plain keyword results are returned unchanged.
     */
    suspend fun searchByIdentity(
        context: Context?,
        song: Song,
        query: String,
        trackWaveform: String? = null,
    ): List<CloudMetadata> {
        if (!OfflineGate.networkAllowed()) return emptyList()
        val (cleanTitle, cleanArtist, cleanAlbum) = cleanSongFields(song)
        val keywordQuery = query.trim()
            .ifBlank { "$cleanArtist $cleanTitle".trim() }
            .ifBlank { File(song.path).nameWithoutExtension }
        val localDuration = song.duration.toLong()
        val usableWaveform = WaveformMatch.usableTrackWaveform(trackWaveform)
        val canVerifyAudio = usableWaveform != null && localDuration > 0L

        val keywordResults = try {
            CloudMetadataResolver.searchMultiple(keywordQuery, cleanTitle, cleanArtist)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        if (!canVerifyAudio) return keywordResults
        val localFingerprint = localFingerprintLoader.load(context, song.path) ?: return keywordResults

        val keywordScores = scoreAudioIdentityCandidates(
            context,
            keywordResults.filter { !it.foundTitle.isNullOrBlank() },
            usableWaveform,
            localDuration,
            localFingerprint,
        )
        val verifiedKeyword = keywordScores.filter { ChromaMatch.verified(it.chromaScore) }
        val verifiedKeywordKeys = verifiedKeyword.map { identityKey(it.meta) }.toSet()
        val unverifiedKeyword = keywordResults.filter { identityKey(it) !in verifiedKeywordKeys }

        val recallPool = mutableListOf<CloudMetadata>()
        if (cleanAlbum.isNotBlank()) {
            val albumRaw = try {
                CloudMetadataResolver.searchMultiple(cleanAlbum, cleanTitle, cleanArtist)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            recallPool += albumRaw
                .filter { meta ->
                    val title = meta.foundTitle?.trim().orEmpty()
                    val artist = meta.foundArtist?.trim().orEmpty()
                    title.isNotBlank() && artist.isNotBlank() &&
                        audioIdentityDurationMatches(localDuration, meta.durationMs?.takeIf { it > 0 }) &&
                        CloudMetadataResolver.sameAlbumForAudioReplacement(cleanAlbum, meta.album) &&
                        !meta.previewUrl.isNullOrBlank()
                }
                .distinctBy { "${it.foundTitle?.trim()?.lowercase()}|${it.durationMs}" }
        }
        if (cleanArtist.isNotBlank()) {
            artistRecallTerms(cleanArtist).forEach { term ->
                recallPool += searchArtistCatalog(term)
                    .filter { meta ->
                        val title = meta.foundTitle?.trim().orEmpty()
                        val artist = meta.foundArtist?.trim().orEmpty()
                        title.isNotBlank() && artist.isNotBlank() &&
                            audioIdentityDurationMatches(localDuration, meta.durationMs?.takeIf { it > 0 }) &&
                            !meta.previewUrl.isNullOrBlank() &&
                            sameArtistName(term, artist)
                    }
                    .take(MAX_AUDIO_IDENTITY_CANDIDATES)
            }
        }
        val seenRecallKeys = mutableSetOf<String>()
        val recallEligible = recallPool
            .filter { seenRecallKeys.add(identityKey(it)) }
            .distinctBy { titleDurationKey(it) }
            .take(MAX_AUDIO_IDENTITY_CANDIDATES * 2)
        val verifiedRecall = if (recallEligible.isEmpty()) {
            emptyList()
        } else {
            scoreAudioIdentityCandidates(
                context,
                recallEligible,
                usableWaveform,
                localDuration,
                localFingerprint,
            ).filter { ChromaMatch.verified(it.chromaScore) && identityKey(it.meta) !in verifiedKeywordKeys }
        }

        val verified = (verifiedKeyword + verifiedRecall)
            .distinctBy { identityKey(it.meta) }
            .sortedByDescending { it.chromaScore ?: 0f }
        val verifiedIdentity = verified.map { identityKey(it.meta) }.toSet()
        val verifiedTitleDurations = verified.map { titleDurationKey(it.meta) }.toSet()
        val fallback = unverifiedKeyword
            .filter { identityKey(it) !in verifiedIdentity && titleDurationKey(it) !in verifiedTitleDurations }
            .map { it.copy(audioVerified = false) }
        val promoted = verified.map { scored ->
            val meta = scored.meta.copy(matchConfidence = 1.0, audioVerified = true)
            try {
                CloudMetadataResolver.enrich(meta, cleanTitle, cleanArtist)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                meta
            }
        }
        return promoted + fallback
    }

    /**
     * Searches for close metadata matches for a track.
     *
     * @param song The original song model.
     * @param suggestedYear Fallback year hint.
     * @param suggestedGenre Fallback genre hint.
     * @param context Optional Android Context for cache/download operations.
     * @param trackWaveform Local RMS envelope used to verify candidate previews.
     * @param onAudioMismatch Invoked when the track's tags point at a candidate
     *   whose length or audio does not match, and no verified replacement was
     *   found. The Janitor then asks the user to search manually.
     * @return A Flow emitting candidate SuggestedMetadataItem matches sorted by confidence score.
     */
    fun findMatches(
        song: Song,
        suggestedYear: String?,
        suggestedGenre: String?,
        context: Context? = null,
        trackWaveform: String? = null,
        onAudioMismatch: (() -> Unit)? = null,
    ): Flow<SuggestedMetadataItem> = flow {
        val (cleanTitle, cleanArtist, cleanAlbum) = cleanSongFields(song)

        val searchQuery = if (cleanArtist.isNotBlank() && cleanArtist != "Unknown Artist") "$cleanArtist $cleanTitle" else cleanTitle

        var candidateList = CloudMetadataResolver.searchMultiple(
            query = searchQuery,
            cleanTitle = cleanTitle,
            cleanArtist = cleanArtist
        )

        if (candidateList.isEmpty() && cleanTitle.isNotBlank()) {
            val fallbackQuery = File(song.path).nameWithoutExtension
            candidateList = CloudMetadataResolver.searchMultiple(
                query = fallbackQuery,
                cleanTitle = cleanTitle,
                cleanArtist = cleanArtist
            )
        }

        if (candidateList.isEmpty()) {
            val single = CloudMetadataResolver.resolve(cleanTitle, cleanArtist)
            if (single != null) {
                candidateList = listOf(single)
            } else {
                val offlineFallback = CloudMetadataResolver.extractOfflineFallbackMetadata(song.path, song.title, song.artist, song.album)
                candidateList = listOf(offlineFallback)
            }
        }

        val localDuration = song.duration.toLong()
        val usableWaveform = WaveformMatch.usableTrackWaveform(trackWaveform)
        val canVerifyAudio = usableWaveform != null && localDuration > 0L

        // First pass: text + length gates, keeping both strict matches and
        // cross-version candidates that could be rescued by audio evidence.
        var sawDurationConflict = false
        val candidates = mutableListOf<Candidate>()
        candidateList.take(5).forEachIndexed { index, meta ->
            // A provider candidate with no title cannot be checked against the
            // local track; proposing it would write an unverified guess.
            val foundTitle = meta.foundTitle?.trim().orEmpty()
            if (foundTitle.isBlank()) return@forEachIndexed
            var rescued = false
            var isAcceptable = CloudMetadataResolver.isAcceptableMatch(
                cleanTitle,
                cleanArtist,
                foundTitle,
                meta.foundArtist ?: "",
                cleanAlbum,
                meta.album ?: ""
            )
            if (!isAcceptable) {
                // The local title/album may carry the wrong version qualifier;
                // audio verification below decides whether this is the same
                // recording.
                isAcceptable = CloudMetadataResolver.isAcceptableMatch(
                    cleanTitle,
                    cleanArtist,
                    foundTitle,
                    meta.foundArtist ?: "",
                    cleanAlbum,
                    meta.album ?: "",
                    ignoreVersion = true,
                )
                rescued = isAcceptable
            }
            // A provider result that failed the title/artist/version check is
            // never proposed, however high its raw provider score was.
            if (!isAcceptable) return@forEachIndexed

            val candidateDuration = meta.durationMs?.takeIf { it > 0 }
            var durationBonus = 0f
            if (localDuration > 0 && candidateDuration != null) {
                val diffMs = abs(localDuration - candidateDuration)
                // Hard length gate: an Unplugged/1:13 version of a 3:30 track
                // or another song's recording is rejected outright.
                if (diffMs > durationTolerance(localDuration)) {
                    // A text-compatible candidate with the wrong length is
                    // evidence that the tags, not the audio, are wrong.
                    sawDurationConflict = true
                    return@forEachIndexed
                }
                durationBonus = when {
                    diffMs <= DURATION_NEAR_MS -> 0.15f
                    diffMs <= DURATION_GOOD_MS -> 0.05f
                    else -> 0f
                }
            }
            // Relaxing the version/album gates needs real audio evidence and a
            // known, matching length. Without those the strict decision stands.
            if (rescued && !durationMatches(localDuration, candidateDuration)) return@forEachIndexed

            candidates.add(Candidate(index, meta, candidateDuration, durationBonus, rescued))
        }

        // Decode each candidate's preview once (in parallel) and correlate it
        // against the local track's envelope.
        val waveformScores: Map<Int, Float?> = if (canVerifyAudio) {
            coroutineScope {
                candidates.map { candidate ->
                    async {
                        val url = candidate.meta.previewUrl
                        val score = if (url.isNullOrBlank()) {
                            null
                        } else {
                            try {
                                val preview = previewLoader.load(context, url)
                                WaveformMatch.score(usableWaveform, localDuration, preview)
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                        }
                        candidate.index to score
                    }
                }.awaitAll().toMap()
            }
        } else {
            emptyMap()
        }

        var sawWaveformConflict = false
        val results = mutableListOf<SuggestedMetadataItem>()
        candidates.forEach { candidate ->
            val meta = candidate.meta
            val waveformScore = waveformScores[candidate.index]
            val verdict = WaveformMatch.verdict(waveformScore)

            // A decoded preview that clearly belongs to another recording is
            // rejected outright, and a rescued cross-version candidate is only
            // accepted when the audio confirms it.
            if (verdict == WaveformVerdict.MISMATCH) {
                sawWaveformConflict = true
                return@forEach
            }
            if (candidate.rescued && verdict != WaveformVerdict.VERIFIED) return@forEach

            var score = meta.matchConfidence.toFloat()
            if (meta.foundTitle != null) {
                score = (score + 0.15f).coerceAtMost(1.0f)
            }
            score = (score + candidate.durationBonus).coerceAtMost(1.0f)

            // Album check: boost only when the candidate really describes the
            // same album, penalise a different/unversioned album instead of
            // handing every non-generic album a blind +0.10 (which used to
            // turn wrong album art into an auto-fix). A rescued match already
            // knows the local album qualifier was wrong, so no penalty there.
            if (!candidate.rescued && cleanAlbum.isNotBlank() && meta.album != null && !ArtworkUtils.isGenericAlbum(meta.album)) {
                val sameAlbumVersion = CloudMetadataResolver.versionQualifiers(cleanAlbum) ==
                    CloudMetadataResolver.versionQualifiers(meta.album)
                val albumSim = CloudMetadataResolver.calculateTokenSimilarity(cleanAlbum, meta.album)
                if (sameAlbumVersion && albumSim >= 0.75) {
                    score = (score + 0.10f).coerceAtMost(1.0f)
                } else if (!sameAlbumVersion || albumSim < 0.35) {
                    score -= 0.25f
                }
            }

            if (verdict == WaveformVerdict.VERIFIED) {
                score = (score + 0.10f).coerceAtMost(1.0f)
            }

            val finalScore = score.coerceIn(0.0f, 1.0f)
            if (finalScore < 0.45f) return@forEach // Skip poor matches

            results.add(
                SuggestedMetadataItem(
                    matchId = "match-${candidate.index + 1}-${meta.foundTitle?.hashCode() ?: song.id}",
                    originalSong = song,
                    suggestedTitle = meta.foundTitle?.takeIf { it.isNotBlank() } ?: cleanTitle,
                    suggestedArtist = meta.foundArtist?.takeIf { it.isNotBlank() } ?: cleanArtist,
                    suggestedAlbum = meta.album?.takeIf { it.isNotBlank() && !ArtworkUtils.isGenericAlbum(it) }
                        ?: song.album.takeIf { !ArtworkUtils.isGenericAlbum(it) }.orEmpty(),
                    // A cloud year such as "1999-05-01" becomes "1999", and a genre
                    // or year the file already had is never replaced by a worse one.
                    suggestedYear = YearParser.parse(meta.year)?.toString()
                        ?: YearParser.parse(suggestedYear)?.toString(),
                    suggestedGenre = GenreNormalizer.normalize(meta.genre)
                        ?: GenreNormalizer.normalize(suggestedGenre),
                    suggestedArtUri = meta.artworkUrl?.takeIf { it.isNotBlank() },
                    confidenceScore = finalScore,
                    durationMs = candidate.durationMs,
                    previewUrl = meta.previewUrl?.takeIf { it.isNotBlank() },
                    waveformMatchScore = waveformScore,
                )
            )
        }

        val primaryAudioMismatch = results.isEmpty() && (sawDurationConflict || sawWaveformConflict)

        // Secondary pass: the title/artist tags may point at another song
        // entirely. Run it only when there is positive evidence the primary
        // match failed (no result, or a duration/waveform conflict) — a preview
        // that merely failed to load is not evidence of a mismatch. Search the
        // album, but score with the cleaned title/artist, and accept only a
        // duration-matched, waveform-verified recording from the same album.
        val mismatchEvidence = results.isEmpty() || sawDurationConflict || sawWaveformConflict
        if (canVerifyAudio && cleanAlbum.isNotBlank() && mismatchEvidence) {
            val albumCandidates = try {
                CloudMetadataResolver.searchMultiple(
                    query = cleanAlbum,
                    cleanTitle = cleanTitle,
                    cleanArtist = cleanArtist,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            val eligible = albumCandidates
                .filter { meta ->
                    val title = meta.foundTitle?.trim().orEmpty()
                    val artist = meta.foundArtist?.trim().orEmpty()
                    val candidateDuration = meta.durationMs?.takeIf { it > 0 }
                    title.isNotBlank() && artist.isNotBlank() &&
                        audioIdentityDurationMatches(localDuration, candidateDuration) &&
                        CloudMetadataResolver.sameAlbumForAudioReplacement(cleanAlbum, meta.album) &&
                        !meta.previewUrl.isNullOrBlank()
                }
                .distinctBy { "${it.foundTitle?.trim()?.lowercase()}|${it.durationMs}" }
            if (eligible.isNotEmpty()) {
                // Strict verification: only spectral-chroma alignment with a
                // preview of the same recording is accepted; a coarse loudness
                // match alone would admit unrelated same-length songs.
                val localFingerprint = localFingerprintLoader.load(context, song.path)
                val scored = scoreAudioIdentityCandidates(
                    context, eligible, usableWaveform, localDuration, localFingerprint
                )
                val maxPrimary = results.maxOfOrNull { it.confidenceScore } ?: 0f
                val replacementScore = maxOf(0.96f, maxPrimary + 0.01f).coerceAtMost(1.0f)
                scored.forEach { candidate ->
                    if (!ChromaMatch.verified(candidate.chromaScore)) return@forEach
                    val meta = candidate.meta
                    val candidateDuration = meta.durationMs
                    val replacement = SuggestedMetadataItem(
                        matchId = "audio-${meta.foundTitle.hashCode()}-${candidateDuration ?: 0L}",
                        originalSong = song,
                        suggestedTitle = meta.foundTitle?.trim().orEmpty(),
                        suggestedArtist = meta.foundArtist?.trim().orEmpty(),
                        suggestedAlbum = meta.album?.takeIf { it.isNotBlank() } ?: song.album,
                        suggestedYear = YearParser.parse(meta.year)?.toString(),
                        suggestedGenre = GenreNormalizer.normalize(meta.genre),
                        suggestedArtUri = meta.artworkUrl?.takeIf { it.isNotBlank() },
                        confidenceScore = replacementScore,
                        durationMs = candidateDuration,
                        previewUrl = meta.previewUrl?.takeIf { it.isNotBlank() },
                        waveformMatchScore = candidate.waveformScore,
                        chromaMatchScore = candidate.chromaScore,
                        audioReplacement = true,
                        audioIdentitySource = AudioIdentitySource.ALBUM_CONTEXT,
                    )
                    // Insert first so a tie with an unverified primary match
                    // still resolves to the audio-confirmed candidate.
                    results.add(0, replacement)
                }
            }
        }

        // Artist-catalog recall: the title/artist tags may name the wrong
        // song by the same artist (a file tagged with one single that really
        // holds another). Search the artist catalog, require a matching
        // length, and accept only a waveform-verified preview. The candidate
        // overrides the file's tags, so audioReplacement stays true and
        // canAutoFix never applies it automatically.
        if (canVerifyAudio && cleanArtist.isNotBlank() && mismatchEvidence) {
            // Search the billed artist and, for multi-artist tags, the primary
            // artist too: a full "A & B" tag can be too specific for the
            // catalog while the primary artist's catalog has the real track.
            val artistTerms = artistRecallTerms(cleanArtist)
            val eligible = artistTerms.flatMap { term ->
                searchArtistCatalog(term)
                    .filter { meta ->
                        val title = meta.foundTitle?.trim().orEmpty()
                        val artist = meta.foundArtist?.trim().orEmpty()
                        val candidateDuration = meta.durationMs?.takeIf { it > 0 }
                        if (title.isBlank() || artist.isBlank()) return@filter false
                        if (!audioIdentityDurationMatches(localDuration, candidateDuration)) return@filter false
                        if (meta.previewUrl.isNullOrBlank()) return@filter false
                        // Same artist context only: an unrelated artist with the
                        // same length must never be proposed from this recall.
                        if (!sameArtistName(term, artist)) return@filter false
                        // A candidate the tags already describe is a normal text
                        // match, not an audio-identified replacement.
                        !CloudMetadataResolver.isAcceptableMatch(
                            cleanTitle, cleanArtist, title, artist, cleanAlbum, meta.album.orEmpty()
                        )
                    }
                    .take(MAX_AUDIO_IDENTITY_CANDIDATES)
            }
                .filter { meta ->
                    val title = meta.foundTitle?.trim().orEmpty()
                    results.none {
                        it.suggestedTitle.equals(title, ignoreCase = true) &&
                            it.durationMs == meta.durationMs
                    }
                }
                .distinctBy {
                    "${it.foundTitle?.trim()?.lowercase()}|${it.foundArtist?.trim()?.lowercase()}|${it.durationMs ?: 0L}"
                }
            if (eligible.isNotEmpty()) {
                // Strict verification: the preview must match the local audio
                // spectrally (chroma), not merely share a loudness shape.
                val localFingerprint = localFingerprintLoader.load(context, song.path)
                val scored = scoreAudioIdentityCandidates(
                    context, eligible, usableWaveform, localDuration, localFingerprint
                )
                val maxPrimary = results.maxOfOrNull { it.confidenceScore } ?: 0f
                val replacementScore = maxOf(0.96f, maxPrimary + 0.01f).coerceAtMost(1.0f)
                scored.forEach { candidate ->
                    if (!ChromaMatch.verified(candidate.chromaScore)) return@forEach
                    val meta = candidate.meta
                    val candidateDuration = meta.durationMs
                    val replacement = SuggestedMetadataItem(
                        matchId = "audio-artist-${meta.foundTitle.hashCode()}-${candidateDuration ?: 0L}",
                        originalSong = song,
                        suggestedTitle = meta.foundTitle?.trim().orEmpty(),
                        suggestedArtist = meta.foundArtist?.trim().orEmpty(),
                        suggestedAlbum = meta.album?.takeIf { it.isNotBlank() } ?: song.album,
                        suggestedYear = YearParser.parse(meta.year)?.toString(),
                        suggestedGenre = GenreNormalizer.normalize(meta.genre),
                        suggestedArtUri = meta.artworkUrl?.takeIf { it.isNotBlank() },
                        confidenceScore = replacementScore,
                        durationMs = candidateDuration,
                        previewUrl = meta.previewUrl?.takeIf { it.isNotBlank() },
                        waveformMatchScore = candidate.waveformScore,
                        chromaMatchScore = candidate.chromaScore,
                        audioReplacement = true,
                        audioIdentitySource = AudioIdentitySource.ARTIST_CATALOG,
                    )
                    results.add(0, replacement)
                }
            }
        }

        if (results.isEmpty() && primaryAudioMismatch) {
            onAudioMismatch?.invoke()
        }

        results.sortedWith(
            compareByDescending<SuggestedMetadataItem> { it.confidenceScore }
                .thenByDescending { it.waveformMatchScore ?: -1f }
        ).forEach { emit(it) }
    }
}
