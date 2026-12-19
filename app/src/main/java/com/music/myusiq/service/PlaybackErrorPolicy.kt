package com.music.myusiq.service

import androidx.media3.common.PlaybackException

/**
 * What to do when a track cannot play.
 *
 * A single bad file must not stop the queue: the player skips it and shows why.
 * Three failed tracks in a row are a real problem, so playback stops and the
 * user is told.
 *
 * A corrupt file is not a special case: a broken container, a broken decoder or
 * a file the phone cannot parse all take the same rule, so one bad download
 * cannot stop the music. No Android types are needed by the test, because the
 * media error codes are plain numbers.
 *
 * An audio sink error after a route or focus change is different: the track is
 * usually fine and only the audio output failed. It retries the same track at
 * its saved position a small number of times before the normal skip rule runs.
 */
object PlaybackErrorPolicy {

    /** How many tracks in a row may be skipped. */
    const val MAX_SKIPS = 3

    /**
     * How long a track must play before the run of failures is cleared. A
     * track that reaches READY and then fails in the audio sink must not reset
     * the counter, or a broken effect would skip through the whole queue.
     */
    const val STABLE_PLAYBACK_MS = 5_000L

    /** How many times a route or focus change may retry the same track. */
    const val MAX_AUDIO_SINK_RETRIES = 2

    /** How soon after a route or focus change an audio sink error counts as part of it. */
    const val ROUTE_OR_FOCUS_CHANGE_WINDOW_MS = 20_000L

    enum class Action { SKIP, STOP }

    /**
     * [SKIP] to the next track while there is one and the run of failures is
     * still inside the limit. [STOP] when there is nothing left to play, or
     * when the limit is passed.
     */
    fun action(consecutiveFailures: Int, hasNext: Boolean): Action =
        if (hasNext && consecutiveFailures <= MAX_SKIPS) Action.SKIP else Action.STOP

    /**
     * The same rule for one player error. A corrupt or unreadable file takes
     * the skip path, so it is skipped like any other error.
     */
    fun actionFor(
        @Suppress("UNUSED_PARAMETER") errorCode: Int,
        consecutiveFailures: Int,
        hasNext: Boolean,
    ): Action = action(consecutiveFailures, hasNext)

    /** True for errors raised by the audio sink (AudioTrack or its processors). */
    fun isAudioSinkError(errorCode: Int): Boolean = when (errorCode) {
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED,
        -> true
        else -> false
    }

    /**
     * True when the current track should be retried once with the custom
     * effects bypassed before it is skipped. Only audio sink errors (and an
     * unspecified renderer error, which is how a processor exception can
     * surface) qualify; a corrupt file is skipped normally.
     */
    fun shouldRetryWithoutEffects(
        errorCode: Int,
        hasActiveEffects: Boolean,
        alreadyRetried: Boolean,
    ): Boolean = hasActiveEffects && !alreadyRetried &&
        (isAudioSinkError(errorCode) || errorCode == PlaybackException.ERROR_CODE_UNSPECIFIED)

    /** True when the route or focus change happened inside the retry window. */
    fun isRecentRouteOrFocusChange(changeAtMs: Long, nowMs: Long): Boolean =
        changeAtMs > 0L && nowMs >= changeAtMs &&
            nowMs - changeAtMs <= ROUTE_OR_FOCUS_CHANGE_WINDOW_MS

    /**
     * True when an audio sink error that follows a route or focus change should
     * rebuild and retry the same track at its saved position. File and decoder
     * errors never qualify, so a bad file keeps the normal skip path.
     */
    fun shouldRetryAtSavedPosition(
        errorCode: Int,
        afterRouteOrFocusChange: Boolean,
        retriesUsed: Int,
    ): Boolean = afterRouteOrFocusChange &&
        retriesUsed < MAX_AUDIO_SINK_RETRIES &&
        isAudioSinkError(errorCode)

    /** True once a track has played long enough to count as a fresh start. */
    fun shouldResetFailureCount(playedMs: Long): Boolean = playedMs >= STABLE_PLAYBACK_MS

    /** True for the error codes that mean the file itself is corrupt. */
    fun isCorruptFile(errorCode: Int): Boolean = when (errorCode) {
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
        -> true
        else -> false
    }
}
