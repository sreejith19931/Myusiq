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
 */
object PlaybackErrorPolicy {

    /** How many tracks in a row may be skipped. */
    const val MAX_SKIPS = 3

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
