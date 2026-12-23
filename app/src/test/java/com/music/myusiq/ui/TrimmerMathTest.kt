package com.music.myusiq.ui

import com.music.myusiq.ui.components.TrimmerMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure tests for the trimmer zoom, scroll and seek mapping.
 * The reported bug was that zooming above 4x stopped the waveform from
 * scrolling sideways and broke seeking; every case here runs above 4x too.
 */
class TrimmerMathTest {

    private val duration = 600_000f // 10:00 song

    @Test
    fun `zoom span shrinks with each step up to 16x`() {
        assertEquals(600_000f, TrimmerMath.zoomSpan(duration, 1f), 0.01f)
        assertEquals(300_000f, TrimmerMath.zoomSpan(duration, 2f), 0.01f)
        assertEquals(150_000f, TrimmerMath.zoomSpan(duration, 4f), 0.01f)
        assertEquals(75_000f, TrimmerMath.zoomSpan(duration, 8f), 0.01f)
        assertEquals(37_500f, TrimmerMath.zoomSpan(duration, 16f), 0.01f)
    }

    @Test
    fun `zoom level is clamped to the supported range`() {
        assertEquals(16f, TrimmerMath.clampZoomLevel(32f), 0.001f)
        assertEquals(16f, TrimmerMath.clampZoomLevel(16f), 0.001f)
        assertEquals(1f, TrimmerMath.clampZoomLevel(0.25f), 0.001f)
        assertEquals(1f, TrimmerMath.clampZoomLevel(Float.NaN), 0.001f)
        assertEquals(8f, TrimmerMath.clampZoomLevel(8f), 0.001f)
    }

    @Test
    fun `zoom range stays inside the song at every zoom level`() {
        for (zoom in listOf(1f, 2f, 4f, 8f, 16f)) {
            val span = TrimmerMath.zoomSpan(duration, zoom)
            val window = TrimmerMath.zoomRangeAround(duration / 2f, span, duration)
            assertEquals(span, window.spanMs, 0.01f)
            assertTrue("from must not be negative at ${zoom}x", window.fromMs >= 0f)
            assertTrue("to must not pass the end at ${zoom}x", window.toMs <= duration + 0.01f)
        }
    }

    @Test
    fun `at 4x the window can be panned to the start and to the end`() {
        val span = TrimmerMath.zoomSpan(duration, 4f)
        val middle = TrimmerMath.zoomRangeAround(duration / 2f, span, duration)
        val toStart = TrimmerMath.panRange(middle.fromMs, span, -duration, duration)
        assertEquals(0f, toStart.fromMs, 0.01f)
        assertEquals(span, toStart.toMs, 0.01f)
        val toEnd = TrimmerMath.panRange(middle.fromMs, span, duration, duration)
        assertEquals(duration - span, toEnd.fromMs, 0.01f)
        assertEquals(duration, toEnd.toMs, 0.01f)
    }

    @Test
    fun `above 4x the pan still reaches both ends of the song`() {
        for (zoom in listOf(8f, 16f)) {
            val span = TrimmerMath.zoomSpan(duration, zoom)
            val middle = TrimmerMath.zoomRangeAround(duration / 2f, span, duration)

            val toStart = TrimmerMath.panRange(middle.fromMs, span, -duration, duration)
            assertEquals("${zoom}x must reach the song start", 0f, toStart.fromMs, 0.01f)
            assertEquals("${zoom}x keeps its span at the start", span, toStart.spanMs, 0.01f)

            val toEnd = TrimmerMath.panRange(middle.fromMs, span, duration, duration)
            assertEquals("${zoom}x must reach the song end", duration, toEnd.toMs, 0.01f)
            assertEquals("${zoom}x keeps its span at the end", span, toEnd.spanMs, 0.01f)
        }
    }

    @Test
    fun `repeated pans walk the whole song at 8x without getting stuck`() {
        val zoom = 8f
        val span = TrimmerMath.zoomSpan(duration, zoom)
        var window = TrimmerMath.zoomRangeAround(0f, span, duration)
        assertEquals(0f, window.fromMs, 0.01f)

        var steps = 0
        while (window.toMs < duration - 0.01f && steps < 100) {
            window = TrimmerMath.panRange(window.fromMs, span, span, duration)
            steps++
        }
        assertEquals(duration, window.toMs, 0.01f)
        assertEquals((duration / span).toInt() - 1, steps)

        // And all the way back to the start.
        window = TrimmerMath.panRange(window.fromMs, span, -duration, duration)
        assertEquals(0f, window.fromMs, 0.01f)
    }

    @Test
    fun `panning a fully zoomed-out song changes nothing`() {
        val span = TrimmerMath.zoomSpan(duration, 1f)
        val window = TrimmerMath.panRange(0f, span, 50_000f, duration)
        assertEquals(0f, window.fromMs, 0.01f)
        assertEquals(duration, window.toMs, 0.01f)
    }

