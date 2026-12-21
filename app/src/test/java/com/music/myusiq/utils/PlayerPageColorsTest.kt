package com.music.myusiq.utils

import kotlin.math.abs
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shared function that paints the player page. The phone test proved that
 * the page failed as soon as the tint or a dimmed copy of it was used, so these
 * tests state the rule for every cover: text 4.5 to 1, icons 3 to 1, and the
 * theme colours when no tint can pass.
 */
class PlayerPageColorsTest {

    private val darkSurface = 0xFF101418.toInt()
    private val lightSurface = 0xFFF7F7FA.toInt()
    private val scrimmedSurface = 0xFF2A2A2A.toInt()

    private val themeText = 0xFFE6E1E5.toInt()
    private val themeIcon = 0xFFCAC4D0.toInt()
    private val themeAccent = 0xFFD0BCFF.toInt()
    private val themeBadgeBackground = 0xFF36343B.toInt()
    private val themeBadgeText = 0xFFE6E1E5.toInt()

    /** Twelve covers the phone test named, plus a few more. */
    private val covers = listOf(
        0xFFFF0000.toInt(), // pure red
        0xFF0000FF.toInt(), // pure blue
        0xFF00FF00.toInt(), // pure green
        0xFFFFFF00.toInt(), // pure yellow
        0xFF000000.toInt(), // black
        0xFFFFFFFF.toInt(), // white
        0xFF808080.toInt(), // mid grey
        0xFFFFC0CB.toInt(), // pale pink
        0xFF1B2A4A.toInt(), // deep navy
        0xFFD84315.toInt(), // vivid orange
        0xFF00BCD4.toInt(), // cyan
        0xFFFF00FF.toInt(), // magenta
        0xFF6D4C41.toInt(), // brown
    )

    private val surfaces = listOf(darkSurface, lightSurface, scrimmedSurface)

    private fun colors(cover: Int, surface: Int) = PlayerPageColors.colorsFor(
        useAdaptive = true,
        swatch = cover,
        surface = surface,
        themeText = themeText,
        themeIcon = themeIcon,
        themeAccent = themeAccent,
        themeBadgeBackground = themeBadgeBackground,
        themeBadgeText = themeBadgeText,
        themeBadgeIcon = themeIcon,
    )

    @Test
    fun `normal text reaches 4 point 5 to 1 on every cover and surface`() {
        covers.forEach { cover ->
            surfaces.forEach { surface ->
                val page = colors(cover, surface)
                val ratio = PlayerButtonColors.contrastRatio(page.text, surface)
                assertTrue(
                    "text ${hex(page.text)} on ${hex(surface)} for cover ${hex(cover)} gave $ratio",
                    ratio >= 4.49,
                )
                assertEquals("the secondary ink must not be dimmed", page.text, page.secondary)
            }
        }
    }

    @Test
    fun `icons reach 3 to 1 on every cover and surface`() {
        covers.forEach { cover ->
            surfaces.forEach { surface ->
                val page = colors(cover, surface)
                val ratio = PlayerButtonColors.contrastRatio(page.icon, surface)
                assertTrue(
                    "icon ${hex(page.icon)} on ${hex(surface)} for cover ${hex(cover)} gave $ratio",
                    ratio >= 2.99,
                )
                assertTrue(
                    "the accent must read too: ${hex(page.accent)}",
                    PlayerButtonColors.contrastRatio(page.accent, surface) >= 2.99,
                )
            }
        }
    }

    @Test
    fun `no ink is a see-through copy of another`() {
        covers.forEach { cover ->
            val page = colors(cover, darkSurface)
            listOf(page.text, page.secondary, page.icon, page.accent).forEach { ink ->
                assertEquals("ink ${hex(ink)} must be opaque", 0xFF, (ink ushr 24) and 0xFF)
            }
        }
    }

    @Test
    fun `a strong cover keeps its hue in the tint`() {
        listOf(0xFFFF0000.toInt(), 0xFF1E88E5.toInt(), 0xFF00A651.toInt()).forEach { cover ->
            surfaces.forEach { surface ->
                val page = colors(cover, surface)
                assertTrue("cover ${hex(cover)} on ${hex(surface)}", page.tinted)
                assertEquals(
                    "the text and the icon share one tint",
                    page.text,
                    page.secondary,
                )
                assertTrue(
                    "the hue of ${hex(cover)} must stay",
                    hueGap(cover, page.icon) <= 20f,
                )
            }
        }
    }

    @Test
    fun `a grey cover falls back to the theme colours`() {
        val page = colors(0xFF808080.toInt(), darkSurface)

        assertTrue("a grey cover cannot tint the page", page.usedFallback)
        assertFalse(page.tinted)
        assertEquals(themeText, page.text)
        assertEquals(themeIcon, page.icon)
        assertEquals(themeAccent, page.accent)
    }

