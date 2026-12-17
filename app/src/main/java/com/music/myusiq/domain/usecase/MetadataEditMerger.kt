package com.music.myusiq.domain.usecase

import android.net.Uri
import com.music.myusiq.domain.models.PendingTrackEdit
import com.music.myusiq.utils.ArtworkUtils
import com.music.myusiq.utils.CloudMetadata
import com.music.myusiq.utils.GenreNormalizer
import com.music.myusiq.utils.YearParser

/**
 * Applies one online match to a pending edit without blanking fields that
 * already have a value. A provider that returns an empty genre or year leaves
 * the existing value in place, and a placeholder ("Unknown Album") is ignored.
 */
object MetadataEditMerger {

    fun applyOnline(
        current: PendingTrackEdit,
        meta: CloudMetadata,
        artworkUri: Uri? = null,
    ): PendingTrackEdit {
        val title = meta.foundTitle?.trim()?.takeIf { it.isNotEmpty() } ?: current.title
        val artist = meta.foundArtist?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("Unknown Artist", ignoreCase = true) &&
                !it.equals("<unknown>", ignoreCase = true) && !it.equals("Unknown", ignoreCase = true)
        } ?: current.artist
        val album = meta.album?.trim()?.takeIf {
            it.isNotEmpty() && !ArtworkUtils.isGenericAlbum(it)
        } ?: current.album
        val year = YearParser.parse(meta.year)?.toString() ?: current.year
        val genre = GenreNormalizer.normalize(meta.genre) ?: current.genre
        val confidence = if (meta.matchConfidence > 0.0) {
            (meta.matchConfidence * 100.0).toInt().coerceIn(0, 100)
        } else {
            current.matchConfidence
        }
        return current.copy(
            title = title,
            artist = artist,
            album = album,
            year = year,
            genre = genre,
            artworkUri = artworkUri ?: current.artworkUri,
            matchConfidence = confidence,
        )
    }
}
