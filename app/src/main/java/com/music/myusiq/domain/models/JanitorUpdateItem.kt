package com.music.myusiq.domain.models

import android.net.Uri
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.JanitorItemType

/**
 * A wrapper for a track song and its suggested metadata edit from the Janitor Scan.
 * This object is used to track which tracks need user intervention or which ones were automatically fixed.
 */
data class JanitorUpdateItem(
    val songId: String,
    val song: Song,
    val currentArtworkUri: Uri?,
    val itemType: JanitorItemType,
    val rawMetadata: Map<String, String?>,
    var proposedEdit: PendingTrackEdit,
    var isSelected: Boolean = true,
    var suggestedMatches: List<SuggestedMetadataItem> = emptyList(),
    /** One pass over every field: what was found, what changes, what is still missing. */
    var fixPlan: com.music.myusiq.domain.usecase.MetadataFixPlan? = null,

    /** True when the genre came from the online match only, so the user can check it. */
    var genreGuessed: Boolean = false,

    /**
     * True when the track already has artwork of its own on disk.
     *
     * [currentArtworkUri] is null on every scanned row, so it cannot answer the
     * review sheet's "Missing art" question. This flag is set by the scan and
     * kept in the results cache.
     */
    var hasArtwork: Boolean = false
)
