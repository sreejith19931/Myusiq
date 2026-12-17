package com.music.myusiq.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A lost audio output pauses the music; it never starts it. */
class AudioOutputPolicyTest {

    @Test
    fun `a playing queue pauses when the output goes`() {
        assertEquals(
            AudioOutputPolicy.Action.PAUSE,
            AudioOutputPolicy.onOutputLost(stopOnUnplug = false, isPlaying = true),
        )
    }

    @Test
    fun `stop on unplug also gives the sound focus back`() {
        assertEquals(
            AudioOutputPolicy.Action.PAUSE_AND_RELEASE_FOCUS,
            AudioOutputPolicy.onOutputLost(stopOnUnplug = true, isPlaying = true),
        )
    }

    @Test
    fun `a paused queue stays paused`() {
        assertEquals(
            AudioOutputPolicy.Action.NONE,
            AudioOutputPolicy.onOutputLost(stopOnUnplug = false, isPlaying = false),
        )
        assertEquals(
            AudioOutputPolicy.Action.NONE,
            AudioOutputPolicy.onOutputLost(stopOnUnplug = true, isPlaying = false),
        )
    }

    @Test
    fun `a lost output never starts playback`() {
        assertFalse(AudioOutputPolicy.mayStartPlayback())
        listOf(true, false).forEach { stopOnUnplug ->
            listOf(true, false).forEach { isPlaying ->
                val action = AudioOutputPolicy.onOutputLost(stopOnUnplug, isPlaying)
                assertTrue(action != AudioOutputPolicy.Action.PAUSE_AND_RELEASE_FOCUS || stopOnUnplug)
            }
        }
    }
}
