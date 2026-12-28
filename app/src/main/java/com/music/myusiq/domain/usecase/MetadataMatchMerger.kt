package com.music.myusiq.domain.usecase

import com.music.myusiq.domain.models.SuggestedMetadataItem
import com.music.myusiq.utils.ArtworkUtils
import com.music.myusiq.utils.CloudMetadataResolver
import com.music.myusiq.utils.GenreNormalizer
import com.music.myusiq.utils.YearParser

/**
 * Picks one complete match from the provider candidates.
 *
 * A track match is not finished while year, genre, album or cover is blank
 * because one provider (Deezer has no year or genre) answered first. Fields
 * from another candidate for the same title and artist fill those blanks, and
 * a complete candidate is preferred over an incomplete one with a similar
 * score.
 */
object MetadataMatchMerger {

    private val NON_WORD = Regex("[^a-z0-9]+")

    /** How many of the six fields this candidate can fill (0..6). */
    fun completeness(item: SuggestedMetadataItem): Int {
        var count = 0
        if (item.suggestedTitle.isNotBlank()) count++
        if (usableArtist(item.suggestedArtist)) count++
        if (usableAlbum(item.suggestedAlbum)) count++
        if (YearParser.parse(item.suggestedYear) != null) count++
        if (GenreNormalizer.normalize(item.suggestedGenre) != null) count++
        if (!item.suggestedArtUri.isNullOrBlank()) count++
        return count
    }

    /** Fills blank fields of [primary] from [extra]; present fields stay. */
    fun merge(primary: SuggestedMetadataItem, extra: SuggestedMetadataItem): SuggestedMetadataItem {
        // Never copy fields or cover art across different recordings.
        if (!compatible(primary, extra)) return primary
        return primary.copy(
            suggestedTitle = primary.suggestedTitle.takeIf { it.isNotBlank() } ?: extra.suggestedTitle,
            suggestedArtist = if (usableArtist(primary.suggestedArtist)) primary.suggestedArtist else extra.suggestedArtist,
            suggestedAlbum = if (usableAlbum(primary.suggestedAlbum)) primary.suggestedAlbum else extra.suggestedAlbum,
            suggestedYear = YearParser.parse(primary.suggestedYear)?.toString()
                ?: YearParser.parse(extra.suggestedYear)?.toString(),
            suggestedGenre = GenreNormalizer.normalize(primary.suggestedGenre)
                ?: GenreNormalizer.normalize(extra.suggestedGenre),
            suggestedArtUri = primary.suggestedArtUri?.takeIf { it.isNotBlank() } ?: extra.suggestedArtUri,
        )
    }

    /** Same recording: same song/version AND a compatible known length. */
    private fun compatible(a: SuggestedMetadataItem, b: SuggestedMetadataItem): Boolean {
        if (!sameSong(a, b)) return false
        val da = a.durationMs
        val db = b.durationMs
        if (da != null && da > 0L && db != null && db > 0L) {
            val tolerance = maxOf(10_000L, maxOf(da, db) / 20)
            if (kotlin.math.abs(da - db) > tolerance) return false
        }
        return true
    }

    /**
     * The best candidate, with missing fields filled from the other candidates
     * that describe the same recording.
     */
    fun pickBest(candidates: List<SuggestedMetadataItem>): SuggestedMetadataItem? {
        if (candidates.isEmpty()) return null
        val sorted = candidates.sortedWith(
            compareByDescending<SuggestedMetadataItem> { it.confidenceScore }
                .thenByDescending { completeness(it) }
        )
        var best = sorted.first()
        for (other in sorted.drop(1)) {
            if (other.confidenceScore >= best.confidenceScore - 0.12f && compatible(best, other)) {
                best = merge(best, other)
            }
        }
        val bestCount = completeness(best)
        if (bestCount < 6) {
            val alternative = sorted.drop(1)
                .filter { it.confidenceScore >= best.confidenceScore - 0.12f && compatible(best, it) }
                .maxByOrNull { completeness(it) * 0.05f + it.confidenceScore }
            if (alternative != null && completeness(alternative) > bestCount) {
                best = merge(best, alternative)
            }
        }
        return best
    }

    private fun usableArtist(value: String?): Boolean {
        val text = value?.trim().orEmpty()
        return text.isNotEmpty() && !text.equals("Unknown Artist", ignoreCase = true) &&
            !text.equals("<unknown>", ignoreCase = true) && !text.equals("Unknown", ignoreCase = true)
    }

    private fun usableAlbum(value: String?): Boolean {
        val text = value?.trim().orEmpty()
        return text.isNotEmpty() && !ArtworkUtils.isGenericAlbum(text)
    }

    private fun normalize(value: String): String =
        value.lowercase().replace(NON_WORD, " ").trim()

    internal fun sameSong(a: SuggestedMetadataItem, b: SuggestedMetadataItem): Boolean {
        val titleA = normalize(a.suggestedTitle)
        val titleB = normalize(b.suggestedTitle)
        if (titleA.isBlank() || titleB.isBlank()) return false
        // Never merge fields/art between different recording versions:
        // "Alaakaa Loova Unplugged" and "Alaakaa Loova" are not the same song.
        if (CloudMetadataResolver.versionQualifiers(a.suggestedTitle) !=
            CloudMetadataResolver.versionQualifiers(b.suggestedTitle)
        ) return false
        val titleOk = titleA == titleB || titleA.contains(titleB) || titleB.contains(titleA)
        if (!titleOk) return false

        // Different albums mean different releases, so artwork must not be
        // borrowed from another album's candidate.
        if (usableAlbum(a.suggestedAlbum) && usableAlbum(b.suggestedAlbum)) {
            if (CloudMetadataResolver.versionQualifiers(a.suggestedAlbum) !=
                CloudMetadataResolver.versionQualifiers(b.suggestedAlbum)
            ) return false
            if (CloudMetadataResolver.calculateTokenSimilarity(a.suggestedAlbum, b.suggestedAlbum) < 0.35) {
                return false
            }
        }

        val artistA = normalize(a.suggestedArtist)
        val artistB = normalize(b.suggestedArtist)
        val artistAOk = artistA.isNotBlank() && !artistA.contains("unknown")
        val artistBOk = artistB.isNotBlank() && !artistB.contains("unknown")
        if (!artistAOk || !artistBOk) return true
        return artistA == artistB || artistA.contains(artistB) || artistB.contains(artistA)
    }
}
