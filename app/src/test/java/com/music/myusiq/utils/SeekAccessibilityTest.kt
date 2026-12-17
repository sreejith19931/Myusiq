package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class SeekAccessibilityTest {

    @Test
    fun `one step is five percent of the track`() {
        val duration = 220_000L // 3 minutes 40 seconds
        val step = SeekAccessibility.stepFraction(duration)

        assertEquals(11_000L, (step * duration).toLong())
    }

    @Test
    fun `the step is the same forward and back`() {
        val duration = 300_000L
        val position = 72_000L
        val step = (SeekAccessibility.stepFraction(duration) * duration).toLong()

        val forward = position + step
        val back = forward - step

        assertEquals(87_000L, forward)
        assertEquals(72_000L, back)
    }

    @Test
    fun `a very short clip still moves by a second`() {
        // 5% of a 10 second clip is half a second: the floor takes over.
        assertEquals(1_000L, SeekAccessibility.stepMs(10_000L))
        assertEquals(1_000L, SeekAccessibility.stepMs(1L))
    }

    @Test
    fun `the step never passes the whole track`() {
        assertEquals(1f, SeekAccessibility.stepFraction(1_000L))
    }

    @Test
    fun `a zero length still gives a usable step`() {
        assertEquals(0.05f, SeekAccessibility.stepFraction(0L))
        assertEquals(1_000L, SeekAccessibility.stepMs(0L))
    }

    @Test
    fun `the set progress argument is a percentage`() {
        assertEquals(0.5f, SeekAccessibility.progressFromArgument(50f))
        assertEquals(0f, SeekAccessibility.progressFromArgument(0f))
        assertEquals(1f, SeekAccessibility.progressFromArgument(100f))
    }

    @Test
    fun `a fraction argument is accepted too`() {
        assertEquals(0.25f, SeekAccessibility.progressFromArgument(0.25f))
        assertEquals(1f, SeekAccessibility.progressFromArgument(1f))
    }

    @Test
    fun `an argument past either end is clamped`() {
        assertEquals(1f, SeekAccessibility.progressFromArgument(140f))
        assertEquals(0f, SeekAccessibility.progressFromArgument(-20f))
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
}
