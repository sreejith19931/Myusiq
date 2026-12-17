package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure logic tests for F5 (line editing), F7 (sleep timer v2) and F10 (focus sessions). */
class FeatureTimerLyricsTest {

    // ------------------------------------------------------------- F5

    @Test
    fun `a timestamp does not depend on the phone locale`() {
        assertEquals("[00:00.00]", LyricEditorOps.formatTimestamp(0))
        assertEquals("[01:02.34]", LyricEditorOps.formatTimestamp(62_340))
        assertEquals("[00:00.00]", LyricEditorOps.formatTimestamp(-100))
    }

    @Test
    fun `stamping a line at the cursor replaces any old timestamp`() {
        val text = "first line\nsecond line\nthird line"
        val idx = LyricEditorOps.lineIndexAt(text, 3)
        assertEquals(0, idx)
        val stamped = LyricEditorOps.stampLine(text, 1, 12_500)
        assertEquals("first line\n[00:12.50] second line\nthird line", stamped)
        val restamped = LyricEditorOps.stampLine(stamped, 1, 15_000)
        assertEquals("first line\n[00:15.00] second line\nthird line", restamped)
        assertTrue(LyricEditorOps.hasTimestamp(restamped.split("\n")[1]))
        assertEquals("second line", LyricEditorOps.stripTimestamp(restamped.split("\n")[1]))
    }

    @Test
    fun `clearing a line timestamp keeps its words`() {
        val text = "[00:01.00] hello\n[00:02.00] world"
        assertEquals("[00:01.00] hello\nworld", LyricEditorOps.clearLineTimestamp(text, 1))
    }

    @Test
    fun `line index and caret offset follow selection`() {
        val text = "one\ntwo\nthree"
        assertEquals(1, LyricEditorOps.lineIndexAt(text, 4))
        assertEquals(2, LyricEditorOps.lineIndexAt(text, text.length))
        assertEquals(4, LyricEditorOps.lineStartOffset(text, 1))
        assertEquals(8, LyricEditorOps.lineStartOffset(text, 2))
        assertEquals(0, LyricEditorOps.lineStartOffset(text, 0))
    }

    // ------------------------------------------------------------- F7

    @Test
    fun `sleep end mode parses the names the UI and watch send`() {
        assertEquals(SleepEndMode.TRACK, SleepTimerPolicy.parseEndMode("track"))
        assertEquals(SleepEndMode.TRACK, SleepTimerPolicy.parseEndMode("current"))
        assertEquals(SleepEndMode.QUEUE, SleepTimerPolicy.parseEndMode("queue"))
        assertEquals(SleepEndMode.QUEUE, SleepTimerPolicy.parseEndMode("album"))
        assertEquals(SleepEndMode.OFF, SleepTimerPolicy.parseEndMode("off"))
        assertEquals(SleepEndMode.OFF, SleepTimerPolicy.parseEndMode("bogus"))
        assertEquals(SleepEndMode.QUEUE, SleepTimerPolicy.parseEndMode(SleepTimerPolicy.modeName(SleepEndMode.QUEUE)))
    }

    @Test
    fun `track mode fades and stops at the end of the current item`() {
        assertTrue(SleepTimerPolicy.shouldStartFade(SleepEndMode.TRACK, 4_000, hasNextMediaItem = true))
        assertFalse(SleepTimerPolicy.shouldStartFade(SleepEndMode.TRACK, 20_000, hasNextMediaItem = true))
        assertFalse(SleepTimerPolicy.shouldStartFade(SleepEndMode.TRACK, 4_000, hasNextMediaItem = true, crossfadeRunning = true))
        assertTrue(SleepTimerPolicy.stopsAfterCurrentItem(SleepEndMode.TRACK))
    }

    @Test
    fun `queue mode only fades on the last item`() {
        assertTrue(SleepTimerPolicy.stopsAtEndOfQueue(SleepEndMode.QUEUE, hasNextMediaItem = false))
        assertFalse(SleepTimerPolicy.stopsAtEndOfQueue(SleepEndMode.QUEUE, hasNextMediaItem = true))
        assertFalse(SleepTimerPolicy.shouldStartFade(SleepEndMode.QUEUE, 4_000, hasNextMediaItem = true))
        assertTrue(SleepTimerPolicy.shouldStartFade(SleepEndMode.QUEUE, 4_000, hasNextMediaItem = false))
        assertFalse(SleepTimerPolicy.stopsAtEndOfQueue(SleepEndMode.OFF, hasNextMediaItem = false))
    }

    @Test
    fun `fade duration is clamped to the window and never negative`() {
        assertEquals(500L, SleepTimerPolicy.fadeDurationMs(0))
        assertEquals(500L, SleepTimerPolicy.fadeDurationMs(100))
        assertEquals(4_000L, SleepTimerPolicy.fadeDurationMs(4_000))
        assertEquals(SleepTimerPolicy.FADE_WINDOW_MS, SleepTimerPolicy.fadeDurationMs(60_000))
    }

    // ------------------------------------------------------------ F10

    @Test
    fun `focus schedule alternates work and breaks and ends after the last work block`() {
        // 25/5 x 2 = 25 work + 5 break + 25 work = 55 minutes.
        val total = FocusSessionSchedule.totalDurationMs(25, 5, 2)
        assertEquals(55 * 60_000L, total)

        val start = FocusSessionSchedule.phaseAt(0, 25, 5, 2)
        assertNotNull(start)
        assertEquals(FocusPhase.WORK, start!!.phase)
        assertEquals(1, start.round)
        assertEquals(25 * 60_000L, start.remainingMs)

        val breakState = FocusSessionSchedule.phaseAt(26 * 60_000L, 25, 5, 2)!!
        assertEquals(FocusPhase.BREAK, breakState.phase)
        assertEquals(1, breakState.round)
        assertEquals(4 * 60_000L, breakState.remainingMs)

        val second = FocusSessionSchedule.phaseAt(31 * 60_000L, 25, 5, 2)!!
        assertEquals(FocusPhase.WORK, second.phase)
        assertEquals(2, second.round)
        assertEquals(24 * 60_000L, second.remainingMs)

        assertNull(FocusSessionSchedule.phaseAt(total, 25, 5, 2))
    }

    @Test
    fun `a single round has no break and bad inputs are clamped`() {
        assertEquals(25 * 60_000L, FocusSessionSchedule.totalDurationMs(25, 5, 1))
        assertNull(FocusSessionSchedule.phaseAt(25 * 60_000L, 25, 5, 1))
        assertEquals(1, FocusSessionSchedule.safeRounds(0))
        assertEquals(20, FocusSessionSchedule.safeRounds(999))
        assertEquals(25, FocusSessionSchedule.safeMinutes(0, 25))
        assertEquals(5 * 60_000L, FocusSessionSchedule.breakMs(-3))
    }
}
