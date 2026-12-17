package com.music.myusiq.utils

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The colours of one player button. [background] is null for an icon button
 * that keeps the page behind it.
 */
data class ButtonColors(val background: Int?, val icon: Int)

/**
 * The colours the player page takes from the album cover.
 *
 * One function, [colorsFor], answers for every button, icon and label on the
 * page, so all of them use the same cover colour and none of them can be left
 * grey. A colour that is too dark or too pale for the page is not thrown away:
 * its lightness is moved until it reads, and its hue from the cover is kept.
 *
 * No Android types here, so a plain JVM test covers every rule.
 */
object PlayerButtonColors {

    /** The alpha of the soft pill behind a button that is switched on. */
    const val ACTIVE_ALPHA = 45

    /** An icon must reach this contrast against what is behind it. */
    const val MIN_ICON_CONTRAST = 3.0

    /** Text must reach this contrast against what is behind it. */
    const val MIN_TEXT_CONTRAST = 4.5

    /**
     * Headroom on every ratio check.
     *
     * The WCAG formula is exact, but a phone measures a glyph a little darker
     * than its fill because of anti-aliasing on thin strokes. The phone test
     * read 2.42 for an icon that the formula cleared at 3.0, so every ink is
     * now chosen with this margin and can only come out above the rule.
     */
    const val SAFETY_MARGIN = 1.1

    /** Below this saturation a swatch reads as grey, not as a colour. */
    private const val MIN_SATURATION = 0.12f

    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()

    /**
     * Every player button asks this one function for its colours.
     *
     * - Adaptive off: the theme tint, as the player looked before.
     * - Adaptive on: the cover colour. A plain icon keeps its hue and is made
     *   light or dark enough to reach [MIN_ICON_CONTRAST] on [surface]; text
     *   reaches [MIN_TEXT_CONTRAST]. The filled play button takes the cover
     *   colour as its background, made readable against the page, and black or
     *   white for its icon. The theme colour is never used while the adaptive
     *   colours are on.
     */
    fun colorsFor(
        useAdaptive: Boolean,
        swatch: Int?,
        surface: Int,
        themeTint: Int,
        fill: Boolean = false,
        active: Boolean = false,
        text: Boolean = false,
    ): ButtonColors {
        val minRatio = (if (text) MIN_TEXT_CONTRAST else MIN_ICON_CONTRAST) * SAFETY_MARGIN

        if (!useAdaptive) {
            // Adaptive off keeps the theme tint, but the ink must still read
            // on the surface really painted: a dark blur needs light ink in
            // the Light theme too.
            return when {
                fill -> ButtonColors(themeTint, contentOn(themeTint))
                active -> {
                    val background = withAlpha(themeTint, ACTIVE_ALPHA)
                    val shown = blendOver(themeTint, ACTIVE_ALPHA, surface)
                    ButtonColors(background, readable(themeTint, shown, minRatio))
                }
                else -> ButtonColors(null, readable(themeTint, surface, minRatio))
            }
        }

        val art = swatch?.takeIf { isUsable(it) }

        if (fill) {
            val base = art ?: themeTint
            val background = ensureContrast(base, surface, MIN_ICON_CONTRAST * SAFETY_MARGIN)
                ?: inkFor(surface, MIN_ICON_CONTRAST * SAFETY_MARGIN)
            return ButtonColors(background, inkFor(background, MIN_TEXT_CONTRAST * SAFETY_MARGIN))
        }

        if (active) {
            val base = ensureContrast(art ?: themeTint, surface, MIN_ICON_CONTRAST * SAFETY_MARGIN)
                ?: inkFor(surface, MIN_ICON_CONTRAST * SAFETY_MARGIN)
            val background = withAlpha(base, ACTIVE_ALPHA)
            val shown = blendOver(base, ACTIVE_ALPHA, surface)
            return ButtonColors(background, inkFor(shown, minRatio))
        }

        val base = art ?: contentOn(surface)
        return ButtonColors(null, readable(base, surface, minRatio))
    }

    /**
     * [colour] with its lightness moved, and its hue kept, until it reads on
     * [background] at [minRatio]. Null when no lightness works.
     */
    fun ensureContrast(colour: Int, background: Int, minRatio: Double): Int? {
        if (contrastRatio(colour, background) >= minRatio) return colour
        val hsl = toHsl(colour)
        val lighten = relativeLuminance(background) < 0.5
        val start = hsl[2]
        val end = if (lighten) 1f else 0f
        for (step in 1..100) {
            val lightness = start + (end - start) * (step / 100f)
            val candidate = fromHsl(hsl[0], hsl[1], lightness)
            if (contrastRatio(candidate, background) >= minRatio) return candidate
        }
        return null
    }

