package com.music.myusiq.widget

import com.music.myusiq.service.WidgetStyle
import com.music.myusiq.utils.PlayerButtonColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Both widget looks must follow the phone theme, and every ink must read on the
 * panel it sits on.
 *
 * The phone test found a white shuffle icon on a light panel, and a widget that
 * kept the dark panel after a switch to light. These rules are checked here
 * without a phone.
 */
class WidgetStyleTest {

    private val themes = listOf(false, true)

    private fun ratio(a: Int, b: Int) = PlayerButtonColors.contrastRatio(a, b)

    @Test
    fun `the two themes take different panels and different inks`() {
        assertNotEquals(WidgetStyle.panel(false), WidgetStyle.panel(true))
        themes.forEach { night ->
            assertNotEquals(WidgetStyle.title(night), WidgetStyle.artist(night))
        }
        assertNotEquals(WidgetStyle.panel(false), WidgetStyle.panel(true))
        // The light panel is light and the dark panel is dark.
        assertTrue(
            "light panel must be light",
            PlayerButtonColors.relativeLuminance(WidgetStyle.panel(false)) > 0.5,
        )
        assertTrue(
            "dark panel must be dark",
            PlayerButtonColors.relativeLuminance(WidgetStyle.panel(true)) < 0.1,
        )
    }

    @Test
    fun `text reaches four and a half to one on both panels`() {
        themes.forEach { night ->
            val panel = WidgetStyle.panel(night)
            assertTrue(
                "title on panel (night=$night)",
                ratio(WidgetStyle.title(night), panel) >= 4.5,
            )
            assertTrue(
                "artist on panel (night=$night)",
                ratio(WidgetStyle.artist(night), panel) >= 4.5,
            )
        }
    }

    @Test
    fun `icons reach three to one on both panels`() {
        themes.forEach { night ->
            assertTrue(
                "icon on panel (night=$night)",
                ratio(WidgetStyle.icon(night), WidgetStyle.panel(night)) >= 3.0,
            )
            assertTrue(
                "progress fill on panel (night=$night)",
                ratio(WidgetStyle.fill(night), WidgetStyle.panel(night)) >= 3.0,
            )
        }
    }

    @Test
    fun `an idle shuffle takes the same ink as its neighbours`() {
        themes.forEach { night ->
            assertEquals(WidgetStyle.icon(night), WidgetStyle.shuffle(false, night))
        }
    }

    @Test
    fun `an active shuffle reads in the light theme too`() {
        themes.forEach { night ->
            val colour = WidgetStyle.shuffle(true, night)
            assertNotEquals(WidgetStyle.icon(night), colour)
            assertTrue(
                "active shuffle on panel (night=$night): ${ratio(colour, WidgetStyle.panel(night))}",
                ratio(colour, WidgetStyle.panel(night)) >= 3.0,
            )
        }
        // The dark amber stays the mark of an active shuffle in the dark look.
        assertEquals(WidgetStyle.SHUFFLE_ON_DARK, WidgetStyle.shuffle(true, true))
    }

    @Test
    fun `no fixed white is left in the light look`() {
        val white = 0xFFFFFFFF.toInt()
        assertNotEquals(white, WidgetStyle.icon(false))
        assertNotEquals(white, WidgetStyle.shuffle(false, false))
        assertNotEquals(white, WidgetStyle.title(false))
    }
}
