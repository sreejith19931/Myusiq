package com.music.myusiq.utils

import kotlin.math.pow

/**
 * Icon colours for the player buttons, taken from the album cover.
 *
 * Each song gives its own icon colour. The button shade stays as it is, so only
 * the icons change. A cover colour that does not read on the surface behind the
 * button keeps the theme tint the player already uses, and a cover with no
 * usable colour keeps it too.
 *
 * No Android types here, so a plain JVM test covers every rule.
 */
object PlayerButtonColors {

    /** Below this saturation a swatch reads as grey, not as a colour. */
    private const val MIN_SATURATION = 0.12f

    /** Below this contrast an icon does not read against its surface. */
    private const val MIN_ICON_CONTRAST = 3.0

    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()

    /**
     * The icon colour for one player button. With the adaptive colours off the
     * theme tint is used for every button, whatever the cover holds.
     */
    fun iconFor(useAdaptive: Boolean, swatch: Int?, background: Int, fallback: Int): Int {
        if (!useAdaptive) return fallback
        return iconOn(swatch, background, fallback)
    }

    /**
     * The icon colour for one cover: the cover's own colour when it reads on
     * [background], else [fallback], which is the theme tint used today.
     */
    fun iconOn(swatch: Int?, background: Int, fallback: Int): Int {
        if (swatch == null) return fallback
        val alpha = (swatch ushr 24) and 0xFF
        if (alpha < 0xFF) return fallback
        if (saturation(swatch) < MIN_SATURATION) return fallback
        if (contrastRatio(swatch, background) < MIN_ICON_CONTRAST) return fallback
        return swatch
    }

    /** Black or white, whichever has the higher contrast on [background]. */
    fun contentOn(background: Int): Int =
        if (contrastRatio(background, BLACK) >= contrastRatio(background, WHITE)) BLACK else WHITE

    fun contrastRatio(a: Int, b: Int): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /** WCAG relative luminance, written by hand so no Android class is needed. */
    fun relativeLuminance(color: Int): Double {
        val r = channel((color shr 16) and 0xFF)
        val g = channel((color shr 8) and 0xFF)
        val b = channel(color and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun channel(value: Int): Double {
        val c = value / 255.0
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun saturation(color: Int): Float {
        val r = ((color shr 16) and 0xFF) / 255f
        val g = ((color shr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        val max = maxOf(r, g, b)
        if (max <= 0f) return 0f
        return (max - minOf(r, g, b)) / max
    }
}
