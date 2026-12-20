package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Theme preview cards, the contrast check and the no-pink rule. */
class ThemePreviewTest {

    @Test
    fun `black on white is the maximum contrast and white on white is one`() {
        assertEquals(21.0, ThemeContrast.ratio(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.01)
        assertEquals(1.0, ThemeContrast.ratio(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt()), 0.01)
    }

    @Test
    fun `the light and dark preview text reaches the body contrast`() {
        listOf(ThemePreviews.LIGHT, ThemePreviews.DARK).forEach { palette ->
            assertTrue(
                "text must reach 4.5 to 1",
                ThemeContrast.meetsBodyText(palette.text, palette.background),
            )
            assertTrue(
                "text on the sample surface must reach 4.5 to 1",
                ThemeContrast.meetsBodyText(palette.text, palette.surface),
            )
        }
    }

    @Test
    fun `neither preview palette has a pink cast`() {
        assertFalse(ThemePreviews.LIGHT.hasPinkCast)
        assertFalse(ThemePreviews.DARK.hasPinkCast)
        assertTrue(ThemeContrast.isPink(0xFFFF80C0.toInt()))
        assertFalse(ThemeContrast.isPink(0xFF1F6FEB.toInt()))
    }

    @Test
    fun `the equalizer button shows the preset when on and the off label when off`() {
        assertEquals("Bass Boost", EqPlayerLabel.text(true, "Bass Boost", "EQ off"))
        assertEquals("EQ off", EqPlayerLabel.text(false, "Bass Boost", "EQ off"))
        assertEquals("EQ off", EqPlayerLabel.text(true, "", "EQ off"))
    }
}
