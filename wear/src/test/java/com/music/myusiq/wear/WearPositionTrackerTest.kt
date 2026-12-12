package com.music.myusiq.wear

import com.music.myusiq.wear.controller.WearPositionTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The watch bar must move on its own between the phone's state pushes. */
class WearPositionTrackerTest {

    @Test
    fun `playing advances the position with the clock`() {
        val tracker = WearPositionTracker()
        tracker.update(positionMs = 10_000, durationMs = 100_000, playing = true, nowMs = 5_000)
        assertEquals(10_000, tracker.positionAt(5_000))
        assertEquals(15_000, tracker.positionAt(10_000))
        assertEquals(20_500, tracker.positionAt(15_500))
        assertFalse(tracker.atEnd(15_500))
    }

    @Test
    fun `paused keeps the position still`() {
        val tracker = WearPositionTracker()
        tracker.update(positionMs = 42_000, durationMs = 100_000, playing = false, nowMs = 1_000)
        assertEquals(42_000, tracker.positionAt(1_000))
        assertEquals(42_000, tracker.positionAt(60_000))
    }

    @Test
    fun `a smaller position from the phone moves the bar back`() {
        val tracker = WearPositionTracker()
        tracker.update(positionMs = 50_000, durationMs = 100_000, playing = true, nowMs = 0)
        assertEquals(60_000, tracker.positionAt(10_000))
        // The user rewound on the phone: a new state with the old anchor gone.
        tracker.update(positionMs = 8_000, durationMs = 100_000, playing = true, nowMs = 10_000)
        assertEquals(8_000, tracker.positionAt(10_000))
        assertEquals(11_000, tracker.positionAt(13_000))
    }

    @Test
    fun `a track change starts from the new position`() {
        val tracker = WearPositionTracker()
        tracker.update(positionMs = 90_000, durationMs = 90_000, playing = true, nowMs = 0)
        assertTrue(tracker.atEnd(30_000))
        tracker.update(positionMs = 0, durationMs = 30_000, playing = true, nowMs = 30_000)
        assertEquals(0, tracker.positionAt(30_000))
        assertEquals(5_000, tracker.positionAt(35_000))
        assertFalse(tracker.atEnd(35_000))
    }

    @Test
    fun `the position stops at the end of the track`() {
        val tracker = WearPositionTracker()
        tracker.update(positionMs = 9_000, durationMs = 10_000, playing = true, nowMs = 0)
        assertEquals(9_500, tracker.positionAt(500))
        assertEquals(10_000, tracker.positionAt(2_000))
        assertTrue(tracker.atEnd(2_000))
        assertTrue(tracker.atEnd(9_000))
    }
}
