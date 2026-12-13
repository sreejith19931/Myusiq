package com.music.myusiq.utils

/**
 * The step and the spoken text for the player seek bar. Kept free of Android
 * code so the step and the wording can be checked without a device.
 */
object SeekAccessibility {
    /** One swipe up or down moves the position by this much. */
    const val STEP_MS = 5_000L

    /** The progress (0..1) one step covers on a track of [durationMs]. */
    fun stepFraction(durationMs: Long): Float =
        if (durationMs > 0) (STEP_MS.toFloat() / durationMs).coerceIn(0.001f, 1f) else 0.05f

    /** "1 minute 12 seconds of 3 minutes 40 seconds". */
    fun describe(positionMs: Long, durationMs: Long): String {
        if (durationMs <= 0L) return ""
        val position = positionMs.coerceIn(0L, durationMs)
        return "${spoken(position)} of ${spoken(durationMs)}"
    }

    private fun spoken(ms: Long): String {
        val totalSeconds = (ms / 1000L).toInt()
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        val parts = mutableListOf<String>()
        if (hours > 0) parts += count(hours, "hour")
        if (minutes > 0) parts += count(minutes, "minute")
        if (seconds > 0 || parts.isEmpty()) parts += count(seconds, "second")
        return parts.joinToString(" ")
    }

    private fun count(value: Int, unit: String): String =
        "$value $unit${if (value == 1) "" else "s"}"
}
