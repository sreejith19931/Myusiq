package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The colours the player checks its controls against: the mean of the blurred
 * cover, the page surface the cover tints, and the decision to skip a blur.
 */
class PlayerSurfaceTest {

    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    @Test
    fun `the mean of a flat cover is that colour`() {
        val mean = AlbumPalette.averageOf(IntArray(50) { 0xFF3366CC.toInt() })
        assertEquals(0xFF3366CC.toInt(), mean)
    }

    @Test
    fun `half black and half white averages to mid grey`() {
        val mean = AlbumPalette.averageOf(IntArray(40) { index -> if (index % 2 == 0) black else white })
        assertNotNull(mean)
        val r = (mean!! shr 16) and 0xFF
        assertTrue("mean red channel was $r", r in 120..136)
    }

    @Test
    fun `an empty sample has no mean`() {
        assertEquals(null, AlbumPalette.averageOf(IntArray(0)))
    }

    @Test
    fun `a bright cover keeps the surface brighter than a dark cover`() {
        val bright = AlbumPalette.surfaceFor(0xFFEEEEEE.toInt(), dimmed = true)
        val dark = AlbumPalette.surfaceFor(0xFF101010.toInt(), dimmed = true)
        assertTrue(
            "bright $bright must be lighter than dark $dark",
            PlayerButtonColors.relativeLuminance(bright) >
                PlayerButtonColors.relativeLuminance(dark),
        )
    }

    @Test
    fun `the page surface keeps the theme colour and takes a hint of the cover`() {
        val themeSurface = 0xFF202020.toInt()
        val redCover = 0xFFFF0000.toInt()
        val page = AlbumPalette.pageSurface(redCover, themeSurface)
        assertTrue(page != themeSurface)
        // Still much closer to the dark theme surface than to pure red.
        assertTrue(PlayerButtonColors.relativeLuminance(page) < 0.2)
        assertTrue(((page shr 16) and 0xFF) > ((page shr 8) and 0xFF))
    }

    @Test
    fun `a near white cover cannot turn the dark page mid grey`() {
        val themeSurface = 0xFF141414.toInt()
        val page = AlbumPalette.pageSurface(0xFFD8D1D1.toInt(), themeSurface)

        assertTrue(
            "the page was ${hex(page)}",
            PlayerButtonColors.relativeLuminance(page) <= 0.02,
        )
        // The pale theme text keeps its contrast on the darkened page.
        assertTrue(PlayerButtonColors.contrastRatio(0xFFE6E1E5.toInt(), page) >= 4.5)
    }

    @Test
    fun `a dark cover and a bright cover both leave the page dark`() {
        val themeSurface = 0xFF1C1B1F.toInt()
        listOf(
            0xFF000000.toInt(),
            0xFFD8D1D1.toInt(),
            0xFFF2F2F2.toInt(),
            0xFFFF0000.toInt(),
        ).forEach { cover ->
            val page = AlbumPalette.pageSurface(cover, themeSurface)
            assertTrue("cover ${hex(cover)} left ${hex(page)}", PlayerButtonColors.relativeLuminance(page) <= 0.05)
        }
    }

    @Test
    fun `a flat cover is not worth a blur`() {
        assertFalse(AlbumPalette.hasDetail(IntArray(100) { black }))
        assertFalse(AlbumPalette.hasDetail(IntArray(100) { 0xFF808080.toInt() }))
    }

    @Test
    fun `a cover with light and dark detail is blurred`() {
        val pixels = IntArray(100) { index -> if (index % 2 == 0) black else white }
        assertTrue(AlbumPalette.hasDetail(pixels))
    }

    @Test
    fun `the scrim over a pale cover keeps the page dark`() {
        listOf(0xFFFFFFFF.toInt(), 0xFFF2F2F2.toInt(), 0xFFFFF3E0.toInt()).forEach { cover ->
            val surface = AlbumPalette.surfaceFor(cover, dimmed = true)
            val luminance = PlayerButtonColors.relativeLuminance(surface)
            assertTrue(
                "cover $cover left a surface of $luminance",
                luminance <= AlbumPalette.MAX_BLUR_SURFACE_LUMINANCE + 0.005,
            )
            // White text passes on the page that the scrim leaves behind.
            assertTrue(
                PlayerButtonColors.contrastRatio(0xFFFFFFFF.toInt(), surface) >= 4.5,
            )
        }
    }

    @Test
    fun `the scrim is never below the old dim`() {
        listOf(0xFF000000.toInt(), 0xFF404040.toInt(), 0xFFFFFFFF.toInt()).forEach { cover ->
            assertTrue(AlbumPalette.scrimAlphaFor(cover) >= AlbumPalette.BLUR_DIM_ALPHA)
        }
    }

    @Test
    fun `the scrim follows the cover brightness from 0 point 75 to 0 point 94`() {
        assertEquals(191, AlbumPalette.scrimAlphaFor(black))

        val mid = 0xFF808080.toInt()
        val expectedMid = Math.round(
            (0.75 + 0.30 * PlayerButtonColors.relativeLuminance(mid)) * 255.0,
        ).toInt()
        assertEquals(expectedMid, AlbumPalette.scrimAlphaFor(mid))

        // White would ask for 0.75 + 0.30 = 1.05; it is capped at 0.94.
        assertEquals(240, AlbumPalette.scrimAlphaFor(white))
        assertEquals(240, AlbumPalette.scrimAlphaFor(0xFFEEEEEE.toInt()))
        assertEquals(
            AlbumPalette.BLUR_MAX_DIM_ALPHA,
            AlbumPalette.scrimAlphaFor(0xFFFFFFFF.toInt()),
        )
        listOf(black, mid, white).forEach { cover ->
            val alpha = AlbumPalette.scrimAlphaFor(cover)
            assertTrue("alpha $alpha out of range for $cover", alpha in 191..240)
        }
    }

    @Test
    fun `the peak of a cover is its lightest sample`() {
        val pixels = intArrayOf(
            0xFF101010.toInt(),
            0xFF2E7D32.toInt(),
            0xFFFFE082.toInt(),
            0xFF404040.toInt(),
        )

        assertEquals(0xFFFFE082.toInt(), AlbumPalette.peakOf(pixels))
    }

    @Test
    fun `a white cover under the scrim still reads with theme text`() {
        val surface = AlbumPalette.surfaceFor(0xFFFFFFFF.toInt(), dimmed = true)
        val page = PlayerPageColors.colorsFor(
            useAdaptive = true,
            swatch = 0xFFFFFFFF.toInt(),
            surface = surface,
            themeText = 0xFFE6E1E5.toInt(),
            themeIcon = 0xFFCAC4D0.toInt(),
            themeAccent = 0xFFD0BCFF.toInt(),
            themeBadgeBackground = 0xFF36343B.toInt(),
            themeBadgeText = 0xFFE6E1E5.toInt(),
            themeBadgeIcon = 0xFFCAC4D0.toInt(),
        )

        assertTrue(page.usedFallback)
        assertTrue(PlayerButtonColors.contrastRatio(page.text, surface) >= 4.5)
    }

    @Test
    fun `a black cover falls back to the theme accent`() {
        val themeAccent = 0xFF7C4DFF.toInt()
        assertEquals(themeAccent, AlbumPalette.pick(listOf(black), themeAccent))
    }

    private fun hex(color: Int): String = String.format("%08X", color)
}
