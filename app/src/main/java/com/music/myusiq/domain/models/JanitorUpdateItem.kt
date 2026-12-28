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
     * True when the track already has artwork of its own on disk, including
     * artwork embedded in the audio file. This flag is set by the scan and
     * kept in the results cache.
     */
    var hasArtwork: Boolean = false,

    /** Stable key for the accepted match, used when the user rejects it. */
    var dismissKey: String = "",

    /**
     * True when the scan found evidence that the current tags do not describe
     * the file's audio, but no alternate track could be verified. The row tells
     * the user to search manually instead of claiming there is nothing to change.
     */
    var audioMismatch: Boolean = false,

    /**
     * True when the proposed edit comes from a candidate recalled by its audio
     * evidence (length + verified preview) rather than by the file's tags.
     * Such a row is always a user-reviewed suggestion, never auto-applied.
     */
    var audioIdentified: Boolean = false
)
