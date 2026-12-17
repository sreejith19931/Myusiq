package com.music.myusiq.wear.surface

/**
 * One playback state as the watch surfaces (tile, complication, ambient
 * screen) show it. Pure Kotlin, so a plain JVM test covers every mapping.
 */
data class WearNowPlayingSnapshot(
    val isPlaying: Boolean = false,
    val title: String = NO_TRACK,
    val artist: String = DEFAULT_ARTIST,
) {
    companion object {
        const val NO_TRACK = "No Track Playing"
        const val DEFAULT_ARTIST = "Myusiq"
    }
}

/**
 * Mapping from the cached phone state to the short text a surface can show.
 *
 * A Wear OS short-text complication allows at most 7 characters of main text,
 * so the play state is the short text and the song title goes into the title
 * field, where the watch face can show more.
 */
object WearSurfaceState {

    fun snapshot(isPlaying: Boolean, title: String?, artist: String?): WearNowPlayingSnapshot =
        WearNowPlayingSnapshot(
            isPlaying = isPlaying,
            title = title?.takeIf { it.isNotBlank() } ?: WearNowPlayingSnapshot.NO_TRACK,
            artist = artist?.takeIf { it.isNotBlank() } ?: WearNowPlayingSnapshot.DEFAULT_ARTIST,
        )

    /** True when the phone has sent a real track. */
    fun hasTrack(snapshot: WearNowPlayingSnapshot): Boolean =
        snapshot.title.isNotBlank() && snapshot.title != WearNowPlayingSnapshot.NO_TRACK

    /** Main tile line: the title, or the app name when nothing is playing. */
    fun tileTitle(snapshot: WearNowPlayingSnapshot): String =
        if (hasTrack(snapshot)) snapshot.title else WearNowPlayingSnapshot.DEFAULT_ARTIST

    /** Second tile line: the artist, or a hint to open the phone app. */
    fun tileSubtitle(snapshot: WearNowPlayingSnapshot): String =
        if (hasTrack(snapshot)) snapshot.artist else EMPTY_HINT

    /** Short text for a complication, at most 7 characters. */
    fun complicationStatus(snapshot: WearNowPlayingSnapshot): String = when {
        !hasTrack(snapshot) -> "Myusiq"
        snapshot.isPlaying -> "Playing"
        else -> "Paused"
    }

    /** Title shown by a watch face next to the status. */
    fun complicationTitle(snapshot: WearNowPlayingSnapshot): String =
        if (hasTrack(snapshot)) snapshot.title else WearNowPlayingSnapshot.DEFAULT_ARTIST

    /** Accessibility description for the complication data. */
    fun complicationDescription(snapshot: WearNowPlayingSnapshot): String =
        if (hasTrack(snapshot)) {
            "Myusiq ${if (snapshot.isPlaying) "playing" else "paused"}: ${snapshot.title}" +
                if (snapshot.artist.isNotBlank()) " by ${snapshot.artist}" else ""
        } else {
            "Myusiq music player"
        }

    const val EMPTY_HINT = "Open Myusiq on your phone"
    const val MAX_COMPLICATION_TEXT = 7
}

/**
 * Colours and visibility for the low-power ambient (always-on) screen.
 *
 * Pure black background, two dim grey text colours only, no artwork and no
 * buttons: this keeps the display in a low-power state and avoids burn-in.
 */
object WearAmbientStyle {
    const val BACKGROUND = 0xFF000000.toInt()
    const val TEXT = 0xFFB0B0B0.toInt()
    const val SECONDARY = 0xFF808080.toInt()
    const val PROGRESS = 0xFF909090.toInt()

    fun showArtwork(isAmbient: Boolean): Boolean = !isAmbient
    fun showControls(isAmbient: Boolean): Boolean = !isAmbient
    fun showProgress(isAmbient: Boolean): Boolean = isAmbient
}
