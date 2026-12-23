package com.music.myusiq.domain.usecase

import android.content.Context
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.SuggestedMetadataItem
import com.music.myusiq.utils.CloudMetadataResolver
import com.music.myusiq.utils.GenreNormalizer
import com.music.myusiq.utils.YearParser
import com.music.myusiq.utils.YouTubeTitleCleaner
import com.music.myusiq.utils.ArtworkUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.File

/**
 * Use case for searching metadata matches across external databases (iTunes, Deezer, MusicBrainz).
 * Matches are evaluated against acoustic fingerprint properties (e.g. track duration, waveform signature)
 * and sanitized title/artist text.
 */
import kotlin.math.abs

class MatchSearchUseCase {

    companion object {
        /** Minimum score for a match to be applied without user review. */
        const val AUTO_FIX_MIN_CONFIDENCE = 0.85f
        /** Length difference treated as the same recording. */
        const val DURATION_NEAR_MS = 3_000L
        /** Largest difference that still earns a small confidence bonus. */
        const val DURATION_GOOD_MS = 10_000L

        /** Hard length tolerance: 10 s or 5% of the track, whichever is larger. */
        fun durationTolerance(localMs: Long): Long = maxOf(10_000L, localMs / 20)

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
            if (match.confidenceScore < AUTO_FIX_MIN_CONFIDENCE) return false
            if (!durationMatches(song.duration.toLong(), match.durationMs)) return false
            if (match.suggestedTitle.isBlank() || match.suggestedArtist.isBlank() ||
                match.suggestedAlbum.isBlank()
            ) return false
            return sameVersion(song.title, match.suggestedTitle)
        }
    }

    /**
     * Searches for close metadata matches for a track.
     *
     * @param song The original song model.
     * @param fingerprint The acoustic waveform fingerprint string.
     * @param suggestedYear Fallback year hint.
     * @param suggestedGenre Fallback genre hint.
     * @param context Optional Android Context for cache/download operations.
     * @return A Flow emitting candidate SuggestedMetadataItem matches sorted by confidence score.
     */
    fun findMatches(
        song: Song,
        suggestedYear: String?,
        suggestedGenre: String?,
        context: Context? = null
    ): Flow<SuggestedMetadataItem> = flow {
        val (extractedArtist, extractedTitle) = YouTubeTitleCleaner.cleanAndSplit(song.title)
        val cleanTitle = extractedTitle.ifBlank { YouTubeTitleCleaner.cleanTitle(song.title) }.ifBlank { YouTubeTitleCleaner.cleanFilename(song.path) }
        val cleanArtist = if (!YouTubeTitleCleaner.isGenericArtistName(song.artist)) {
            YouTubeTitleCleaner.cleanArtist(song.artist)
        } else if (extractedArtist != "Unknown Artist" && !YouTubeTitleCleaner.isGenericArtistName(extractedArtist)) {
            extractedArtist
        } else ""

        val cleanAlbum = YouTubeTitleCleaner.cleanAlbum(song.album).takeIf { !YouTubeTitleCleaner.isGenericAlbumName(it) } ?: ""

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

        candidateList.take(5).forEachIndexed { index, meta ->
            val isAcceptable = meta.foundTitle == null || CloudMetadataResolver.isAcceptableMatch(
                cleanTitle,
                cleanArtist,
                meta.foundTitle,
                meta.foundArtist ?: "",
                cleanAlbum,
                meta.album ?: ""
            )
            // A provider result that failed the title/artist/version check is
            // never proposed, however high its raw provider score was.
            if (!isAcceptable) return@forEachIndexed

            val candidateDuration = meta.durationMs?.takeIf { it > 0 }
            var durationBonus = 0f
            if (localDuration > 0 && candidateDuration != null) {
                val diffMs = abs(localDuration - candidateDuration)
                // Hard length gate: an Unplugged/1:13 version of a 3:30 track
                // or another song's recording is rejected outright.
                if (diffMs > durationTolerance(localDuration)) return@forEachIndexed
                durationBonus = when {
                    diffMs <= DURATION_NEAR_MS -> 0.15f
                    diffMs <= DURATION_GOOD_MS -> 0.05f
                    else -> 0f
                }
            }

            var score = meta.matchConfidence.toFloat()
            if (meta.foundTitle != null) {
                score = (score + 0.15f).coerceAtMost(1.0f)
            }
            score = (score + durationBonus).coerceAtMost(1.0f)

            // Album check: boost only when the candidate really describes the
            // same album, penalise a different/unversioned album instead of
            // handing every non-generic album a blind +0.10 (which used to
            // turn wrong album art into an auto-fix).
            if (cleanAlbum.isNotBlank() && meta.album != null && !ArtworkUtils.isGenericAlbum(meta.album)) {
                val sameAlbumVersion = CloudMetadataResolver.versionQualifiers(cleanAlbum) ==
                    CloudMetadataResolver.versionQualifiers(meta.album)
                val albumSim = CloudMetadataResolver.calculateTokenSimilarity(cleanAlbum, meta.album)
                if (sameAlbumVersion && albumSim >= 0.75) {
                    score = (score + 0.10f).coerceAtMost(1.0f)
                } else if (!sameAlbumVersion || albumSim < 0.35) {
                    score -= 0.25f
                }
            }

            val finalScore = score.coerceIn(0.0f, 1.0f)
            if (finalScore < 0.45f) return@forEachIndexed // Skip poor matches

            val item = SuggestedMetadataItem(
                matchId = "match-${index + 1}-${meta.foundTitle?.hashCode() ?: song.id}",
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
                durationMs = candidateDuration
            )
            emit(item)
        }
    }
}
