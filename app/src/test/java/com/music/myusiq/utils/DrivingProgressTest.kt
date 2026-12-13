package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class DrivingProgressTest {

    @Test
    fun `half a track is half the bar`() {
        assertEquals(500, DrivingProgress.fractionOf(90_000, 180_000))
    }

    @Test
    fun `a two hour track does not overflow`() {
        val twoHours = 2 * 60 * 60 * 1000
        assertEquals(500, DrivingProgress.fractionOf(twoHours / 2, twoHours))
        assertEquals(1000, DrivingProgress.fractionOf(twoHours, twoHours))
    }

    @Test
    fun `a position past the end stays at full`() {
        assertEquals(1000, DrivingProgress.fractionOf(200_000, 180_000))
    }

    @Test
    fun `a missing duration gives an empty bar`() {
        assertEquals(0, DrivingProgress.fractionOf(5_000, 0))
        assertEquals(0, DrivingProgress.fractionOf(0, 180_000))
    }
}
