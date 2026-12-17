package com.music.myusiq.utils

/**
 * The geometry of the collapsed mini player bar.
 *
 * The title and the artist sit at fixed offsets from the bar top, while the
 * album art and the play button stay centred vertically. The two text lines
 * take the middle of the slot between the art and the play button and are
 * clipped to that slot, so long names end with an ellipsis inside it on every
 * phone width.
 */
object MiniBarGeometry {

    const val TITLE_TOP_DP = 6f
    const val ARTIST_TOP_DP = 30f
    const val TEXT_GAP_DP = 8f
    const val ART_EDGE_DP = 16f
    const val PORTRAIT_PLAY_EDGE_DP = 16f
    const val LANDSCAPE_PLAY_EDGE_DP = 12f

    fun titleTop(barTop: Float, density: Float): Float = barTop + TITLE_TOP_DP * density

    fun artistTop(barTop: Float, density: Float): Float = barTop + ARTIST_TOP_DP * density

    /** Top of an art or play box of [size] centred vertically in the bar. */
    fun centeredTop(barTop: Float, barHeight: Float, size: Float): Float =
        barTop + (barHeight - size) / 2f

    fun artLeft(barLeft: Float, edgeDp: Float, density: Float): Float =
        barLeft + edgeDp * density

    fun playLeft(
        barLeft: Float,
        barWidth: Float,
        playSize: Float,
        edgeDp: Float,
        density: Float,
    ): Float = barLeft + barWidth - edgeDp * density - playSize

    fun textStartX(artRight: Float, density: Float): Float =
        artRight + TEXT_GAP_DP * density

    fun textEndX(playLeft: Float, density: Float): Float =
        playLeft - TEXT_GAP_DP * density

    /** The centre of the slot between the album art and the play button. */
    fun textCenterX(artRight: Float, playLeft: Float): Float =
        (artRight + playLeft) / 2f

    /** Width left for the text between the art and the play button. */
    fun textWidth(artRight: Float, playLeft: Float, density: Float): Float =
        (textEndX(playLeft, density) - textStartX(artRight, density)).coerceAtLeast(0f)

    /**
     * Symmetric horizontal padding for a text view of [viewWidth] that keeps
     * its single line inside the slot between the art and the play button.
     */
    fun textHorizontalPadding(
        viewWidth: Float,
        artRight: Float,
        playLeft: Float,
        density: Float,
    ): Float {
        val available = textWidth(artRight, playLeft, density)
        return ((viewWidth - available) / 2f).coerceAtLeast(0f)
    }
}
