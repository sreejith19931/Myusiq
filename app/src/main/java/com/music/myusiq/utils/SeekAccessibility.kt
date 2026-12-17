package com.music.myusiq.utils

import kotlin.math.max

/**
 * The step, the progress maths and the spoken text for the player seek bar.
 * Free of Android code, so all of it is checked without a device.
 */
object SeekAccessibility {
    /**
     * One screen-reader scroll moves the position by this share of the track,
     * the same step a normal seek bar uses. A fixed number of seconds would
     * move a long track far too slowly and a short clip far too fast.
     */
    const val STEP_FRACTION = 0.05f

    /** The smallest step, so a very short clip still moves. */
    const val MIN_STEP_MS = 1_000L

    /** The step in milliseconds for a track of [durationMs]. */
    fun stepMs(durationMs: Long): Long =
        if (durationMs > 0L) max(MIN_STEP_MS, (durationMs * STEP_FRACTION).toLong()) else MIN_STEP_MS

    /** The same step as a fraction of the whole track (0..1). */
    fun stepFraction(durationMs: Long): Float =
        if (durationMs > 0L) (stepMs(durationMs).toFloat() / durationMs).coerceIn(0.0001f, 1f) else STEP_FRACTION

    /**
     * The ACTION_SET_PROGRESS argument is a percentage of the range. TalkBack
     * sends 0..100; a caller that sends 0..1 is accepted too, so a future
     * platform change cannot land past the end of the track.
     */
    fun progressFromArgument(value: Float): Float =
        if (value > 1f) (value / 100f).coerceIn(0f, 1f) else value.coerceIn(0f, 1f)

    /** "1 minute 12 seconds of 3 minutes 40 seconds". */
    fun describe(positionMs: Long, durationMs: Long): String {
        if (durationMs <= 0L) return ""
        val position = positionMs.coerceIn(0L, durationMs)
        return "${spoken(position)} of ${spoken(durationMs)}"
    }

    /**
     * A slider label plus its spoken value, for example "Bass boost, 40%".
     * Kept here so every custom control in the equalizer labels itself the
     * same way and a plain JVM test covers the wording.
     */
    fun sliderValue(label: String, valueText: String): String =
        "$label, $valueText"

    /** "Bass boost, 40%" from a 0..100 percent value. */
    fun sliderPercent(label: String, progress: Int, max: Int): String {
        if (max <= 0) return sliderValue(label, "0%")
        val percent = ((progress.toLong() * 100L) / max.toLong()).toInt().coerceIn(0, 100)
        return sliderValue(label, "$percent%")
    }

    /** The spoken time, or [fallback] when there is no length to read yet. */
    fun labelOrFallback(spoken: String, fallback: String): String =
        spoken.ifBlank { fallback }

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
