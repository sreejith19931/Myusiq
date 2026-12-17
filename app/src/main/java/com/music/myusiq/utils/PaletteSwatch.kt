package com.music.myusiq.utils

/**
 * How a palette swatch is drawn in the appearance settings.
 *
 * The swatch shows two colours of the palette, and its name is written on top
 * of the accent colour. A fixed white label disappeared on the Yellow swatch,
 * so the label ink is chosen from the brightness of that colour.
 */
object PaletteSwatch {

    /** Black or white, whichever is easier to read on [swatch]. */
    fun labelInk(swatch: Int): Int = PlayerButtonColors.contentOn(swatch)

    /** The contrast the chosen label ink reaches on [swatch]. */
    fun labelContrast(swatch: Int): Double =
        PlayerButtonColors.contrastRatio(labelInk(swatch), swatch)

    /**
     * True when a label of [ink] would be hard to read on [swatch]. Used by the
     * test to prove that both the Yellow and the Midnight swatches pass 4.5:1.
     */
    fun isReadable(swatch: Int, ink: Int = labelInk(swatch)): Boolean =
        PlayerButtonColors.contrastRatio(ink, swatch) >= PlayerButtonColors.MIN_TEXT_CONTRAST

    /**
     * The accent the phone gives the app, or [fallback] when the phone has no
     * dynamic colour. The System colours swatch must show the real accent, not
     * a fixed purple.
     */
    fun accentOf(resolved: Int?, fallback: Int): Int = resolved ?: fallback
}
