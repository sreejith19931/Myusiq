package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumPaletteTest {

    private val themeTint = 0xFF6750A4.toInt()

    @Test
    fun `the average grey of a cover is not used as the tint`() {
        val greys = listOf(0xFF808080.toInt(), 0xFF9E9E9E.toInt(), 0xFF4F4F4F.toInt())

        assertEquals(themeTint, AlbumPalette.pick(greys, themeTint))
    }

    @Test
    fun `the prominent swatch wins over a more saturated accent`() {
        val swatches = listOf(
            AlbumPalette.WeightedSwatch(0xFF808080.toInt(), 2000), // grey cover
            AlbumPalette.WeightedSwatch(0xFF6D5A4E.toInt(), 900),  // muted brown, dominant colour
            AlbumPalette.WeightedSwatch(0xFFD84315.toInt(), 60),   // vivid orange, small accent
            AlbumPalette.WeightedSwatch(0xFF2E7D32.toInt(), 40),   // green, small accent
        )

        assertEquals(0xFF6D5A4E.toInt(), AlbumPalette.pickProminent(swatches, themeTint))
    }

    @Test
    fun `prominent choice ignores swatch list order`() {
        val swatches = listOf(
            AlbumPalette.WeightedSwatch(0xFFD84315.toInt(), 60),   // vivid orange
            AlbumPalette.WeightedSwatch(0xFF6D5A4E.toInt(), 900),  // muted brown
            AlbumPalette.WeightedSwatch(0xFF2E7D32.toInt(), 40),   // green
        )

        assertEquals(0xFF6D5A4E.toInt(), AlbumPalette.pickProminent(swatches, themeTint))
        assertEquals(
            0xFF6D5A4E.toInt(),
            AlbumPalette.pickProminent(swatches.reversed(), themeTint),
        )
    }

    @Test
    fun `pick uses prominence order and does not chase saturation`() {
        // Palette swatches are ordered by population descending.
        val swatches = listOf(
            0xFF808080.toInt(), // grey, largest population -> skipped
            0xFF6D5A4E.toInt(), // muted brown, next largest -> chosen
            0xFFD84315.toInt(), // vivid orange, small accent
            0xFF2E7D32.toInt(), // green
        )

        assertEquals(0xFF6D5A4E.toInt(), AlbumPalette.pick(swatches, themeTint))
    }

    @Test
    fun `a grey prominent swatch falls back to the next colourful one`() {
        val swatches = listOf(
            AlbumPalette.WeightedSwatch(0xFF808080.toInt(), 5000),
            AlbumPalette.WeightedSwatch(0xFF1E88E5.toInt(), 300),
        )

        assertEquals(0xFF1E88E5.toInt(), AlbumPalette.pickProminent(swatches, themeTint))
    }

    @Test
    fun `a see-through swatch is skipped`() {
        val swatches = listOf(0x80FF0000.toInt(), 0xFF1E88E5.toInt())

        assertEquals(0xFF1E88E5.toInt(), AlbumPalette.pick(swatches, themeTint))
        assertEquals(
            0xFF1E88E5.toInt(),
            AlbumPalette.pickProminent(
                listOf(
                    AlbumPalette.WeightedSwatch(0x80FF0000.toInt(), 1000),
                    AlbumPalette.WeightedSwatch(0xFF1E88E5.toInt(), 10),
                ),
                themeTint,
            ),
        )
    }

    @Test
    fun `an all-grey weighted cover falls back to the theme`() {
        val swatches = listOf(
            AlbumPalette.WeightedSwatch(0xFF808080.toInt(), 500),
            AlbumPalette.WeightedSwatch(0xFF4F4F4F.toInt(), 100),
        )

        assertEquals(themeTint, AlbumPalette.pickProminent(swatches, themeTint))
    }

    @Test
    fun `an empty cover falls back to the theme`() {
        assertEquals(themeTint, AlbumPalette.pick(emptyList(), themeTint))
    }

    @Test
    fun `the fallback tint reads on the page it is painted on`() {
        val surface = 0xFF121212.toInt()
        val tint = AlbumPalette.pick(emptyList(), 0xFF1565C0.toInt())
        val ink = PlayerButtonColors.readable(tint, surface, PlayerButtonColors.MIN_ICON_CONTRAST)

        assertTrue(PlayerButtonColors.contrastRatio(ink, surface) >= PlayerButtonColors.MIN_ICON_CONTRAST)
    }

    @Test
    fun `the dimmed surface is the cover colour pushed down`() {
        val page = 0xFF3A2E28.toInt()

        val dimmed = AlbumPalette.surfaceFor(page, dimmed = true)
        val plain = AlbumPalette.surfaceFor(page, dimmed = false)

        assertEquals(page, plain)
        assertTrue(
            PlayerButtonColors.relativeLuminance(dimmed) < PlayerButtonColors.relativeLuminance(page)
        )
    }
}
