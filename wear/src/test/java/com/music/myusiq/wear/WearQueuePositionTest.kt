package com.music.myusiq.wear

import com.music.myusiq.wear.controller.WearQueuePosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The watch gets a short window of the queue, so a row must be mapped back to
 * the real queue position before it is sent to the phone.
 */
class WearQueuePositionTest {

    @Test
    fun `row 0 of a window that starts at 75 is track 75`() {
        assertEquals(75, WearQueuePosition.absoluteIndex(windowStart = 75, rowIndex = 0))
    }

    @Test
    fun `a row in the middle keeps its offset`() {
        assertEquals(100, WearQueuePosition.absoluteIndex(windowStart = 75, rowIndex = 25))
    }

    @Test
    fun `the active row is the current track`() {
        assertTrue(WearQueuePosition.isActive(windowStart = 75, rowIndex = 25, currentIndex = 100))
        assertFalse(WearQueuePosition.isActive(windowStart = 75, rowIndex = 24, currentIndex = 100))
    }

    @Test
    fun `a window that starts at the first track behaves as before`() {
        assertTrue(WearQueuePosition.isActive(windowStart = 0, rowIndex = 3, currentIndex = 3))
    }
}
