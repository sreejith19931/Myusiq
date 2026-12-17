package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one colour helper every player button uses. These tests state which
 * extracted colour and which ink a button gets, so a missed button shows up
 * here as a rule that breaks.
 */
class PlayerButtonColorsForTest {

    private val darkSurface = 0xFF101418.toInt()
    private val lightSurface = 0xFFF7F7FA.toInt()
    private val themeTint = 0xFF6750A4.toInt()
    private val brightCover = 0xFFFFE082.toInt()
    private val deepCover = 0xFF1B2A4A.toInt()

    @Test
    fun `with the adaptive colours off a plain button keeps a readable theme tint and no pill`() {
        val onLight = PlayerButtonColors.colorsFor(
            useAdaptive = false, swatch = brightCover, surface = lightSurface, themeTint = themeTint,
        )
        assertEquals(themeTint, onLight.icon)
        assertNull(onLight.background)

        val onDarkBlur = PlayerButtonColors.colorsFor(
            useAdaptive = false, swatch = brightCover, surface = darkSurface, themeTint = themeTint,
        )
        assertNull(onDarkBlur.background)
        assertTrue(
            "theme tint must read on a dark blur: ${PlayerButtonColors.contrastRatio(onDarkBlur.icon, darkSurface)}",
            PlayerButtonColors.contrastRatio(onDarkBlur.icon, darkSurface) >= PlayerButtonColors.MIN_ICON_CONTRAST,
        )
    }

    @Test
    fun `with the adaptive colours off the play button keeps the theme fill and its ink`() {
        val colors = PlayerButtonColors.colorsFor(
            useAdaptive = false, swatch = brightCover, surface = darkSurface,
            themeTint = themeTint, fill = true,
        )

        assertEquals(themeTint, colors.background)
        assertEquals(PlayerButtonColors.contentOn(themeTint), colors.icon)
    }

    @Test
    fun `with the adaptive colours off a light pill keeps the theme tint and readable ink`() {
        val colors = PlayerButtonColors.colorsFor(
            useAdaptive = false, swatch = brightCover, surface = darkSurface,
            themeTint = themeTint, active = true,
        )

        assertEquals(PlayerButtonColors.withAlpha(themeTint, PlayerButtonColors.ACTIVE_ALPHA), colors.background)
        val shown = PlayerButtonColors.blendOver(themeTint, PlayerButtonColors.ACTIVE_ALPHA, darkSurface)
        assertTrue(PlayerButtonColors.contrastRatio(colors.icon, shown) >= PlayerButtonColors.MIN_ICON_CONTRAST)
    }

    @Test
    fun `with the adaptive colours on a bright cover tints the plain button`() {
        val colors = PlayerButtonColors.colorsFor(
            useAdaptive = true, swatch = brightCover, surface = darkSurface, themeTint = themeTint,
        )

        assertEquals(brightCover, colors.icon)
        assertNull(colors.background)
    }

    @Test
    fun `with the adaptive colours on a deep cover tints a light page`() {
        val colors = PlayerButtonColors.colorsFor(
            useAdaptive = true, swatch = deepCover, surface = lightSurface, themeTint = themeTint,
        )

        assertEquals(deepCover, colors.icon)
    }

    @Test
    fun `with the adaptive colours on a dark cover is made lighter, never the theme`() {
        val cover = 0xFF1B2A4A.toInt()
        val colors = PlayerButtonColors.colorsFor(
            useAdaptive = true, swatch = cover, surface = darkSurface, themeTint = themeTint,
        )

        assertTrue(colors.icon != themeTint)
        assertTrue(
            PlayerButtonColors.contrastRatio(colors.icon, darkSurface) >=
                PlayerButtonColors.MIN_ICON_CONTRAST
        )
        val hueGap = kotlin.math.abs(PlayerButtonColors.hue(colors.icon) - PlayerButtonColors.hue(cover))
        assertTrue("hue moved by $hueGap", kotlin.math.min(hueGap, 360f - hueGap) <= 6f)
    }

    @Test
    fun `with the adaptive colours on grey art gives black or white, never the theme`() {
        val colors = PlayerButtonColors.colorsFor(
            useAdaptive = true, swatch = 0xFF808080.toInt(), surface = lightSurface, themeTint = themeTint,
        )

        assertEquals(0xFF000000.toInt(), colors.icon)
    }

    @Test
    fun `with the adaptive colours on no art gives black or white, never the theme`() {
        val colors = PlayerButtonColors.colorsFor(
            useAdaptive = true, swatch = null, surface = darkSurface, themeTint = themeTint,
        )

        assertEquals(0xFFFFFFFF.toInt(), colors.icon)
    }

    @Test
    fun `the play button takes the cover as its fill and the higher contrast ink`() {
        val colors = PlayerButtonColors.colorsFor(
            useAdaptive = true, swatch = brightCover, surface = darkSurface,
            themeTint = themeTint, fill = true,
        )

        assertEquals(brightCover, colors.background)
        assertEquals(0xFF000000.toInt(), colors.icon)
        assertTrue(PlayerButtonColors.contrastRatio(brightCover, colors.icon) >= 4.5)
    }

    @Test
    fun `a lit pill blends the cover over the page and its ink reads`() {
        val colors = PlayerButtonColors.colorsFor(
            useAdaptive = true, swatch = brightCover, surface = darkSurface,
            themeTint = themeTint, active = true,
        )

        assertEquals(
            PlayerButtonColors.withAlpha(brightCover, PlayerButtonColors.ACTIVE_ALPHA),
            colors.background,
        )
        val shown = PlayerButtonColors.blendOver(brightCover, PlayerButtonColors.ACTIVE_ALPHA, darkSurface)
        assertTrue(PlayerButtonColors.contrastRatio(shown, colors.icon) >= 3.0)
    }

    @Test
    fun `every button of one cover gets the same colour`() {
        val covers = listOf(brightCover, deepCover, 0xFF00C853.toInt(), 0xFF7B1FA2.toInt())
        val surfaces = listOf(darkSurface, lightSurface)
        covers.forEach { cover ->
            surfaces.forEach { surface ->
                val first = PlayerButtonColors.colorsFor(true, cover, surface, themeTint)
                val second = PlayerButtonColors.colorsFor(true, cover, surface, themeTint)
                assertEquals("cover $cover on $surface", first, second)
                assertTrue("cover $cover must not fall back to the theme", first.icon != themeTint)
            }
        }
    }

    @Test
    fun `the blend keeps the page where the cover is clear`() {
        assertEquals(darkSurface, PlayerButtonColors.blendOver(brightCover, 0, darkSurface))
        assertEquals(0xFFFFE082.toInt(), PlayerButtonColors.blendOver(brightCover, 255, darkSurface))
    }
}
