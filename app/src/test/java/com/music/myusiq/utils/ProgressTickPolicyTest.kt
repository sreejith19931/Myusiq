package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** I6: the player tick is throttled and idle/background loops slow down. */
class ProgressTickPolicyTest {

    @Test
    fun `visible playback ticks at 250 ms instead of 32 ms`() {
        assertEquals(250L, ProgressTickPolicy.tickIntervalMs(isPlaying = true, uiVisible = true))
        assertTrue(ProgressTickPolicy.ACTIVE_INTERVAL_MS > 32L)
    }

    @Test
    fun `paused and background loops slow down`() {
        assertEquals(ProgressTickPolicy.IDLE_INTERVAL_MS, ProgressTickPolicy.tickIntervalMs(false, true))
        assertEquals(ProgressTickPolicy.BACKGROUND_INTERVAL_MS, ProgressTickPolicy.tickIntervalMs(true, false))
        assertEquals(ProgressTickPolicy.BACKGROUND_INTERVAL_MS, ProgressTickPolicy.tickIntervalMs(false, false))
        assertTrue(ProgressTickPolicy.IDLE_INTERVAL_MS >= ProgressTickPolicy.ACTIVE_INTERVAL_MS)
        assertTrue(ProgressTickPolicy.BACKGROUND_INTERVAL_MS >= ProgressTickPolicy.IDLE_INTERVAL_MS)
    }

    @Test
    fun `ui state is not published while paused or in the background`() {
        assertTrue(ProgressTickPolicy.shouldPublishUi(true, true))
        assertFalse(ProgressTickPolicy.shouldPublishUi(false, true))
        assertFalse(ProgressTickPolicy.shouldPublishUi(true, false))
        assertFalse(ProgressTickPolicy.shouldPublishUi(false, false))
    }

    @Test
    fun `position is saved only when it moved enough`() {
        assertTrue(ProgressTickPolicy.shouldPersistPosition(-1, 0))
        assertFalse(ProgressTickPolicy.shouldPersistPosition(1000, 6000))
        assertTrue(ProgressTickPolicy.shouldPersistPosition(1000, 6001))
        assertTrue(ProgressTickPolicy.shouldPersistPosition(6000, 500))
    }

    @Test
    fun `source keeps a single throttled tick loop and no 32 ms delay`() {
        val source = sourceFile("app/src/main/java/com/music/myusiq/ui/viewmodels/PlaybackViewModel.kt").readText()
        assertFalse("32 ms polling must be gone", source.contains("delay(32.milliseconds)"))
        assertTrue(source.contains("ProgressTickPolicy.tickIntervalMs"))
        assertTrue(source.contains("ProgressTickPolicy.shouldPublishUi"))
        assertTrue(source.contains("fun setUiVisible("))
    }

    private fun sourceFile(path: String): java.io.File {
        val candidates = listOf(java.io.File(path), java.io.File("../$path"))
        return candidates.firstOrNull { it.exists() }
            ?: error("Missing file: $path (checked ${candidates.map { it.absolutePath }})")
    }
}
