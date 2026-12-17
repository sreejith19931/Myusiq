package com.music.myusiq.utils

import kotlin.math.abs
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The contrast rule for every control on the player page: the ink is chosen or
 * the cover colour is moved until it reads, and the cover's hue stays.
 */
class ReadableColorsTest {

    private val darkSurface = 0xFF101418.toInt()
    private val dimmedSurface = 0xFF0B0D0F.toInt()
    private val lightSurface = 0xFFF7F7FA.toInt()
    private val themeTint = 0xFF6750A4.toInt()

    private val covers = listOf(
        0xFF1B2A4A.toInt(), // deep navy
        0xFF6D5A4E.toInt(), // muted brown
        0xFFD84315.toInt(), // vivid orange
        0xFF2E7D32.toInt(), // green
        0xFFD7CCC8.toInt(), // pale cream
        0xFF808080.toInt(), // grey
    )

    @Test
    fun `an icon reaches 3 to 1 on every surface`() {
        covers.forEach { cover ->
            listOf(darkSurface, dimmedSurface, lightSurface).forEach { surface ->
                val colors = PlayerButtonColors.colorsFor(true, cover, surface, themeTint)
                val ratio = PlayerButtonColors.contrastRatio(colors.icon, surface)
                assertTrue("cover ${hex(cover)} on ${hex(surface)} gave $ratio", ratio >= 2.99)
            }
        }
    }

    @Test
    fun `text reaches 4 point 5 to 1 on every surface`() {
        covers.forEach { cover ->
            listOf(darkSurface, dimmedSurface, lightSurface).forEach { surface ->
                val colors = PlayerButtonColors.colorsFor(true, cover, surface, themeTint, text = true)
                val ratio = PlayerButtonColors.contrastRatio(colors.icon, surface)
                assertTrue("cover ${hex(cover)} on ${hex(surface)} gave $ratio", ratio >= 4.49)
            }
        }
    }

    @Test
    fun `the play button fill reads on the page and its icon reads on the fill`() {
        covers.forEach { cover ->
            listOf(darkSurface, dimmedSurface, lightSurface).forEach { surface ->
                val colors = PlayerButtonColors.colorsFor(
                    true, cover, surface, themeTint, fill = true,
                )
                val fill = colors.background!!
                assertTrue(
                    "fill ${hex(fill)} on ${hex(surface)}",
                    PlayerButtonColors.contrastRatio(fill, surface) >= 2.99,
                )
                assertTrue(
                    "icon ${hex(colors.icon)} on fill ${hex(fill)}",
                    PlayerButtonColors.contrastRatio(colors.icon, fill) >= 4.49,
                )
            }
        }
    }

    @Test
    fun `a lit pill keeps its ink readable over the page`() {
        covers.forEach { cover ->
            val colors = PlayerButtonColors.colorsFor(
                true, cover, dimmedSurface, themeTint, active = true,
            )
            val base = PlayerButtonColors.withAlpha(colors.background!!, 255)
            val shown = PlayerButtonColors.blendOver(
                base,
                PlayerButtonColors.ACTIVE_ALPHA,
                dimmedSurface,
            )
            assertTrue(
                PlayerButtonColors.contrastRatio(colors.icon, shown) >= 2.99,
            )
        }
    }

    @Test
    fun `a dark cover is made lighter and keeps its hue`() {
        val cover = 0xFF1B2A4A.toInt()
        val ink = PlayerButtonColors.readable(cover, darkSurface, 3.0)

        assertTrue(PlayerButtonColors.contrastRatio(ink, darkSurface) >= 3.0)
        assertTrue(hueGap(cover, ink) <= 4f)
    }

    @Test
    fun `a pale cover is made darker on a light page and keeps its hue`() {
        val cover = 0xFFD7CCC8.toInt()
        val ink = PlayerButtonColors.readable(cover, lightSurface, 4.5)

        assertTrue(PlayerButtonColors.contrastRatio(ink, lightSurface) >= 4.5)
        assertTrue(hueGap(cover, ink) <= 12f)
    }

    @Test
    fun `a mid grey cannot pass and becomes black or white`() {
        val ink = PlayerButtonColors.readable(0xFF777777.toInt(), 0xFF777777.toInt(), 4.5)

        assertTrue(ink == 0xFF000000.toInt() || ink == 0xFFFFFFFF.toInt())
    }

    @Test
    fun `the theme colour is only used when the adaptive colours are off and still reads`() {
        covers.forEach { cover ->
            val colors = PlayerButtonColors.colorsFor(true, cover, dimmedSurface, themeTint)
            assertTrue(colors.icon != themeTint)
            val off = PlayerButtonColors.colorsFor(false, cover, dimmedSurface, themeTint).icon
            assertTrue(
                "adaptive-off ink ${hex(off)} on ${hex(dimmedSurface)} gave ${PlayerButtonColors.contrastRatio(off, dimmedSurface)}",
                PlayerButtonColors.contrastRatio(off, dimmedSurface) >= 2.99,
            )
            assertEquals(
                themeTint,
                PlayerButtonColors.colorsFor(false, cover, lightSurface, themeTint).icon,
            )
        }
    }

    private fun hueGap(a: Int, b: Int): Float = min(
        abs(PlayerButtonColors.hue(a) - PlayerButtonColors.hue(b)),
        360f - abs(PlayerButtonColors.hue(a) - PlayerButtonColors.hue(b)),
    )

    private fun hex(color: Int): String = String.format("%08X", color)
}
