package com.music.myusiq.audio

import androidx.annotation.OptIn
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi

/**
 * The custom DSP chain ExoPlayer runs in DefaultAudioSink for both players.
 * Kept in one place so the service wiring and the runtime tests use the same
 * processor list.
 */
@OptIn(UnstableApi::class)
object PlaybackAudioChain {
    fun createProcessors(): Array<AudioProcessor> = arrayOf(
        ParametricEqProcessor(),
        BalanceMonoProcessor(),
    )
}
