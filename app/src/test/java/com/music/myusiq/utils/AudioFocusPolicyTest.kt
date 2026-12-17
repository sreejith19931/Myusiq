package com.music.myusiq.utils

import org.junit.Assert.assertEquals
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
        assertTrue(outcome.clearDuck)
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
