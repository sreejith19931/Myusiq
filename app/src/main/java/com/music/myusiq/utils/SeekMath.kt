package com.music.myusiq.utils

import kotlin.math.roundToLong

/**
 * The position a finger picks on the player seek bar.
 *
 * Kept free of Android code, so a tap anywhere on the track can be checked
 * against a plain unit test.
 */
object SeekMath {

    /** The bar is at least this tall, so a thumb can hit it. */
    const val MIN_TOUCH_DP = 48

    /** Where a touch at [x] sits on a track of [width]. 0 at the left, 1 at the right. */
    fun fractionAt(x: Float, width: Int): Float {
        if (width <= 0) return 0f
        return (x / width.toFloat()).coerceIn(0f, 1f)
    }

    /** The track time a touch at [x] asks for. */
    fun targetMs(x: Float, width: Int, durationMs: Long): Long {
        if (durationMs <= 0L) return 0L
        return (fractionAt(x, width) * durationMs).roundToLong().coerceIn(0L, durationMs)
    }

    /** The time under the finger while it drags, as minutes:seconds. */
    fun targetText(x: Float, width: Int, durationMs: Long): String {
        val totalSeconds = (targetMs(x, width, durationMs) / 1000L).toInt()
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%d:%02d".format(minutes, seconds)
    }
}