    /** [colour] that reads on [background], else black or white. */
    fun readable(colour: Int, background: Int, minRatio: Double): Int =
        ensureContrast(colour, background, minRatio) ?: inkFor(background, minRatio)

    /** Black or white, whichever reaches [minRatio] best on [background]. */
    fun inkFor(background: Int, minRatio: Double): Int {
        val black = contrastRatio(background, BLACK)
        val white = contrastRatio(background, WHITE)
        if (black >= minRatio && black >= white) return BLACK
        if (white >= minRatio) return WHITE
        return if (black >= white) BLACK else WHITE
    }

    /** The icon colour for one player button. With adaptive off: [fallback]. */
    fun iconFor(useAdaptive: Boolean, swatch: Int?, background: Int, fallback: Int): Int {
        if (!useAdaptive) return fallback
        return iconOn(swatch, background, fallback)
    }

    /**
     * The icon colour for one cover: the cover's own colour when it reads on
     * [background], else [fallback].
     */
    fun iconOn(swatch: Int?, background: Int, fallback: Int): Int {
        if (swatch == null) return fallback
        val alpha = (swatch ushr 24) and 0xFF
        if (alpha < 0xFF) return fallback
        if (saturation(swatch) < MIN_SATURATION) return fallback
        if (contrastRatio(swatch, background) < MIN_ICON_CONTRAST) return fallback
        return swatch
    }

    /** True when a swatch is a real, opaque colour and not grey. */
    fun isUsable(swatch: Int?): Boolean {
        if (swatch == null) return false
        val alpha = (swatch ushr 24) and 0xFF
        if (alpha < 0xFF) return false
        return saturation(swatch) >= MIN_SATURATION
    }

    /** [color] laid over [background] with [alpha] (0-255). */
    fun blendOver(color: Int, alpha: Int, background: Int): Int {
        val a = alpha.coerceIn(0, 255) / 255f
        val r = (((color shr 16) and 0xFF) * a + ((background shr 16) and 0xFF) * (1f - a)).toInt()
        val g = (((color shr 8) and 0xFF) * a + ((background shr 8) and 0xFF) * (1f - a)).toInt()
        val b = ((color and 0xFF) * a + (background and 0xFF) * (1f - a)).toInt()
        return 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
    }

    /**
     * [colour] with its hue and saturation kept and its lightness capped at
     * [maxLightness]. A near-white cover is pulled to a dark hint of its colour
     * instead of washing the page to mid grey.
     */
    fun withMaxLightness(colour: Int, maxLightness: Float): Int {
        if (maxLightness >= 1f) return colour
        val hsl = toHsl(colour)
        if (hsl[2] <= maxLightness) return colour
        return fromHsl(hsl[0], hsl[1], maxLightness)
    }

    /** [color] with a new [alpha] (0-255). */
    fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    fun hue(color: Int): Float = toHsl(color)[0]

    fun saturation(color: Int): Float = toHsl(color)[1]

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

    /** Hue in 0..360, saturation and lightness in 0..1. */
    private fun toHsl(color: Int): FloatArray {
        val r = ((color shr 16) and 0xFF) / 255f
        val g = ((color shr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = max - min
        var hue = when {
            delta == 0f -> 0f
            max == r -> 60f * (((g - b) / delta) % 6f)
            max == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }
        if (hue < 0f) hue += 360f
        val lightness = (max + min) / 2f
        val saturation = if (delta == 0f) 0f else delta / (1f - abs(2f * lightness - 1f))
        return floatArrayOf(hue, saturation.coerceIn(0f, 1f), lightness)
    }

    private fun fromHsl(hue: Float, saturation: Float, lightness: Float): Int {
        val c = (1f - abs(2f * lightness - 1f)) * saturation
        val h = ((hue % 360f) + 360f) % 360f / 60f
        val x = c * (1f - abs(h % 2f - 1f))
        val (r1, g1, b1) = when {
            h < 1f -> Triple(c, x, 0f)
            h < 2f -> Triple(x, c, 0f)
            h < 3f -> Triple(0f, c, x)
            h < 4f -> Triple(0f, x, c)
            h < 5f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val m = lightness - c / 2f
        val r = ((r1 + m) * 255f).toInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).toInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).toInt().coerceIn(0, 255)
        return 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
    }
}
