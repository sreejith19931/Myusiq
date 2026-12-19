package com.music.myusiq.service

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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

    @Test
    fun `audio sink errors retry once without effects before skipping`() {
        val sinkErrors = listOf(
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED,
            PlaybackException.ERROR_CODE_UNSPECIFIED,
        )
        for (code in sinkErrors) {
            assertTrue(
                "code $code should retry with effects bypassed",
                PlaybackErrorPolicy.shouldRetryWithoutEffects(code, hasActiveEffects = true, alreadyRetried = false),
            )
        }
        assertTrue(
            !PlaybackErrorPolicy.shouldRetryWithoutEffects(
                PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
                hasActiveEffects = false,
                alreadyRetried = false,
            )
        )
        assertTrue(
            !PlaybackErrorPolicy.shouldRetryWithoutEffects(
                PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
                hasActiveEffects = true,
                alreadyRetried = true,
            )
        )
        assertTrue(
            !PlaybackErrorPolicy.shouldRetryWithoutEffects(
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                hasActiveEffects = true,
                alreadyRetried = false,
            )
        )
    }

    @Test
    fun `5002 after a focus change retries the saved position twice then skips`() {
        val code = PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED

        assertTrue(
            PlaybackErrorPolicy.shouldRetryAtSavedPosition(
                code, afterRouteOrFocusChange = true, retriesUsed = 0,
            )
        )
        assertTrue(
            PlaybackErrorPolicy.shouldRetryAtSavedPosition(
                code, afterRouteOrFocusChange = true, retriesUsed = 1,
            )
        )
        // After two retries the same failure takes the normal skip rule.
        assertTrue(
            !PlaybackErrorPolicy.shouldRetryAtSavedPosition(
                code, afterRouteOrFocusChange = true, retriesUsed = PlaybackErrorPolicy.MAX_AUDIO_SINK_RETRIES,
            )
        )
        assertEquals(
            PlaybackErrorPolicy.Action.SKIP,
            PlaybackErrorPolicy.actionFor(
                code,
                consecutiveFailures = 1,
                hasNext = true,
            ),
        )
        assertTrue(
            !PlaybackErrorPolicy.shouldRetryAtSavedPosition(
                code, afterRouteOrFocusChange = false, retriesUsed = 0,
            )
        )
    }

    @Test
    fun `decode errors keep the skip path and never retry the saved position`() {
        assertTrue(
            !PlaybackErrorPolicy.shouldRetryAtSavedPosition(
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                afterRouteOrFocusChange = true,
                retriesUsed = 0,
            )
        )
        assertTrue(
            !PlaybackErrorPolicy.shouldRetryAtSavedPosition(
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                afterRouteOrFocusChange = true,
                retriesUsed = 0,
            )
        )
    }

    @Test
    fun `a route or focus change is recent only inside the window`() {
        val changedAt = 10_000L
        assertTrue(PlaybackErrorPolicy.isRecentRouteOrFocusChange(changedAt, changedAt))
        assertTrue(
            PlaybackErrorPolicy.isRecentRouteOrFocusChange(
                changedAt,
                changedAt + PlaybackErrorPolicy.ROUTE_OR_FOCUS_CHANGE_WINDOW_MS,
            )
        )
        assertTrue(
            !PlaybackErrorPolicy.isRecentRouteOrFocusChange(
                changedAt,
                changedAt + PlaybackErrorPolicy.ROUTE_OR_FOCUS_CHANGE_WINDOW_MS + 1,
            )
        )
        assertTrue(!PlaybackErrorPolicy.isRecentRouteOrFocusChange(0L, changedAt))
        assertTrue(!PlaybackErrorPolicy.isRecentRouteOrFocusChange(changedAt + 1, changedAt))
    }

    @Test
    fun `a track must play steadily before the failure run resets`() {
        assertTrue(!PlaybackErrorPolicy.shouldResetFailureCount(0L))
        assertTrue(!PlaybackErrorPolicy.shouldResetFailureCount(PlaybackErrorPolicy.STABLE_PLAYBACK_MS - 1))
        assertTrue(PlaybackErrorPolicy.shouldResetFailureCount(PlaybackErrorPolicy.STABLE_PLAYBACK_MS))
        assertTrue(PlaybackErrorPolicy.shouldResetFailureCount(PlaybackErrorPolicy.STABLE_PLAYBACK_MS + 1))
    }

    @Test
    fun `the service never resets the failure run on READY or play start`() {
        val service = source("app/src/main/java/com/music/myusiq/service/PlaybackService.kt")
        assertTrue(service.contains("PlaybackErrorPolicy.shouldRetryWithoutEffects("))
        assertTrue(service.contains("PlaybackErrorPolicy.shouldRetryAtSavedPosition("))
        assertTrue(service.contains("retryCurrentTrackAt(player, savedPositionMs)"))
        assertTrue(service.contains("PlaybackAudioChain.bypass()"))
        assertTrue(service.contains("PlaybackAudioChain.restore()"))
        assertTrue(service.contains("PlaybackErrorPolicy.STABLE_PLAYBACK_MS.milliseconds"))
        assertTrue(
            !service.contains("if (playbackState == Player.STATE_READY) {\n                    consecutiveErrorCount = 0")
        )
        assertTrue(
            !service.contains("if (isPlaying) {\n                    consecutiveErrorCount = 0")
        )
    }

    private fun source(path: String): String {
        val f = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
        return f.readText().replace("\r\n", "\n")
    }
}
