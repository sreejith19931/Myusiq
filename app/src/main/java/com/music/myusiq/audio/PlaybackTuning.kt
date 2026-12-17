package com.music.myusiq.audio

/**
 * Pure limits for playback speed and pitch, so the rules are unit tested
 * without an Android player. The settings screen, the view model and the
 * playback service all pass values through these functions.
 */
object PlaybackTuning {
    const val MIN_SPEED = 0.5f
    const val MAX_SPEED = 2.0f
    const val MIN_PITCH = 0.5f
    const val MAX_PITCH = 2.0f
    const val PITCH_STEP = 0.05f
    const val DEFAULT_SPEED = 1.0f
    const val DEFAULT_PITCH = 1.0f
    const val PITCH_STEPS = 30 // 0.5 .. 2.0 in steps of 0.05

    fun sanitizeSpeed(speed: Float): Float {
        if (speed.isNaN() || speed.isInfinite()) return DEFAULT_SPEED
        return speed.coerceIn(MIN_SPEED, MAX_SPEED)
    }

    fun sanitizePitch(pitch: Float): Float {
        if (pitch.isNaN() || pitch.isInfinite()) return DEFAULT_PITCH
        return pitch.coerceIn(MIN_PITCH, MAX_PITCH)
    }

    /** Snaps a pitch to the nearest slider step, so Slider.value never throws. */
    fun snapPitch(pitch: Float): Float {
        val safe = sanitizePitch(pitch)
        val step = kotlin.math.round((safe - MIN_PITCH) / PITCH_STEP).toInt().coerceIn(0, PITCH_STEPS)
        return MIN_PITCH + step * PITCH_STEP
    }

    /** Values pushed to every engine, after clamping speed and pitch. */
    data class EngineTuning(val speed: Float, val pitch: Float, val skipSilence: Boolean)

    fun resolve(speed: Float, pitch: Float, skipSilence: Boolean): EngineTuning =
        EngineTuning(sanitizeSpeed(speed), sanitizePitch(pitch), skipSilence)
}
