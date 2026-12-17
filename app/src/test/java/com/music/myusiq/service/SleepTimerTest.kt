package com.music.myusiq.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The sleep timer counts down, fades once, finishes once and cancels.
 *
 * The countdown is driven by a test scheduler, so the test does not wait and
 * does not need the Android main thread.
 */
class SleepTimerTest {

    // The countdown state is process-wide. A view-model test that left a
    // collector behind would resume it on a missing main thread, so these
    // tests install a test main dispatcher for their lifetime.
    @Before
    fun installMain() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun resetMain() {
        Dispatchers.resetMain()
    }

    private fun timer(
        scheduler: TestCoroutineScheduler,
        fadeAtSeconds: Int = 60,
        onFade: () -> Unit = {},
        onFinish: () -> Unit = {},
    ) = SleepTimer(
        scope = CoroutineScope(StandardTestDispatcher(scheduler)),
        fadeAtSeconds = fadeAtSeconds,
        onFade = onFade,
        onFinish = onFinish,
    )

    @Test
    fun `the countdown shows the minutes and seconds left`() {
        val scheduler = TestCoroutineScheduler()
        val timer = timer(scheduler)
        timer.start(1)
        scheduler.runCurrent()
        assertEquals(60, SleepTimerState.secondsLeft.value)
        scheduler.advanceTimeBy(1_001)
        assertEquals(59, SleepTimerState.secondsLeft.value)
        timer.cancel()
    }

    @Test
    fun `display formats mm ss`() {
        assertEquals("15:00", SleepTimerState.display(900))
        assertEquals("00:05", SleepTimerState.display(5))
        assertEquals("00:00", SleepTimerState.display(0))
        assertEquals("", SleepTimerState.display(null))
    }

    @Test
    fun `the fade fires once and then playback finishes`() {
        val scheduler = TestCoroutineScheduler()
        var fades = 0
        var finishes = 0
        val timer = timer(
            scheduler,
            fadeAtSeconds = 2,
            onFade = { fades++ },
            onFinish = { finishes++ },
        )
        timer.start(1)
        scheduler.runCurrent()
        scheduler.advanceTimeBy(57_000)
        assertEquals(0, fades)
        scheduler.advanceTimeBy(2_000)
        assertEquals(1, fades)
        scheduler.advanceTimeBy(2_000)
        assertEquals(1, fades)
        assertEquals(1, finishes)
        assertNull(SleepTimerState.secondsLeft.value)
        assertFalse(timer.isActive)
    }

    @Test
    fun `cancel clears the state and does not finish`() {
        val scheduler = TestCoroutineScheduler()
        var finishes = 0
        val timer = timer(scheduler, onFinish = { finishes++ })
        timer.start(5)
        scheduler.runCurrent()
        assertTrue(timer.isActive)
        timer.cancel()
        assertNull(SleepTimerState.secondsLeft.value)
        assertFalse(timer.isActive)
        scheduler.advanceUntilIdle()
        assertEquals(0, finishes)
    }

    @Test
    fun `starting again replaces the old countdown`() {
        val scheduler = TestCoroutineScheduler()
        val timer = timer(scheduler)
        timer.start(5)
        scheduler.runCurrent()
        timer.start(10)
        scheduler.runCurrent()
        assertEquals(600, SleepTimerState.secondsLeft.value)
        timer.cancel()
    }
}
