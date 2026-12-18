package com.music.myusiq.utils

import kotlin.math.abs
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The karaoke sweep takes the album art colour through the same shared
 * function as the play button. The sung words, the not-yet-sung words and the
 * moving highlight each reach their ratio, and the adaptive colours switch
 * clears the sweep at once.
 */
class LyricsSweepColorsTest {

    private val stage = 0xFF17151B.toInt()
    private val themeSung = 0xFFD0BCFF.toInt()
    private val themeUnsung = 0xFFCAC4D0.toInt()

    /** The same thirteen covers as the player page test. */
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

    private fun sweep(cover: Int?, largeText: Boolean = false) = PlayerPageColors.lyricsFor(
        useAdaptive = true,
        swatch = cover,
        surface = stage,
        themeSung = themeSung,
        themeUnsung = themeUnsung,
        largeText = largeText,
    )

    @Test
    fun `the sung words reach 4 point 5 to 1 on every cover`() {
        covers.forEach { cover ->
            val colors = sweep(cover)
            val ratio = PlayerButtonColors.contrastRatio(colors.sung, stage)
            assertTrue("sung ${hex(colors.sung)} for cover ${hex(cover)} gave $ratio", ratio >= 4.49)
        }
    }

    @Test
    fun `the not-yet-sung words reach 4 point 5 to 1 on every cover`() {
        covers.forEach { cover ->
            val colors = sweep(cover)
            val ratio = PlayerButtonColors.contrastRatio(colors.unsung, stage)
            assertTrue("unsung ${hex(colors.unsung)} for cover ${hex(cover)} gave $ratio", ratio >= 4.49)
        }
    }

    @Test
    fun `the moving highlight reaches 3 to 1 on every cover`() {
        covers.forEach { cover ->
            val colors = sweep(cover)
            val ratio = PlayerButtonColors.contrastRatio(colors.highlight, stage)
            assertTrue(
                "highlight ${hex(colors.highlight)} for cover ${hex(cover)} gave $ratio",
                ratio >= 2.99,
            )
        }
    }

    @Test
    fun `large words reach 3 to 1 on every cover`() {
        covers.forEach { cover ->
            val colors = sweep(cover, largeText = true)
            listOf(colors.sung, colors.unsung, colors.highlight).forEach { ink ->
                val ratio = PlayerButtonColors.contrastRatio(ink, stage)
                assertTrue("ink ${hex(ink)} for cover ${hex(cover)} gave $ratio", ratio >= 2.99)
            }
        }
    }

    @Test
    fun `a strong cover gives the sweep its hue`() {
        listOf(0xFFFF0000.toInt(), 0xFF1E88E5.toInt(), 0xFF00A651.toInt()).forEach { cover ->
            val colors = sweep(cover)
            assertTrue("cover ${hex(cover)} must tint the sweep", colors.tinted)
            assertTrue(
                "the sung word keeps the hue of ${hex(cover)}",
                hueGap(cover, colors.sung) <= 20f,
            )
        }
    }

    @Test
    fun `the sung word is not the same as the rest of the line`() {
        val colors = sweep(0xFFFF0000.toInt())

        assertNotEquals(colors.sung, colors.unsung)
    }

    @Test
    fun `a grey cover falls back to the theme colours`() {
        val colors = sweep(0xFF808080.toInt())

        assertTrue(colors.usedFallback)
        assertEquals(themeSung, colors.sung)
        assertEquals(themeUnsung, colors.unsung)
    }

    @Test
    fun `no cover keeps the sweep on the theme colours`() {
        val colors = sweep(null)

        assertTrue(colors.usedFallback)
        assertEquals(themeSung, colors.sung)
    }

    @Test
    fun `with the adaptive colours off readable theme ink is kept`() {
        covers.forEach { cover ->
            val colors = PlayerPageColors.lyricsFor(
                useAdaptive = false,
                swatch = cover,
                surface = stage,
                themeSung = themeSung,
                themeUnsung = themeUnsung,
            )
            assertEquals("cover ${hex(cover)} must clear the sung tint", themeSung, colors.sung)
            assertEquals(themeUnsung, colors.unsung)
            assertEquals(themeSung, colors.highlight)
            assertFalse(colors.tinted)
            assertTrue(PlayerButtonColors.contrastRatio(colors.unsung, stage) >= 4.5)
        }
    }

    @Test
    fun `with the adaptive colours off light theme lyrics become light on a dark stage`() {
        val lightSung = 0xFF1C1B1F.toInt()
        val lightUnsung = 0xFF49454F.toInt()
        val colors = PlayerPageColors.lyricsFor(
            useAdaptive = false,
            swatch = 0xFFFF0000.toInt(),
            surface = stage,
            themeSung = lightSung,
            themeUnsung = lightUnsung,
        )
        assertFalse(colors.tinted)
        assertTrue(
            "unsung dark ink on dark stage gave ${PlayerButtonColors.contrastRatio(colors.unsung, stage)}",
            PlayerButtonColors.contrastRatio(colors.unsung, stage) >= 4.5,
        )
    }

    @Test
    fun `the lyric overlay pill ink reaches seven to one on every cover`() {
        val pill = 0xFF17151B.toInt()
        covers.forEach { cover ->
            val ink = PlayerPageColors.readable(cover, pill, 7.0, 0xFFFFFFFF.toInt())
            val ratio = PlayerButtonColors.contrastRatio(ink, pill)
            assertTrue("ink ${hex(ink)} for cover ${hex(cover)} gave $ratio", ratio >= 7.0)
        }
    }

    @Test
    fun `the sweep colours are opaque`() {
        covers.forEach { cover ->
            val colors = sweep(cover)
            listOf(colors.sung, colors.unsung, colors.highlight).forEach { ink ->
                assertEquals(0xFF, (ink ushr 24) and 0xFF)
            }
        }
    }

    private fun hueGap(a: Int, b: Int): Float = min(
        abs(PlayerButtonColors.hue(a) - PlayerButtonColors.hue(b)),
        360f - abs(PlayerButtonColors.hue(a) - PlayerButtonColors.hue(b)),
    )

    private fun hex(color: Int): String = String.format("%08X", color)
}
