package com.music.myusiq.utils

import java.util.Locale

/**
 * The small labels on the player page that used to be written inline.
 *
 * Keeping them here lets a plain JVM test cover the text the user reads: the
 * tap-sync offset on the lyrics pill and the size of the audio-quality badge.
 */
object LyricsOffset {

    /**
     * "+0.5s", "0.0s" or "-0.5s" for the given offset.
     *
     * The decimal mark is always a dot: a German phone read "0,0s", which is a
     * number with a thousands separator in some languages and not a time.
     */
    fun label(offsetMs: Long): String {
        val seconds = offsetMs / 1000f
        return if (seconds > 0f) {
            String.format(Locale.US, "+%.1fs", seconds)
        } else {
            String.format(Locale.US, "%.1fs", seconds)
        }
    }
}

/**
 * The audio-quality badge must stay on one line on a narrow phone. The text
 * size steps down below 400 dp so a long "Hi-Res • FLAC • 96.0 kHz" label does
 * not wrap under the artwork.
 */
object QualityBadge {

    const val SMALL_TEXT_SP = 11f
    const val LARGE_TEXT_SP = 12f
    const val SMALL_WIDTH_DP = 400

    /** The largest badge width that still leaves room for the page margins. */
    fun maxWidthDp(screenWidthDp: Int): Int =
        (screenWidthDp - 2 * 32).coerceAtLeast(120)

    fun textSizeSp(screenWidthDp: Int): Float =
        if (screenWidthDp < SMALL_WIDTH_DP) SMALL_TEXT_SP else LARGE_TEXT_SP
}
