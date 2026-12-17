package com.music.myusiq.ui.theme

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the colours of the three modes.
 *
 * Light and Dark are the Material light and dark themes, so the app must not
 * set a colour of its own. The phone's own Material colours (its accent
 * included) are applied at start for all three choices, and a chosen palette
 * keeps its own colours.
 */
class ThemeModeTest {

    private val main = "app/src/main/java/com/music/myusiq/ui/MainActivity.kt"

    @Test
    fun `light adds no colour of its own`() {
        assertTrue(colourItems("app/src/main/res/values/themes.xml").isEmpty())
    }

    @Test
    fun `dark adds no colour of its own`() {
        assertTrue(colourItems("app/src/main/res/values-night/themes.xml").isEmpty())
    }

    @Test
    fun `both themes are the Material day and night theme`() {
        assertEquals("Theme.Material3.DayNight.NoActionBar", parent("app/src/main/res/values/themes.xml"))
        assertEquals("Theme.Material3.DayNight.NoActionBar", parent("app/src/main/res/values-night/themes.xml"))
    }

    @Test
    fun `the phone colours are used unless a palette is chosen`() {
        val applier = file("app/src/main/java/com/music/myusiq/ui/ThemeApplier.kt").readText()
        val calls = Regex("DynamicColors\\.applyToActivityIfAvailable").findAll(applier).count()
        assertEquals(1, calls)
        val at = applier.indexOf("DynamicColors.applyToActivityIfAvailable")
        val before = applier.substring(0, at)
        val guard = before.lastIndexOf("if (style == \"system_colors\")")
        assertTrue("the phone colours must stay behind the default palette", guard > 0)
        val mainText = file(main).readText()
        assertTrue(mainText.contains("ThemeApplier.applyPaletteNow(this, cachedStyle, cachedFont)"))
    }

    /** The colour items of the light or the dark Theme_Myusiq, from the real file. */
    private fun colourItems(path: String): List<String> {
        val text = file(path).readText()
        val start = text.indexOf("<style name=\"Theme_Myusiq\"")
        assertTrue("Theme_Myusiq is missing from $path", start >= 0)
        val end = text.indexOf("</style>", start)
        val body = text.substring(start, end)
        return Regex("<item name=\"([^\"]+)\">([^<]+)</item>")
            .findAll(body)
            .map { it.groupValues[1] }
            .filter { it.contains("olor") }
            // The two system bars are transparent, not palette colours.
            .filterNot { it.endsWith("BarColor") }
            .toList()
    }

    private fun parent(path: String): String {
        val text = file(path).readText()
        val start = text.indexOf("<style name=\"Theme_Myusiq\"")
        val line = text.substring(start, text.indexOf(">", start))
        return Regex("parent=\"([^\"]+)\"").find(line)!!.groupValues[1]
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
}
