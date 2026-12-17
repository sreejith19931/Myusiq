package com.music.myusiq.utils

/**
 * The size of the group chips on the tracks list.
 *
 * The chips were 30 dp tall with a 12 sp label, so they were hard to hit. They
 * are now a real touch target (48 dp) with a label of at least 12 sp.
 */
object GroupChip {

    const val MIN_HEIGHT_DP = 48

    const val TEXT_SP = 12f

    /** True when a chip of this height and text size is usable. */
    fun isAccessible(heightDp: Int, textSp: Float): Boolean =
        heightDp >= MIN_HEIGHT_DP && textSp >= TEXT_SP
}
