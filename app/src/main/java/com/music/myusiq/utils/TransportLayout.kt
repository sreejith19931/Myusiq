package com.music.myusiq.utils

/**
 * The sizes of the transport row on the player page.
 *
 * The row holds six icon buttons and the round play button. On a 360 dp wide
 * phone a 48 dp row is wider than the screen, so the last buttons overlapped.
 * The row steps down in two stages: 44 dp/76 dp below 400 dp, and 40 dp/72 dp
 * below 360 dp. The row then fits with room to spare at 360 dp and at 320 dp.
 * No Android types here, so a plain JVM test covers the widths.
 */
object TransportLayout {

    /** Six icon buttons sit beside the play button. */
    const val ICON_BUTTON_COUNT = 6

    /** Smallest width the row must not overlap at. */
    const val NARROW_WIDTH_DP = 360

    /** Width below which the smaller sizes are used. */
    const val SMALL_WIDTH_DP = 400

    const val TIGHT_ICON_DP = 40
    const val TIGHT_PLAY_DP = 72

    const val NARROW_ICON_DP = 44
    const val NARROW_PLAY_DP = 76

    const val WIDE_ICON_DP = 48
    const val WIDE_PLAY_DP = 88

    /** The space the play button adds around itself for the progress ring. */
    const val PLAY_RING_DP = 8

    fun iconSizeDp(screenWidthDp: Int): Int = when {
        screenWidthDp < NARROW_WIDTH_DP -> TIGHT_ICON_DP
        screenWidthDp < SMALL_WIDTH_DP -> NARROW_ICON_DP
        else -> WIDE_ICON_DP
    }

    fun playSizeDp(screenWidthDp: Int): Int = when {
        screenWidthDp < NARROW_WIDTH_DP -> TIGHT_PLAY_DP
        screenWidthDp < SMALL_WIDTH_DP -> NARROW_PLAY_DP
        else -> WIDE_PLAY_DP
    }

    fun playContainerDp(screenWidthDp: Int): Int = playSizeDp(screenWidthDp) + PLAY_RING_DP

    /** The width the whole row needs, with no gap between the buttons. */
    fun rowWidthDp(iconDp: Int, playContainerDp: Int): Int =
        ICON_BUTTON_COUNT * iconDp + playContainerDp

    /** True when the row fits on a screen of this width. */
    fun fits(screenWidthDp: Int): Boolean =
        rowWidthDp(iconSizeDp(screenWidthDp), playContainerDp(screenWidthDp)) <= screenWidthDp

    /** The gap that is left over, which the spread chain turns into margins. */
    fun spareWidthDp(screenWidthDp: Int): Int =
        (screenWidthDp - rowWidthDp(iconSizeDp(screenWidthDp), playContainerDp(screenWidthDp)))
            .coerceAtLeast(0)
}