    @Test
    fun `a black cover falls back to the theme colours`() {
        val page = colors(0xFF000000.toInt(), darkSurface)

        assertTrue(page.usedFallback)
        assertEquals(themeText, page.text)
    }

    @Test
    fun `a white cover falls back to the theme colours`() {
        val page = colors(0xFFFFFFFF.toInt(), darkSurface)

        assertTrue(page.usedFallback)
        assertEquals(themeText, page.text)
    }

    @Test
    fun `a white cover on a light page is made to read`() {
        val page = colors(0xFFFFFFFF.toInt(), lightSurface)

        assertTrue(page.usedFallback)
        assertTrue(PlayerButtonColors.contrastRatio(page.text, lightSurface) >= 4.5)
        assertTrue(PlayerButtonColors.contrastRatio(page.icon, lightSurface) >= 3.0)
    }

    @Test
    fun `a white cover on a dark page gives readable text, not pale pink`() {
        val page = colors(0xFFFFFFFF.toInt(), scrimmedSurface)

        assertTrue(PlayerButtonColors.contrastRatio(page.text, scrimmedSurface) >= 4.5)
        assertTrue(page.usedFallback)
    }

    /** The four surfaces the phone test of 1.9.5 measured. */
    @Test
    fun `a near white cover keeps the dark page dark and its inks read`() {
        val themeSurface = 0xFF1C1B1F.toInt()
        val bright = 0xFFD8D1D1.toInt()
        val page = AlbumPalette.pageSurface(bright, themeSurface)

        assertTrue(
            "the page ${hex(page)} must stay near black",
            PlayerButtonColors.relativeLuminance(page) <= 0.03,
        )
        val colors = colors(bright, page)
        assertTrue(PlayerButtonColors.contrastRatio(colors.text, page) >= 4.5)
        assertTrue(PlayerButtonColors.contrastRatio(colors.icon, page) >= 3.0)
    }

    @Test
    fun `a green cover darkens on a light page until every control reads`() {
        val green = 0xFF00A651.toInt()
        val colors = colors(green, lightSurface)

        assertTrue(
            "icon ${hex(colors.icon)} gave ${PlayerButtonColors.contrastRatio(colors.icon, lightSurface)}",
            PlayerButtonColors.contrastRatio(colors.icon, lightSurface) >= 3.0,
        )
        assertTrue(
            "text ${hex(colors.text)} gave ${PlayerButtonColors.contrastRatio(colors.text, lightSurface)}",
            PlayerButtonColors.contrastRatio(colors.text, lightSurface) >= 4.5,
        )
        assertTrue(PlayerButtonColors.contrastRatio(colors.accent, lightSurface) >= 3.0)
    }

    @Test
    fun `the time labels share the artist ink and read as normal text`() {
        // The title, the artist, the current time and the total time are all
        // painted with page.text, so one check covers the four labels.
        listOf(
            0xFF00A651.toInt(),
            0xFF2B2B2B.toInt(),
            0xFF808080.toInt(),
            0xFFD8D1D1.toInt(),
        ).forEach { cover ->
            surfaces.forEach { surface ->
                val page = colors(cover, surface)
                val ratio = PlayerButtonColors.contrastRatio(page.text, surface)
                assertTrue(
                    "label ink ${hex(page.text)} on ${hex(surface)} for ${hex(cover)} gave $ratio",
                    ratio >= 4.5,
                )
            }
        }
    }

    @Test
    fun `every ink keeps headroom over the rule`() {
        // Anti-aliasing on thin strokes reads a little darker than the fill, so
        // the chosen inks sit above the rule instead of exactly on it.
        val page = colors(0xFF00A651.toInt(), lightSurface)
        assertTrue(
            PlayerButtonColors.contrastRatio(page.text, lightSurface) >=
                PlayerButtonColors.MIN_TEXT_CONTRAST * PlayerButtonColors.SAFETY_MARGIN - 0.01,
        )
        assertTrue(
            PlayerButtonColors.contrastRatio(page.icon, lightSurface) >=
                PlayerButtonColors.MIN_ICON_CONTRAST * PlayerButtonColors.SAFETY_MARGIN - 0.01,
        )
    }

