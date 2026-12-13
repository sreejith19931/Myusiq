package com.music.myusiq.utils

/**
 * The position bar on the driving screen, in thousandths.
 *
 * The old maths was `pos * 1000 / dur` in Int, which overflows after about
 * 35 minutes, so a long track showed a bar past its end.
 */
object DrivingProgress {

    const val MAX = 1000

    fun fractionOf(positionMs: Int, durationMs: Int): Int {
        if (durationMs <= 0 || positionMs <= 0) return 0
        val value = positionMs.toLong() * MAX / durationMs.toLong()
        return value.coerceIn(0L, MAX.toLong()).toInt()
    }
}
