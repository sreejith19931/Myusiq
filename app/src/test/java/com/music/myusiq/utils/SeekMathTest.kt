package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class SeekMathTest {

    private val duration = 200_000L
    private val width = 1000

    @Test
    fun `a tap at the left edge is the start`() {
        assertEquals(0L, SeekMath.targetMs(0f, width, duration))
        assertEquals(0f, SeekMath.fractionAt(0f, width), 0.0001f)
    }

    @Test
    fun `a tap at the right edge is the end`() {
        assertEquals(duration, SeekMath.targetMs(width.toFloat(), width, duration))
        assertEquals(1f, SeekMath.fractionAt(width.toFloat(), width), 0.0001f)
    }

    @Test
    fun `a tap in the middle is half the song`() {
        assertEquals(100_000L, SeekMath.targetMs(width / 2f, width, duration))
    }

    @Test
    fun `a tap past either edge stays inside the song`() {
        assertEquals(0L, SeekMath.targetMs(-40f, width, duration))
        assertEquals(duration, SeekMath.targetMs(width + 40f, width, duration))
    }

    @Test
    fun `a zero width track is the start, not a divide by zero`() {
        assertEquals(0f, SeekMath.fractionAt(50f, 0), 0.0001f)
        assertEquals(0L, SeekMath.targetMs(50f, 0, duration))
    }

    @Test
    fun `a song with no length gives no target`() {
        assertEquals(0L, SeekMath.targetMs(width / 2f, width, 0L))
    }

    @Test
    fun `the dragged time is shown as minutes and seconds`() {
        assertEquals("0:00", SeekMath.targetText(0f, width, duration))
        assertEquals("1:40", SeekMath.targetText(width / 2f, width, duration))
        assertEquals("3:20", SeekMath.targetText(width.toFloat(), width, duration))
    }

    @Test
    fun `the touch strip is at least 48 dp`() {
        assertEquals(48, SeekMath.MIN_TOUCH_DP)
    }
}
