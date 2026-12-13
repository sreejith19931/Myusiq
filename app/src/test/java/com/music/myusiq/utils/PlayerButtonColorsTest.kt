package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerButtonColorsTest {

    private val darkSurface = 0xFF101418.toInt()
    private val lightSurface = 0xFFF7F7FA.toInt()
    private val fallback = 0xFF6750A4.toInt()

    @Test
    fun `a bright cover colour is used on a dark surface`() {
        val icon = PlayerButtonColors.iconOn(0xFFFFE082.toInt(), darkSurface, fallback)

        assertEquals(0xFFFFE082.toInt(), icon)
    }

    @Test
    fun `a deep cover colour is used on a light surface`() {
        val icon = PlayerButtonColors.iconOn(0xFF1B2A4A.toInt(), lightSurface, fallback)

        assertEquals(0xFF1B2A4A.toInt(), icon)
    }

    @Test
    fun `a colour too close to the surface keeps the theme tint`() {
        val icon = PlayerButtonColors.iconOn(0xFF15181C.toInt(), darkSurface, fallback)

        assertEquals(fallback, icon)
    }

    @Test
    fun `a grey cover keeps the theme tint`() {
        val icon = PlayerButtonColors.iconOn(0xFF808080.toInt(), darkSurface, fallback)

        assertEquals(fallback, icon)
    }

    @Test
    fun `no cover keeps the theme tint`() {
        assertEquals(fallback, PlayerButtonColors.iconOn(null, darkSurface, fallback))
    }

    @Test
    fun `a see-through swatch keeps the theme tint`() {
        val icon = PlayerButtonColors.iconOn(0x80FF0000.toInt(), darkSurface, fallback)

        assertEquals(fallback, icon)
    }

    @Test
    fun `with the adaptive colours off every button keeps the theme tint`() {
        val themeTint = 0xFF6750A4.toInt()
        val covers = listOf(
            null, 0xFFFFE082.toInt(), 0xFF1B2A4A.toInt(),
            0xFF00C853.toInt(), 0xFFFF0000.toInt(), 0xFF808080.toInt(),
        )
        val surfaces = listOf(darkSurface, lightSurface, 0xFF000000.toInt())
        covers.forEach { cover ->
            surfaces.forEach { surface ->
                val icon = PlayerButtonColors.iconFor(false, cover, surface, themeTint)
                assertEquals("cover ${cover?.toUInt()?.toString(16)} on $surface", themeTint, icon)
            }
        }
    }

    @Test
    fun `with the adaptive colours on the cover colour is used`() {
        val icon = PlayerButtonColors.iconFor(true, 0xFFFFE082.toInt(), darkSurface, fallback)

        assertEquals(0xFFFFE082.toInt(), icon)
    }

    @Test
    fun `the content colour is always the higher contrast one`() {
        val samples = listOf(
            0xFFFFE082.toInt(), 0xFF1B2A4A.toInt(), 0xFF7B1FA2.toInt(),
            0xFF00C853.toInt(), 0xFF37474F.toInt(), 0xFFFF0000.toInt(),
        )
        samples.forEach { background ->
            val content = PlayerButtonColors.contentOn(background)
            val black = PlayerButtonColors.contrastRatio(background, 0xFF000000.toInt())
            val white = PlayerButtonColors.contrastRatio(background, 0xFFFFFFFF.toInt())
            val chosen = PlayerButtonColors.contrastRatio(background, content)
            assertTrue("content on ${background.toUInt().toString(16)}", chosen >= maxOf(black, white) - 0.0001)
        }
    }
}
