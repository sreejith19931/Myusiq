package com.music.myusiq.ui.components

/**
 * Pure viewport, pan, zoom, seek-bar and waveform mapping math for the audio
 * trimmer. Kept free of Android types so unit tests can prove the behaviour at
 * every zoom level, including above 4x.
 */
object TrimmerMath {
    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 16f

    /** Deepest zoom window (ms) on a song that is longer than this. */
    const val MIN_ZOOM_SPAN_MS = 250f

    /** Minimum distance (ms) kept between the start and end handles. */
    const val MIN_SELECTION_MS = 200f

    /** Visible part of the song, [fromMs] to [toMs]. */
    data class Window(val fromMs: Float, val toMs: Float) {
        val spanMs: Float get() = (toMs - fromMs).coerceAtLeast(1f)
        fun contains(timeMs: Float): Boolean = timeMs >= fromMs && timeMs <= toMs
    }

    private fun safeDuration(durationMs: Float): Float =
        if (durationMs.isNaN() || durationMs <= 0f) 1f else durationMs

    fun clampZoomLevel(zoomLevel: Float): Float =
        if (zoomLevel.isNaN()) MIN_ZOOM else zoomLevel.coerceIn(MIN_ZOOM, MAX_ZOOM)

    /** Time span shown at [zoomLevel]. Never zero and never longer than the song. */
    fun zoomSpan(durationMs: Float, zoomLevel: Float): Float {
        val d = safeDuration(durationMs)
        val span = d / clampZoomLevel(zoomLevel)
        return span.coerceIn(minOf(d, MIN_ZOOM_SPAN_MS), d)
    }

    /** Window of [spanMs] centred on [centerMs], clamped fully inside the song. */
    fun zoomRangeAround(centerMs: Float, spanMs: Float, durationMs: Float): Window {
        val d = safeDuration(durationMs)
        val span = if (spanMs.isNaN()) d else spanMs.coerceIn(minOf(d, 1f), d)
        val maxFrom = (d - span).coerceAtLeast(0f)
        val c = if (centerMs.isNaN()) d / 2f else centerMs
        val from = (c - span / 2f).coerceIn(0f, maxFrom)
        return Window(from, from + span)
    }

    /**
     * Moves the visible window by [deltaMs]. The window can reach the song
     * start and the song end at any zoom level; [spanMs] itself never changes,
     * so this pan has no 4x limit.
     */
    fun panRange(fromMs: Float, spanMs: Float, deltaMs: Float, durationMs: Float): Window {
        val d = safeDuration(durationMs)
        val span = if (spanMs.isNaN()) d else spanMs.coerceIn(minOf(d, 1f), d)
        val maxFrom = (d - span).coerceAtLeast(0f)
        val base = if (fromMs.isNaN()) 0f else fromMs
        val delta = if (deltaMs.isNaN()) 0f else deltaMs
        val from = (base + delta).coerceIn(0f, maxFrom)
        return Window(from, from + span)
    }

    /**
     * Keeps the window when [timeMs] is already inside it, with a small margin
     * at each edge. Otherwise shifts the window just enough to show the time.
     * Used when the seek bar moves the playhead.
     */
    fun ensureVisible(
        fromMs: Float,
        spanMs: Float,
        timeMs: Float,
        durationMs: Float,
        marginFraction: Float = 0.12f,
    ): Window {
        val d = safeDuration(durationMs)
        val span = if (spanMs.isNaN()) d else spanMs.coerceIn(minOf(d, 1f), d)
        if (span >= d) return Window(0f, d)
        val maxFrom = (d - span).coerceAtLeast(0f)
        val from = (if (fromMs.isNaN()) 0f else fromMs).coerceIn(0f, maxFrom)
        val t = (if (timeMs.isNaN()) 0f else timeMs).coerceIn(0f, d)
        val margin = span * marginFraction.coerceIn(0f, 0.5f)
        var newFrom = from
        if (t < from + margin) {
            newFrom = t - margin
        } else if (t > from + span - margin) {
            newFrom = t - span + margin
        }
        newFrom = newFrom.coerceIn(0f, maxFrom)
        return Window(newFrom, newFrom + span)
    }

    /** Time under horizontal position [x] in a waveform [width] px wide. */
    fun timeAtX(x: Float, width: Float, window: Window, durationMs: Float): Float {
        val d = safeDuration(durationMs)
        val span = window.spanMs
        if (width <= 0f || x.isNaN()) return window.fromMs.coerceIn(0f, d)
        return (window.fromMs + (x / width) * span).coerceIn(0f, d)
    }

    /** Horizontal position of [timeMs] in a waveform [width] px wide. */
    fun xForTime(timeMs: Float, width: Float, window: Window): Float {
        if (width <= 0f) return 0f
        return ((timeMs - window.fromMs) / window.spanMs) * width
    }

    /** Seek bar value (0..1 across the whole song) to a song time. */
    fun timeForSeekFraction(fraction: Float, durationMs: Float): Float {
        val d = safeDuration(durationMs)
        val f = if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)
        return f * d
    }

    /** Song time to a seek bar value (0..1 across the whole song). */
    fun fractionForTime(timeMs: Float, durationMs: Float): Float {
        val d = safeDuration(durationMs)
        val t = if (timeMs.isNaN()) 0f else timeMs
        return (t / d).coerceIn(0f, 1f)
    }

    /** Largest allowed start time that keeps the minimum selection length. */
    fun maxSelectionStart(endMs: Float, durationMs: Float): Float {
        val d = safeDuration(durationMs)
        val gap = minOf(d, MIN_SELECTION_MS)
        return (endMs - gap).coerceIn(0f, d)
    }

    /** Smallest allowed end time that keeps the minimum selection length. */
    fun minSelectionEnd(startMs: Float, durationMs: Float): Float {
        val d = safeDuration(durationMs)
        val gap = minOf(d, MIN_SELECTION_MS)
        return (startMs + gap).coerceIn(0f, d)
    }

    /** Which handle a touch belongs to: the nearest one inside [radiusPx], or null. */
    fun nearestHandle(touchX: Float, startX: Float, endX: Float, radiusPx: Float): Handle {
        val dStart = kotlin.math.abs(touchX - startX)
        val dEnd = kotlin.math.abs(touchX - endX)
        return when {
            dStart <= radiusPx && dStart <= dEnd -> Handle.START
            dEnd <= radiusPx -> Handle.END
            else -> Handle.NONE
        }
    }

    enum class Handle { NONE, START, END }

    /** Saved selection/zoom/playhead so a rotation or process death keeps the edit. */
    data class SessionState(
        val selectionStartMs: Float,
        val selectionEndMs: Float,
        val zoomFromMs: Float,
        val zoomToMs: Float,
        val zoomLevel: Float,
        val playheadMs: Float,
    ) {
        fun clamped(durationMs: Float): SessionState {
            val d = safeDuration(durationMs)
            val s = selectionStartMs.coerceIn(0f, d)
            val e = selectionEndMs.coerceIn(s, d)
            val level = clampZoomLevel(zoomLevel)
            val span = zoomSpan(d, level)
            val from = zoomFromMs.coerceIn(0f, (d - span).coerceAtLeast(0f))
            val to = (from + span).coerceAtMost(d)
            return SessionState(s, e, from, to, level, playheadMs.coerceIn(0f, d))
        }
    }
}