    @Test
    fun `the quality badge keeps its theme pill and tints its text and icon`() {
        surfaces.forEach { surface ->
            listOf(0xFFFF0000.toInt(), 0xFF1E88E5.toInt(), 0xFF00A651.toInt()).forEach { cover ->
                val page = colors(cover, surface)
                assertEquals(themeBadgeBackground, page.badgeBackground)
                assertTrue("badge text must take the cover colour", page.badgeText != themeBadgeText)
                assertTrue("badge icon must take the cover colour", page.badgeIcon != themeIcon)
                val textRatio =
                    PlayerButtonColors.contrastRatio(page.badgeText, page.badgeBackground)
                assertTrue(
                    "badge text ${hex(page.badgeText)} on ${hex(page.badgeBackground)} gave $textRatio",
                    textRatio >= PlayerButtonColors.MIN_TEXT_CONTRAST *
                        PlayerButtonColors.SAFETY_MARGIN - 0.01,
                )
                val iconRatio =
                    PlayerButtonColors.contrastRatio(page.badgeIcon, page.badgeBackground)
                assertTrue(
                    "badge icon ${hex(page.badgeIcon)} on ${hex(page.badgeBackground)} gave $iconRatio",
                    iconRatio >= PlayerButtonColors.MIN_ICON_CONTRAST *
                        PlayerButtonColors.SAFETY_MARGIN - 0.01,
                )
                assertTrue(
                    "badge text lost the cover hue",
                    hueGap(cover, page.badgeText) <= 20f,
                )
                assertTrue(
                    "badge icon lost the cover hue",
                    hueGap(cover, page.badgeIcon) <= 20f,
                )
            }
        }
    }

    @Test
    fun `with the adaptive colours off readable theme ink is kept`() {
        covers.forEach { cover ->
            val page = PlayerPageColors.colorsFor(
                useAdaptive = false,
                swatch = cover,
                surface = darkSurface,
                themeText = themeText,
                themeIcon = themeIcon,
                themeAccent = themeAccent,
                themeBadgeBackground = themeBadgeBackground,
                themeBadgeText = themeBadgeText,
                themeBadgeIcon = themeIcon,
            )
            assertEquals("cover ${hex(cover)} must clear the tint", themeText, page.text)
            assertEquals(themeText, page.secondary)
            assertEquals(themeIcon, page.icon)
            assertEquals(themeAccent, page.accent)
            assertEquals(themeBadgeBackground, page.badgeBackground)
            assertEquals(themeBadgeText, page.badgeText)
            assertEquals(themeIcon, page.badgeIcon)
            assertFalse(page.tinted)
            assertTrue(PlayerButtonColors.contrastRatio(page.text, darkSurface) >= 4.5)
            assertTrue(PlayerButtonColors.contrastRatio(page.icon, darkSurface) >= 3.0)
        }
    }

    @Test
    fun `with the adaptive colours off light theme ink becomes light on a dark blur`() {
        val lightThemeText = 0xFF1C1B1F.toInt()
        val lightThemeIcon = 0xFF49454F.toInt()
        val lightThemeAccent = 0xFF6750A4.toInt()
        val blurSurface = 0xFF050608.toInt()
        val page = PlayerPageColors.colorsFor(
            useAdaptive = false,
            swatch = 0xFFFF0000.toInt(),
            surface = blurSurface,
            themeText = lightThemeText,
            themeIcon = lightThemeIcon,
            themeAccent = lightThemeAccent,
            themeBadgeBackground = themeBadgeBackground,
            themeBadgeText = themeBadgeText,
            themeBadgeIcon = lightThemeIcon,
        )
        assertFalse(page.tinted)
        assertTrue(
            "dark text must not stay on black: contrast ${PlayerButtonColors.contrastRatio(page.text, blurSurface)}",
            PlayerButtonColors.contrastRatio(page.text, blurSurface) >= 4.5,
        )
        assertTrue(PlayerButtonColors.contrastRatio(page.secondary, blurSurface) >= 4.5)
        assertTrue(PlayerButtonColors.contrastRatio(page.icon, blurSurface) >= 3.0)
        assertTrue(PlayerButtonColors.contrastRatio(page.accent, blurSurface) >= 3.0)
    }

    @Test
    fun `a missing cover uses the theme colours`() {
        val page = PlayerPageColors.colorsFor(
            useAdaptive = true,
            swatch = null,
            surface = darkSurface,
            themeText = themeText,
            themeIcon = themeIcon,
            themeAccent = themeAccent,
            themeBadgeBackground = themeBadgeBackground,
            themeBadgeText = themeBadgeText,
            themeBadgeIcon = themeIcon,
        )

        assertTrue(page.usedFallback)
        assertEquals(themeText, page.text)
    }

    @Test
    fun `a see-through swatch is not used as a tint`() {
        val page = colors(0x80FF0000.toInt(), darkSurface)

        assertTrue(page.usedFallback)
        assertEquals(themeText, page.text)
    }

    private fun hueGap(a: Int, b: Int): Float = min(
        abs(PlayerButtonColors.hue(a) - PlayerButtonColors.hue(b)),
        360f - abs(PlayerButtonColors.hue(a) - PlayerButtonColors.hue(b)),
    )

    private fun hex(color: Int): String = String.format("%08X", color)
}