    @Test
    fun `seek bar fraction maps across the whole song at 8x`() {
        assertEquals(0f, TrimmerMath.timeForSeekFraction(0f, duration), 0.01f)
        assertEquals(300_000f, TrimmerMath.timeForSeekFraction(0.5f, duration), 0.01f)
        assertEquals(600_000f, TrimmerMath.timeForSeekFraction(1f, duration), 0.01f)
        assertEquals(0f, TrimmerMath.timeForSeekFraction(-1f, duration), 0.01f)
        assertEquals(duration, TrimmerMath.timeForSeekFraction(2f, duration), 0.01f)
        assertEquals(0.5f, TrimmerMath.fractionForTime(300_000f, duration), 0.0001f)
        assertEquals(0f, TrimmerMath.fractionForTime(-5f, duration), 0.0001f)
        assertEquals(1f, TrimmerMath.fractionForTime(duration + 5f, duration), 0.0001f)
    }

    @Test
    fun `seeking while zoomed moves the waveform window to the playhead`() {
        val zoom = 8f
        val span = TrimmerMath.zoomSpan(duration, zoom)
        val before = TrimmerMath.zoomRangeAround(duration / 2f, span, duration)
        assertTrue(before.contains(300_000f))
        assertTrue(!before.contains(590_000f))

        // Seek to near the end: the window follows and keeps the same span.
        val seekTime = TrimmerMath.timeForSeekFraction(0.99f, duration)
        val after = TrimmerMath.ensureVisible(before.fromMs, span, seekTime, duration)
        assertTrue("window must include the seek position", after.contains(seekTime))
        assertEquals(span, after.spanMs, 0.01f)
        assertEquals(duration, after.toMs, 0.01f)

        // Seek to the start: the window follows to 0.
        val toStart = TrimmerMath.ensureVisible(before.fromMs, span, 0f, duration)
        assertEquals(0f, toStart.fromMs, 0.01f)
        assertTrue(toStart.contains(0f))

        // A seek inside the current window leaves the window where it was.
        val inside = TrimmerMath.ensureVisible(before.fromMs, span, before.fromMs + span / 2f, duration)
        assertEquals(before.fromMs, inside.fromMs, 0.01f)
        assertEquals(before.toMs, inside.toMs, 0.01f)
    }

    @Test
    fun `waveform tap maps to time inside the zoomed window above 4x`() {
        val zoom = 8f
        val span = TrimmerMath.zoomSpan(duration, zoom)
        val window = TrimmerMath.panRange(100_000f, span, 0f, duration)
        val width = 1000f

        assertEquals(window.fromMs, TrimmerMath.timeAtX(0f, width, window, duration), 0.01f)
        assertEquals(window.toMs, TrimmerMath.timeAtX(width, width, window, duration), 0.01f)
        assertEquals(window.fromMs + span / 2f, TrimmerMath.timeAtX(width / 2f, width, window, duration), 0.01f)

        val time = TrimmerMath.timeAtX(400f, width, window, duration)
        assertEquals(400f, TrimmerMath.xForTime(time, width, window), 0.01f)

        // After a seek far outside the window, the playhead maps inside the new window.
        val seekTime = TrimmerMath.timeForSeekFraction(0.95f, duration)
        val followed = TrimmerMath.ensureVisible(window.fromMs, span, seekTime, duration)
        val x = TrimmerMath.xForTime(seekTime, width, followed)
        assertTrue("playhead must be on screen after the follow, was $x", x in 0f..width)
    }

    @Test
    fun `selection handles keep the minimum gap at every zoom`() {
        assertEquals(299_800f, TrimmerMath.maxSelectionStart(300_000f, duration), 0.01f)
        assertEquals(300_200f, TrimmerMath.minSelectionEnd(300_000f, duration), 0.01f)
        // A song shorter than the minimum gap still produces a valid selection.
        assertEquals(0f, TrimmerMath.maxSelectionStart(100f, 100f), 0.01f)
        assertEquals(100f, TrimmerMath.minSelectionEnd(0f, 100f), 0.01f)
    }

    @Test
    fun `short or missing durations never break the math`() {
        assertEquals(1f, TrimmerMath.zoomSpan(0f, 8f), 0.01f)
        assertEquals(1f, TrimmerMath.zoomSpan(Float.NaN, 16f), 0.01f)
        assertEquals(0f, TrimmerMath.timeAtX(50f, 0f, TrimmerMath.Window(0f, 100f), duration), 0.01f)
        assertEquals(0f, TrimmerMath.fractionForTime(Float.NaN, duration), 0.0001f)
        assertTrue(TrimmerMath.zoomSpan(120f, 16f) <= 120f)
        assertEquals(120f, TrimmerMath.zoomSpan(120f, 16f), 0.01f)
    }
}
