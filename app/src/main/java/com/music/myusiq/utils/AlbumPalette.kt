package com.music.myusiq.utils

/**
 * The colour the player takes from one album cover.
 *
 * The tint for the page follows the prominent (most populous) usable swatch
 * of the cover, not the single loudest accent colour. A grey cover still falls
 * back to the theme colour when no swatch is colourful enough, and the page
 * keeps its readable contrast rules.
 *
 * No Android types here, so a plain JVM test covers every rule.
 */
object AlbumPalette {

    /** One Palette swatch reduced to the two values the picker needs. */
    data class WeightedSwatch(val color: Int, val population: Int)

    /** A swatch below this saturation reads as grey and is skipped. */
    const val MIN_TINT_SATURATION = 0.20f

    /** The least scrim, on a black cover: 0.75 of 255. */
    const val BLUR_DIM_ALPHA = 191

    /** The strongest scrim, on a near-white cover: 0.94 of 255. */
    const val BLUR_MAX_DIM_ALPHA = 240

    /** Scrim fraction = 0.75 + 0.30 x cover brightness, capped at 0.94. */
    const val SCRIM_BASE_FRACTION = 0.75f
    const val SCRIM_BRIGHTNESS_FACTOR = 0.30f
    const val SCRIM_MAX_FRACTION = 0.94f

    /**
     * The brightest the page may be behind the controls while the blurred
     * cover is on. A pale cover with only the old dim left the page a mid grey
     * with pale text, so the scrim grows until the lightest part of the cover
     * is darker than this.
     */
    const val MAX_BLUR_SURFACE_LUMINANCE = 0.045

    private const val BLACK = 0xFF000000.toInt()

    /**
     * The first usable swatch in prominence order, else [fallback].
     *
     * Palette callers should pass swatches ordered from most to least
     * populous, or use [pickProminent] so population decides the winner
     * regardless of list order.
     */
    fun pick(swatches: List<Int>, fallback: Int): Int {
        swatches.forEach { colour ->
            if (!isOpaque(colour)) return@forEach
            if (saturation(colour) < MIN_TINT_SATURATION) return@forEach
            return colour
        }
        return fallback
    }

    /**
     * The most prominent (highest population) opaque, colourful swatch.
     *
     * A low-population neon accent no longer wins over the colour that covers
     * most of the artwork. Ties keep the first swatch, matching Palette's
     * population-descending order.
     */
    fun pickProminent(swatches: List<WeightedSwatch>, fallback: Int): Int {
        var best: Int? = null
        var bestPopulation = -1
        swatches.forEach { swatch ->
            if (!isOpaque(swatch.color)) return@forEach
            if (saturation(swatch.color) < MIN_TINT_SATURATION) return@forEach
            if (swatch.population > bestPopulation) {
                bestPopulation = swatch.population
                best = swatch.color
            }
        }
        return best ?: fallback
    }

    /**
     * The scrim over the blurred cover, in alpha 0-255.
     *
     * The strength follows the brightness of the cover:
     * 0.75 + 0.30 x relative luminance, capped at 0.94. A black cover gets the
     * 0.75 floor and a near-white cover gets the 0.94 cap.
     */
    fun scrimAlphaFor(coverColor: Int): Int {
        val brightness = PlayerButtonColors.relativeLuminance(coverColor).toFloat()
        val fraction = (SCRIM_BASE_FRACTION + SCRIM_BRIGHTNESS_FACTOR * brightness)
            .coerceAtMost(SCRIM_MAX_FRACTION)
        return Math.round(fraction * 255f).coerceIn(0, 255)
    }

    /** The colour that is really behind the controls: [coverColor] under [scrimAlpha]. */
    fun surfaceUnderScrim(coverColor: Int, scrimAlpha: Int): Int =
        PlayerButtonColors.blendOver(BLACK, scrimAlpha, coverColor)

    /**
     * The colour behind the controls while the blurred cover is on: the cover
     * under its scrim, which is exactly what is drawn on the page.
     */
    fun surfaceFor(blurredCoverColor: Int, dimmed: Boolean, dimAlpha: Int = BLUR_DIM_ALPHA): Int {
        if (!dimmed) return blurredCoverColor
        return surfaceUnderScrim(blurredCoverColor, maxOf(dimAlpha, scrimAlphaFor(blurredCoverColor)))
    }

