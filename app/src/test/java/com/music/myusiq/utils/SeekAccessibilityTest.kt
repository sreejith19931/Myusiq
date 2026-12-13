package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class SeekAccessibilityTest {

    @Test
    fun `one step is five seconds on a real track`() {
        val duration = 220_000L // 3 minutes 40 seconds
        val step = SeekAccessibility.stepFraction(duration)

        assertEquals(5_000L, (step * duration).toLong())
    }

    @Test
    fun `the step is the same forward and back`() {
        val duration = 220_000L
        val position = 72_000L

        val forward = position + (SeekAccessibility.stepFraction(duration) * duration).toLong()
        val back = forward - (SeekAccessibility.stepFraction(duration) * duration).toLong()

        assertEquals(77_000L, forward)
        assertEquals(72_000L, back)
    }

    @Test
    fun `the position is read like a time`() {
        assertEquals(
            "1 minute 12 seconds of 3 minutes 40 seconds",
            SeekAccessibility.describe(72_000L, 220_000L),
        )
    }

    @Test
    fun `a single unit is read without an s`() {
        assertEquals("1 second of 1 minute", SeekAccessibility.describe(1_000L, 60_000L))
    }

    @Test
    fun `hours are read for a long track`() {
        assertEquals(
            "1 hour 2 minutes of 2 hours",
            SeekAccessibility.describe(3_720_000L, 7_200_000L),
        )
    }

    @Test
    fun `a position past the end is clamped`() {
        assertEquals("3 minutes 40 seconds of 3 minutes 40 seconds", SeekAccessibility.describe(999_000L, 220_000L))
    }

    @Test
    fun `nothing is read without a length`() {
        assertEquals("", SeekAccessibility.describe(72_000L, 0L))
    }

    @Test
    fun `a zero length still gives a usable step`() {
        assertEquals(0.05f, SeekAccessibility.stepFraction(0L))
    }
}
