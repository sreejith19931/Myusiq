package com.music.myusiq.service

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The skip-three-then-stop rule. */
class PlaybackErrorPolicyTest {

    @Test
    fun `the first three failures skip when a track follows`() {
        for (failures in 1..PlaybackErrorPolicy.MAX_SKIPS) {
            assertEquals(
                "failure $failures should skip",
                PlaybackErrorPolicy.Action.SKIP,
                PlaybackErrorPolicy.action(failures, hasNext = true),
            )
        }
    }

    @Test
    fun `the fourth failure in a row stops`() {
        assertEquals(
            PlaybackErrorPolicy.Action.STOP,
            PlaybackErrorPolicy.action(PlaybackErrorPolicy.MAX_SKIPS + 1, hasNext = true),
        )
    }

    @Test
    fun `a failure with no next track stops at once`() {
        assertEquals(
            PlaybackErrorPolicy.Action.STOP,
            PlaybackErrorPolicy.action(1, hasNext = false),
        )
    }

    @Test
    fun `a corrupt file is skipped like any other error`() {
        // A broken container or a broken decoder must not stop the queue on
        // the first bad file.
        assertEquals(
            PlaybackErrorPolicy.Action.SKIP,
            PlaybackErrorPolicy.actionFor(
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                consecutiveFailures = 1,
                hasNext = true,
            ),
        )
        assertEquals(
            PlaybackErrorPolicy.Action.SKIP,
            PlaybackErrorPolicy.actionFor(
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                consecutiveFailures = 3,
                hasNext = true,
            ),
        )
        assertEquals(
            PlaybackErrorPolicy.Action.STOP,
            PlaybackErrorPolicy.actionFor(
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                consecutiveFailures = 4,
                hasNext = true,
            ),
        )
    }

    @Test
    fun `the corrupt-file error codes are known`() {
        assertTrue(PlaybackErrorPolicy.isCorruptFile(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED))
        assertTrue(PlaybackErrorPolicy.isCorruptFile(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertTrue(!PlaybackErrorPolicy.isCorruptFile(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
    }
}
