package com.music.myusiq.service

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Theme rules and source contracts for the light/dark widget fix (R15, I8). */
class WidgetThemeTest {

    @Test
    fun `light mode resolves the light palette even on a dark phone`() {
        val palette = WidgetTheme.resolve("light", "system_colors", systemNight = true)
        assertFalse(palette.isNight)
        assertEquals("light", palette.surfaceKey)
        assertEquals(0xFFF3F3F3.toInt(), palette.surface)
        assertEquals(0xFF1C1B1F.toInt(), palette.onSurface)
        assertEquals(0xFF6750A4.toInt(), palette.accent)
    }

    @Test
    fun `dark mode resolves the dark palette even on a light phone`() {
        val palette = WidgetTheme.resolve("dark", "system_colors", systemNight = false)
        assertTrue(palette.isNight)
        assertEquals("dark", palette.surfaceKey)
        assertEquals(0xFF1C1B1F.toInt(), palette.surface)
        assertEquals(0xFFE6E1E5.toInt(), palette.onSurface)
        assertEquals(0xFFD0BCFF.toInt(), palette.accent)
    }

    @Test
    fun `system mode follows the phone`() {
        assertTrue(WidgetTheme.resolve("system", null, systemNight = true).isNight)
        assertFalse(WidgetTheme.resolve("system", null, systemNight = false).isNight)
        assertTrue(WidgetTheme.resolve(null, null, systemNight = true).isNight)
    }

    @Test
    fun `a custom palette keeps its own dark surface and accent`() {
        val midnight = WidgetTheme.resolve("light", "palette_midnight", systemNight = false)
        assertTrue("a dark custom palette stays dark", midnight.isNight)
        assertEquals("midnight", midnight.surfaceKey)
        assertEquals(0xFF0F172A.toInt(), midnight.surface)
        assertEquals(0xFF38BDF8.toInt(), midnight.accent)
        assertNotEquals(WidgetTheme.accentFor("system_colors", false), midnight.accent)
    }

    @Test
    fun `the glass widget has a light form with dark text and icons`() {
        val light = WidgetTheme.glassColors(WidgetTheme.resolve("light", "system_colors", true))
        assertFalse(light.isNight)
        assertEquals(0xFF1C1B1F.toInt(), light.textPrimary)
        assertEquals(0xFF49454F.toInt(), light.textSecondary)
        assertEquals(0xFF1C1B1F.toInt(), light.icon)

        val dark = WidgetTheme.glassColors(WidgetTheme.resolve("dark", "system_colors", false))
        assertTrue(dark.isNight)
        assertEquals(0xFFFFFFFF.toInt(), dark.textPrimary)
        assertEquals(0xFFFFFFFF.toInt(), dark.icon)
    }

    @Test
    fun `inactive shuffle uses the theme icon, active shuffle uses the highlight`() {
        val light = WidgetTheme.resolve("light", "system_colors", true)
        assertEquals(0xFF1C1B1F.toInt(), WidgetTheme.shuffleColor(light, isGlass = true, shuffleOn = false))
        assertEquals(WidgetPalette.SHUFFLE_ON, WidgetTheme.shuffleColor(light, isGlass = true, shuffleOn = true))
        assertEquals(0xFF6750A4.toInt(), WidgetTheme.shuffleColor(light, isGlass = false, shuffleOn = false))
        assertNotEquals(0xFFFFFFFF.toInt(), WidgetTheme.shuffleColor(light, isGlass = false, shuffleOn = false))
    }

    @Test
    fun `the solid provider has no hardcoded white shuffle fallback`() {
        val source = file("app/src/main/java/com/music/myusiq/service/MyusiqSolidWidgetProvider.kt").readText()
        val glass = file("app/src/main/java/com/music/myusiq/service/MyusiqWidgetProvider.kt").readText()
        assertFalse("white shuffle fallback came back", source.contains("0xFFFFFFFF"))
        assertFalse("white shuffle fallback came back", glass.contains("0xFFFFFFFF"))
        assertTrue(source.contains("WidgetRendering.applyTheme"))
        assertTrue(glass.contains("WidgetRendering.applyTheme"))
    }

