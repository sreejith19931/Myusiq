package com.music.myusiq.audio

import androidx.annotation.OptIn
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi

/**
 * The custom DSP chain ExoPlayer runs in DefaultAudioSink for both players.
 * Kept in one place so the service wiring and the runtime tests use the same
 * processor list.
 *
 * [bypass] is the emergency switch used by the playback service: if the audio
 * sink reports an error while effects are active, the current track is retried
 * once with the whole chain passing audio through untouched. A bad effect can
 * then never make a track fail or skip.
 */
@OptIn(UnstableApi::class)
object PlaybackAudioChain {
    @Volatile
    private var bypassed = false

    fun isBypassed(): Boolean = bypassed

    fun bypass() {
        bypassed = true
    }

    fun restore() {
        bypassed = false
    }

    /** True when at least one custom effect would change the audio right now. */
    fun hasActiveEffects(): Boolean {
        if (bypassed) return false
        val eq = ParametricEqStore.snapshot()
        val balanceMono = BalanceMonoStore.config
        return (eq.enabled && eq.bands.isNotEmpty()) ||
            BalanceMonoMath.isActive(balanceMono.balance, balanceMono.mono)
    }

    fun createProcessors(): Array<AudioProcessor> = arrayOf(
        ParametricEqProcessor(),
        BalanceMonoProcessor(),
    )
}
