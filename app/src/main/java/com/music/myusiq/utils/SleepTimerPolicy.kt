package com.music.myusiq.utils

/** Where playback should stop: off, end of the current track, or end of the queue. */
enum class SleepEndMode { OFF, TRACK, QUEUE }

/**
 * Pure rules for the sleep timer v2 end modes (F7). The service uses the same
 * rules so a unit test covers the fade trigger and the stop point.
 */
object SleepTimerPolicy {

    /** The fade starts this long before the stop point. */
    const val FADE_WINDOW_MS = 10_000L

    fun parseEndMode(raw: String?): SleepEndMode = when (raw?.trim()?.lowercase()) {
        "track", "current", "song" -> SleepEndMode.TRACK
        "queue", "album", "playlist", "end" -> SleepEndMode.QUEUE
        "off", "none", "cancel", null, "" -> SleepEndMode.OFF
        else -> SleepEndMode.OFF
    }

    fun modeName(mode: SleepEndMode): String = when (mode) {
        SleepEndMode.TRACK -> "track"
        SleepEndMode.QUEUE -> "queue"
        SleepEndMode.OFF -> "off"
    }

    /** True when [mode] ends after the item that is playing now. */
    fun stopsAfterCurrentItem(mode: SleepEndMode): Boolean = mode == SleepEndMode.TRACK

    /** True when [mode] ends once the queue has no next item. */
    fun stopsAtEndOfQueue(mode: SleepEndMode, hasNextMediaItem: Boolean): Boolean =
        mode == SleepEndMode.QUEUE && !hasNextMediaItem

    /**
     * True when the fade must start now: inside the fade window and the item
     * is the last one this mode stops after.
     */
    fun shouldStartFade(
        mode: SleepEndMode,
        remainingMs: Long,
        hasNextMediaItem: Boolean,
        crossfadeRunning: Boolean = false,
    ): Boolean {
        if (mode == SleepEndMode.OFF) return false
        if (remainingMs <= 0L || remainingMs > FADE_WINDOW_MS) return false
        val stopHere = when (mode) {
            SleepEndMode.TRACK -> true
            SleepEndMode.QUEUE -> !hasNextMediaItem
            SleepEndMode.OFF -> false
        }
        if (!stopHere) return false
        // A crossfade may already be fading the outgoing side to silence.
        return !crossfadeRunning
    }

    /** Fade duration: the remaining time on the track, never below half a second. */
    fun fadeDurationMs(remainingMs: Long): Long = remainingMs.coerceIn(500L, FADE_WINDOW_MS)
}