    @Test
    fun `the empty title comes from a string resource`() {
        val source = file("app/src/main/java/com/music/myusiq/service/MyusiqWidgetProvider.kt").readText()
        val solid = file("app/src/main/java/com/music/myusiq/service/MyusiqSolidWidgetProvider.kt").readText()
        assertFalse("hardcoded empty title came back", source.contains("\"No song playing\""))
        assertFalse("hardcoded empty title came back", solid.contains("\"No song playing\""))
        assertTrue(source.contains("R.string.widget_no_song_playing"))
        assertTrue(solid.contains("R.string.widget_no_song_playing"))
        assertTrue(file("app/src/main/res/values/strings_widgets.xml").readText().contains("widget_no_song_playing"))
    }

    @Test
    fun `both providers repaint all instances when the theme changes`() {
        val glass = file("app/src/main/java/com/music/myusiq/service/MyusiqWidgetProvider.kt").readText()
        val solid = file("app/src/main/java/com/music/myusiq/service/MyusiqSolidWidgetProvider.kt").readText()
        assertTrue(glass.contains("fun refreshAllWidgets"))
        assertTrue(solid.contains("fun refreshAllWidgets"))
        assertTrue(glass.contains("WidgetRendering.loadState"))
        assertTrue(solid.contains("WidgetRendering.loadState"))

        val settings = file("app/src/main/java/com/music/myusiq/ui/ThemeSettingsManager.kt").readText()
        assertTrue(settings.contains("refreshWidgets()"))
        assertTrue(settings.contains("MyusiqWidgetProvider.refreshAllWidgets"))
        assertTrue(settings.contains("MyusiqSolidWidgetProvider.refreshAllWidgets"))
        val saveMode = settings.indexOf("suspend fun saveThemeMode")
        val saveStyle = settings.indexOf("suspend fun saveColorStyle")
        val firstRefresh = settings.indexOf("refreshWidgets()")
        assertTrue("theme mode save must repaint widgets", firstRefresh > saveMode && firstRefresh < saveStyle)
        val secondRefresh = settings.indexOf("refreshWidgets()", firstRefresh + 1)
        assertTrue("color style save must repaint widgets", secondRefresh > saveStyle)
    }

    @Test
    fun `light widget layouts keep the same views and geometry as the dark ones`() {
        val pairs = listOf(
            "layout_widget_standard" to "layout_widget_standard_light",
            "layout_widget_expanded" to "layout_widget_expanded_light",
            "layout_widget_solid" to "layout_widget_solid_light",
            "layout_widget_solid_expanded" to "layout_widget_solid_expanded_light",
        )
        val idRegex = Regex("@\\+id/([A-Za-z0-9_]+)")
        val sizeRegex = Regex("android:layout_(width|height|margin[A-Za-z]*)=\"([^\"]+)\"")
        for ((dark, light) in pairs) {
            val darkText = file("app/src/main/res/layout/$dark.xml").readText()
            val lightText = file("app/src/main/res/layout/$light.xml").readText()
            assertEquals(
                "view ids must match in $light",
                idRegex.findAll(darkText).map { it.groupValues[1] }.toList(),
                idRegex.findAll(lightText).map { it.groupValues[1] }.toList(),
            )
            assertEquals(
                "sizes and margins must match in $light",
                sizeRegex.findAll(darkText).map { it.value }.toList(),
                sizeRegex.findAll(lightText).map { it.value }.toList(),
            )
        }
        assertTrue(file("app/src/main/res/layout/layout_widget_standard_light.xml").readText().contains("widget_glass_light"))
        assertTrue(file("app/src/main/res/layout/layout_widget_solid_light.xml").readText().contains("widget_solid_bg_light"))
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
}
