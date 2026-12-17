package com.music.myusiq.utils

/**
 * Chooses the status and navigation bar icon colour from the surface that is
 * actually painted.
 *
 * `enableEdgeToEdge()` with no style followed the phone mode, so Light mode
 * plus a dark palette painted dark icons on a `#0F172A` bar.
 */
object SystemBarIcons {

    /** True when the bar needs light icons (the surface is dark). */
    fun isDark(surfaceColor: Int): Boolean = relativeLuminance(surfaceColor) < 0.5

    /** True when the bar needs dark icons (the surface is light). */
    fun needsDarkIcons(surfaceColor: Int): Boolean = !isDark(surfaceColor)

    /**
     * Dim behind an open sheet or dialog for the surface it shows. A light
     * sheet keeps a lighter dim; a dark sheet keeps a stronger one.
     */
    fun dimAmountFor(surfaceColor: Int): Float = if (isDark(surfaceColor)) 0.60f else 0.32f

    /** WCAG relative luminance, 0 (black) to 1 (white). */
    fun relativeLuminance(color: Int): Double {
        val r = linear(channel(color, 16))
        val g = linear(channel(color, 8))
        val b = linear(channel(color, 0))
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun channel(color: Int, shift: Int): Double =
        ((color shr shift) and 0xFF) / 255.0

    private fun linear(value: Double): Double =
        if (value <= 0.03928) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
}