    /**
     * The most lightness a cover may add to the dark page surface.
     *
     * A bright cover (rgb 216,209,209) used to lift the page to rgb(59,58,58),
     * a mid grey where pale text and icons washed out. The cover is pulled to a
     * dark hint of its colour first, so the page stays near rgb(20,20,20).
     */
    const val MAX_PAGE_COVER_LIGHTNESS = 0.22f

    /**
     * The page colour under the adaptive colours. The cover tints the theme
     * surface instead of being blended to near-black, so a coloured theme keeps
     * its colour on the player page. A bright cover is darkened the same way a
     * dark cover is kept dark, so the page never turns mid grey.
     */
    fun pageSurface(coverColor: Int, themeSurface: Int, coverWeight: Int = 38): Int =
        PlayerButtonColors.blendOver(
            PlayerButtonColors.withMaxLightness(coverColor, MAX_PAGE_COVER_LIGHTNESS),
            coverWeight,
            themeSurface,
        )

    /** The mean colour of a cover, used for the contrast check under the blur. */
    fun averageOf(pixels: IntArray): Int? {
        if (pixels.isEmpty()) return null
        var r = 0L
        var g = 0L
        var b = 0L
        var count = 0L
        pixels.forEach { colour ->
            if (((colour ushr 24) and 0xFF) < 0x10) return@forEach
            r += (colour shr 16) and 0xFF
            g += (colour shr 8) and 0xFF
            b += colour and 0xFF
            count++
        }
        if (count == 0L) return null
        return 0xFF000000.toInt() or
            ((r / count).toInt() shl 16) or
            ((g / count).toInt() shl 8) or
            (b / count).toInt()
    }

    /**
     * The lightest sample of a cover.
     *
     * The text is checked against this instead of the mean, so a bright band or
     * a white logo cannot leave one part of the page unreadable.
     */
    fun peakOf(pixels: IntArray): Int? {
        var peak: Int? = null
        var peakLuminance = -1.0
        pixels.forEach { colour ->
            if (((colour ushr 24) and 0xFF) < 0x10) return@forEach
            val luminance = PlayerButtonColors.relativeLuminance(colour)
            if (luminance > peakLuminance) {
                peakLuminance = luminance
                peak = 0xFF000000.toInt() or (colour and 0x00FFFFFF)
            }
        }
        return peak
    }

    /**
     * True when a cover has enough light and dark to be worth blurring. A flat
     * black or white cover looks the same after a blur, so the blur is skipped
     * and the battery is saved.
     */
    fun hasDetail(pixels: IntArray, minSpread: Double = 6.0): Boolean {
        if (pixels.isEmpty()) return false
        var sum = 0.0
        var count = 0
        var minLum = 1.0
        var maxLum = 0.0
        pixels.forEach { colour ->
            if (((colour ushr 24) and 0xFF) < 0x10) return@forEach
            val lum = PlayerButtonColors.relativeLuminance(colour)
            sum += lum
            count++
            if (lum < minLum) minLum = lum
            if (lum > maxLum) maxLum = lum
        }
        if (count == 0) return false
        val mean = sum / count
        var variance = 0.0
        pixels.forEach { colour ->
            if (((colour ushr 24) and 0xFF) < 0x10) return@forEach
            val delta = PlayerButtonColors.relativeLuminance(colour) - mean
            variance += delta * delta
        }
        val spread = kotlin.math.sqrt(variance / count) * 255.0
        return spread >= minSpread && (maxLum - minLum) * 255.0 >= minSpread
    }

    fun isOpaque(colour: Int): Boolean = ((colour ushr 24) and 0xFF) == 0xFF

    fun saturation(colour: Int): Float {
        val r = ((colour shr 16) and 0xFF) / 255f
        val g = ((colour shr 8) and 0xFF) / 255f
        val b = (colour and 0xFF) / 255f
        val max = maxOf(r, g, b)
        if (max <= 0f) return 0f
        return (max - minOf(r, g, b)) / max
    }
}
