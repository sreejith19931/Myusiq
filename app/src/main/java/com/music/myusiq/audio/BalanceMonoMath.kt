package com.music.myusiq.audio

/**
 * Pure math for the balance slider and the mono switch. The processor, the
 * settings screen and the tests share these rules, so the limits are checked
 * without an Android audio track.
 */
object BalanceMonoMath {
    const val MIN_BALANCE = -1.0f
    const val MAX_BALANCE = 1.0f
    const val BALANCE_STEP = 0.1f
    const val BALANCE_STEPS = 20 // -1.0 .. 1.0 in steps of 0.1

    fun sanitizeBalance(balance: Float): Float {
        if (balance.isNaN() || balance.isInfinite()) return 0f
        return balance.coerceIn(MIN_BALANCE, MAX_BALANCE)
    }

    /** Snaps a balance to the nearest slider step, so Slider.value never throws. */
    fun snapBalance(balance: Float): Float {
        val safe = sanitizeBalance(balance)
        val step = kotlin.math.round((safe - MIN_BALANCE) / BALANCE_STEP).toInt().coerceIn(0, BALANCE_STEPS)
        return MIN_BALANCE + step * BALANCE_STEP
    }

    /** Linear gain for the left and right channel. Centre is 1 and 1. */
    fun gains(balance: Float): Pair<Float, Float> {
        val b = sanitizeBalance(balance)
        return when {
            b > 0f -> (1f - b) to 1f
            b < 0f -> 1f to (1f + b)
            else -> 1f to 1f
        }
    }

    /** True when the processor must touch the audio. Defaults pass through. */
    fun isActive(balance: Float, mono: Boolean): Boolean =
        mono || sanitizeBalance(balance) != 0f

    /**
     * One stereo pair in the -1..1 range: mono folds both channels to their
     * average, then the balance shifts the level between them. The result is
     * clipped so a hot master cannot wrap around.
     */
    fun processStereo(left: Float, right: Float, balance: Float, mono: Boolean): Pair<Float, Float> {
        var l = left
        var r = right
        if (mono) {
            val m = (l + r) * 0.5f
            l = m
            r = m
        }
        val (gl, gr) = gains(balance)
        return (l * gl).coerceIn(-1f, 1f) to (r * gr).coerceIn(-1f, 1f)
    }
}

/** Snapshot read by [BalanceMonoProcessor] on every buffer. */
data class BalanceMonoConfig(val balance: Float = 0f, val mono: Boolean = false)
