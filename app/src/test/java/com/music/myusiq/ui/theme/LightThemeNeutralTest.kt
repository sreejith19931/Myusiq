package com.music.myusiq.ui.theme

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the light theme against a colour cast on large surfaces.
 *
 * The app once took its colours from the wallpaper (Material You) and its own
 * light scheme carried the Material 3 purple tint, so a pink wallpaper turned
 * the page and the cards pink. These checks read the real theme file, so a
 * tinted surface value fails the build.
 */
class LightThemeNeutralTest {

    /** A colour channel difference of a few points is not visible; more is a tint. */
    private val allowedSpread = 6

    @Test
    fun `every light surface is neutral grey or white`() {
        val items = lightThemeItems()

        val surfaces = listOf(
            "colorSurface",
            "android:colorBackground",
            "colorSurfaceVariant",
            "colorSurfaceContainer",
            "colorSurfaceContainerLow",
            "colorSurfaceContainerHigh",
            "colorSurfaceContainerHighest",
            "colorSecondaryContainer",
            "colorTertiaryContainer",
        )

        surfaces.forEach { name ->
            val rgb = rgbOf(items[name] ?: error("$name is missing from Theme_Myusiq"))
            val spread = rgb.max() - rgb.min()
            assertTrue(
                "$name = ${items[name]} spreads $spread points between channels; a surface must be neutral",
                spread <= allowedSpread,
            )
            assertTrue(
                "$name = ${items[name]} is not a light surface",
                rgb.all { it >= 225 },
            )
        }
    }

    @Test
    fun `text keeps full contrast on the light surfaces`() {
        val items = lightThemeItems()

        listOf("colorOnSurface", "colorOnBackground", "colorOnSurfaceVariant").forEach { name ->
            val rgb = rgbOf(items[name] ?: error("$name is missing from Theme_Myusiq"))
            assertTrue(
                "$name = ${items[name]} is too light to read on a white page",
                rgb.all { it <= 90 },
            )
        }
    }

    @Test
    fun `the accent is not used for the page background`() {
        val items = lightThemeItems()
        val background = rgbOf(items["android:colorBackground"] ?: error("background missing"))
        val surface = rgbOf(items["colorSurface"] ?: error("surface missing"))

        assertTrue("the page must be white or near-white", background.all { it >= 245 })
        assertTrue("the page must be white or near-white", surface.all { it >= 245 })
    }

    @Test
    fun `the app does not take its colours from the wallpaper`() {
        val source = projectFile("src/main/java/com/music/myusiq/ui/ThemeSettingsManager.kt")
        assertTrue("ThemeSettingsManager.kt is missing", source.exists())

        val text = source.readText()
        assertTrue(
            "DynamicColors must not be applied: the wallpaper would tint the light theme",
            !text.contains("DynamicColors.applyToActivityIfAvailable"),
        )
    }

    /** The items of the light Theme_Myusiq, read from the real resource file. */
    private fun lightThemeItems(): Map<String, String> {
        val file = projectFile("src/main/res/values/themes.xml")
        assertTrue("values/themes.xml is missing", file.exists())

        val text = file.readText()
        val start = text.indexOf("<style name=\"Theme_Myusiq\"")
        assertTrue("Theme_Myusiq is missing from values/themes.xml", start >= 0)
        val end = text.indexOf("</style>", start)
        val block = text.substring(start, end)

        return Regex("<item name=\"([^\"]+)\">([^<]+)</item>")
            .findAll(block)
            .associate { it.groupValues[1] to it.groupValues[2].trim() }
    }

    /** "#RRGGBB", "#AARRGGBB" or "@color/white". */
    private fun rgbOf(raw: String): List<Int> {
        val named = mapOf(
            "@color/white" to 0xFFFFFFFF,
            "@color/black" to 0xFF000000,
        )
        val value = named[raw] ?: run {
            val hex = raw.removePrefix("#")
            val argb = hex.toLong(16)
            if (hex.length == 6) 0xFF000000L or argb else argb
        }
        return listOf(
            ((value shr 16) and 0xFF).toInt(),
            ((value shr 8) and 0xFF).toInt(),
            (value and 0xFF).toInt(),
        )
    }

    /** Unit tests run from the module folder, but accept the repo root too. */
    private fun projectFile(relative: String): File {
        val direct = File(relative)
        return if (direct.exists()) direct else File("app/$relative")
    }
}
