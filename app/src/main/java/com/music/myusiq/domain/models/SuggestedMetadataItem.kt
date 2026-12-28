package com.music.myusiq.domain.models

import com.music.myusiq.domain.models.Song

/**
 * Represents a potential metadata match found by the system.
 */
data class SuggestedMetadataItem(
    val matchId: String,
    val originalSong: Song,
    val suggestedTitle: String,
    val suggestedArtist: String,
    val suggestedAlbum: String,
    val suggestedYear: String?,
    val suggestedGenre: String?,
    val suggestedArtUri: String?,
    val confidenceScore: Float,
    /** Provider-reported length of the matched recording, when known. */
    val durationMs: Long? = null,
    /** Provider's preview clip used for the waveform check, when available. */
    val previewUrl: String? = null,
    /**
     * Waveform correlation against the local track (0..1), or null when no
     * preview evidence could be checked.
     */
    val waveformMatchScore: Float? = null,
    /**
     * Spectral-chroma alignment against the local track (0..1), or null when
     * it could not be computed. Audio-identified replacements require this.
     */
    val chromaMatchScore: Float? = null,
    /**
     * True when the candidate was identified from the audio itself (duration +
     * verified preview) because the current title/artist tags point elsewhere.
     * Such a candidate is always a user-reviewed suggestion, never auto-fix.
     */
    val audioReplacement: Boolean = false,
    /**
     * How an audio-identified replacement was recalled, when [audioReplacement]
     * is true. Tier 1 uses only catalog context plus a verified preview, so the
     * evidence stays on the candidate for the review row and diagnostics.
     */
    val audioIdentitySource: AudioIdentitySource? = null,
)

/** Catalog context used to recall a candidate when the file's tags are wrong. */
enum class AudioIdentitySource {
    /** Searched the file's album; preview audio confirmed a same-album track. */
    ALBUM_CONTEXT,
    /** Searched the file's artist catalog; preview audio confirmed the track. */
    ARTIST_CATALOG,
}

/**
 * Defines the different types of actions the Janitor Scan can take on a track.
 */
enum class JanitorItemType {
    /** Automatic fix: Metadata is corrected based on high confidence or system rules. */
    AUTO_FIX,
    /** Suggestion: Metadata requires user review and confirmation. */
    SUGGESTION,
    /** No action needed: Track is clean or irrelevant. */
    NONE
}