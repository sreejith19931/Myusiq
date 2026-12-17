package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The palette swatches must be readable, including Yellow and the dark ones. */
class PaletteSwatchTest {

    private val yellow = 0xFFFDD835.toInt()
    private val midnight = 0xFF0F172A.toInt()
    private val red = 0xFFE53935.toInt()

    @Test
    fun `the yellow swatch takes a black label`() {
        assertEquals(0xFF000000.toInt(), PaletteSwatch.labelInk(yellow))
        assertTrue(PaletteSwatch.isReadable(yellow))
    }

    @Test
    fun `a dark swatch takes a white label`() {
        assertEquals(0xFFFFFFFF.toInt(), PaletteSwatch.labelInk(midnight))
        assertTrue(PaletteSwatch.isReadable(midnight))
    }

    @Test
    fun `every palette accent keeps its label above 4 point 5 to 1`() {
        val accents = listOf(
            0xFFE53935, 0xFFFB8C00, 0xFFFDD835, 0xFF43A047,
            0xFF1E88E5, 0xFF3949AB, 0xFF8E24AA,
            0xFF38BDF8, 0xFF818CF8, 0xFF34D399, 0xFFFACC15, 0xFFA78BFA,
        ).map { it.toInt() }
        accents.forEach { accent ->
            assertTrue(
                "accent ${Integer.toHexString(accent)} was unreadable",
                PaletteSwatch.labelContrast(accent) >= 4.5,
            )
        }
    }

    @Test
    fun `the label ink follows the swatch and not a fixed colour`() {
        assertTrue(PaletteSwatch.labelInk(yellow) != PaletteSwatch.labelInk(midnight))
        assertEquals(0xFF000000.toInt(), PaletteSwatch.labelInk(red))
    }

    @Test
    fun `the system swatch takes the phone accent when there is one`() {
        assertEquals(0xFF006A6A.toInt(), PaletteSwatch.accentOf(0xFF006A6A.toInt(), midnight))
    }

    @Test
    fun `the system swatch falls back when the phone has no accent`() {
        assertEquals(midnight, PaletteSwatch.accentOf(null, midnight))
    }
}
