package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFocusPolicyTest {

    @Test
    fun `a duck request only lowers the volume`() {
        val outcome = AudioFocusPolicy.decide(
            FocusChange.LOSS_TRANSIENT_CAN_DUCK, interrupted = false, isPlaying = true,
        )

        assertTrue(outcome.duck)
        assertEquals(false, outcome.pause)
        assertEquals(false, outcome.resume)
        assertEquals(false, outcome.resumeAfterwards)
    }

    @Test
    fun `a duck request while paused does not start the music later`() {
        val outcome = AudioFocusPolicy.decide(
            FocusChange.LOSS_TRANSIENT_CAN_DUCK, interrupted = false, isPlaying = false,
        )

        assertEquals(false, outcome.pause)
        assertEquals(false, outcome.resume)
        assertEquals(false, outcome.resumeAfterwards)
    }

    @Test
    fun `a short loss pauses and is remembered`() {
        val outcome = AudioFocusPolicy.decide(
            FocusChange.LOSS_TRANSIENT, interrupted = false, isPlaying = true,
        )

        assertTrue(outcome.pause)
        assertTrue(outcome.resumeAfterwards)
        assertEquals(false, outcome.resume)
    }

    @Test
    fun `a second short loss keeps the memory of the first`() {
        // The music is already paused by the first navigation prompt.
        val outcome = AudioFocusPolicy.decide(
            FocusChange.LOSS_TRANSIENT, interrupted = true, isPlaying = false,
        )

        assertTrue(outcome.resumeAfterwards)
        assertTrue(outcome.pause)
    }

    @Test
    fun `a gain after a short loss resumes the music`() {
        val outcome = AudioFocusPolicy.decide(
            FocusChange.GAIN, interrupted = true, isPlaying = false,
        )

        assertTrue(outcome.resume)
        assertTrue(outcome.clearDuck)
        assertEquals(false, outcome.resumeAfterwards)
    }

    @Test
    fun `a gain without an interruption never starts the music`() {
        val outcome = AudioFocusPolicy.decide(
            FocusChange.GAIN, interrupted = false, isPlaying = false,
        )

        assertEquals(false, outcome.resume)
        assertEquals(false, outcome.pause)
        assertTrue(outcome.clearDuck)
    }

    @Test
    fun `a permanent loss pauses and is not undone`() {
        val outcome = AudioFocusPolicy.decide(
            FocusChange.LOSS, interrupted = true, isPlaying = true,
        )

        assertTrue(outcome.pause)
        assertEquals(false, outcome.resume)
        assertEquals(false, outcome.resumeAfterwards)
        assertNull(outcome.retryFocusAfterMs)
        assertTrue(outcome.clearDuck)
    }

    @Test
    fun `a permanent loss from the car exit retries focus and resumes after gain`() {
        val loss = AudioFocusPolicy.decide(
            FocusChange.LOSS,
            interrupted = false,
            isPlaying = true,
            lossSource = FocusLossSource.CAR_EXIT,
        )

        assertTrue(loss.pause)
        assertEquals(AudioFocusPolicy.CAR_EXIT_FOCUS_RETRY_MS, loss.retryFocusAfterMs)
        assertTrue(loss.resumeAfterwards)

        val gain = AudioFocusPolicy.decide(
            FocusChange.GAIN,
            interrupted = loss.resumeAfterwards,
            isPlaying = false,
        )

        assertTrue(gain.resume)
        assertEquals(false, gain.resumeAfterwards)
    }

    @Test
    fun `a permanent loss from another app does not retry or resume`() {
        val loss = AudioFocusPolicy.decide(
            FocusChange.LOSS,
            interrupted = false,
            isPlaying = true,
            lossSource = FocusLossSource.OTHER_APP,
        )

        assertTrue(loss.pause)
        assertNull(loss.retryFocusAfterMs)
        assertEquals(false, loss.resumeAfterwards)

        val gain = AudioFocusPolicy.decide(
            FocusChange.GAIN,
            interrupted = loss.resumeAfterwards,
            isPlaying = false,
        )

        assertEquals(false, gain.resume)
    }

    @Test
    fun `a manual pause does not resume when the car exit sends a loss`() {
        val loss = AudioFocusPolicy.decide(
            FocusChange.LOSS,
            interrupted = false,
            isPlaying = false,
            lossSource = FocusLossSource.CAR_EXIT,
        )

        assertTrue(loss.pause)
        assertNull(loss.retryFocusAfterMs)
        assertEquals(false, loss.resumeAfterwards)

        val gain = AudioFocusPolicy.decide(
            FocusChange.GAIN,
            interrupted = loss.resumeAfterwards,
            isPlaying = false,
        )

        assertEquals(false, gain.resume)
    }

    @Test
    fun `the car exit window covers only the time around the disconnect`() {
        val exitAt = 10_000L
        assertTrue(AudioFocusPolicy.isRecentCarExit(exitAt, exitAt))
        assertTrue(AudioFocusPolicy.isRecentCarExit(exitAt + AudioFocusPolicy.CAR_EXIT_WINDOW_MS, exitAt))
        assertFalse(AudioFocusPolicy.isRecentCarExit(exitAt + AudioFocusPolicy.CAR_EXIT_WINDOW_MS + 1, exitAt))
        assertFalse(AudioFocusPolicy.isRecentCarExit(exitAt - 1, exitAt))
        assertFalse(AudioFocusPolicy.isRecentCarExit(exitAt, 0L))
    }

    @Test
    fun `a gain after a duck restores the volume and stays paused`() {
        val outcome = AudioFocusPolicy.decide(
            FocusChange.GAIN, interrupted = false, isPlaying = true,
        )

        assertTrue(outcome.clearDuck)
        assertEquals(false, outcome.duck)
        assertEquals(false, outcome.pause)
    }
}
