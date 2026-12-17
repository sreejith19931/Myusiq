package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The first-run setup screen must use the same theme colours as the rest of
 * the app: the phone's Material colours for System colours, the chosen palette
 * otherwise, and Light/Dark/System from the phone setting. No fixed purple.
 */
class SetupThemeContractTest {

    private val setupActivity = file("app/src/main/java/com/music/myusiq/ui/SetupActivity.kt").readText()
    private val personalize =
        file("app/src/main/java/com/music/myusiq/ui/SetupPersonalizeFragment.kt").readText()

    @Test
    fun `setup applies the phone colours for the default palette`() {
        val at = setupActivity.indexOf("DynamicColors.applyToActivityIfAvailable(this)")
        assertTrue("SetupActivity must apply DynamicColors", at > 0)
        val before = setupActivity.substring(0, at)
        assertTrue(
            "phone colours must stay behind the default palette",
            before.contains("if (chosenPalette == \"system_colors\")"),
        )
        assertTrue(
            "colours must be applied before the layout is inflated",
            setupActivity.indexOf("setContentView") > at,
        )
    }

    @Test
    fun `setup follows the phone light dark and system setting`() {
        assertTrue(setupActivity.contains("themeSettingsManager.applyThemeMode(chosenThemeMode)"))
        assertTrue(setupActivity.contains("themeSettingsManager.applyColorStyle(this, chosenPalette)"))
        assertTrue(personalize.contains("MODE_NIGHT_FOLLOW_SYSTEM"))
        assertTrue(personalize.contains("MODE_NIGHT_NO"))
        assertTrue(personalize.contains("MODE_NIGHT_YES"))
        assertTrue(setupActivity.contains("applyThemeMode(theme)"))
    }

    @Test
    fun `setup has no fixed purple swatch or dark label box`() {
        assertFalse("fixed purple is back", personalize.contains("md_theme_default_primary"))
        assertFalse("fixed light-blue surface is back", personalize.contains("surface_blue"))
        assertTrue(personalize.contains("DynamicColors.wrapContextIfAvailable"))
        assertTrue(personalize.contains("PaletteSwatch.accentOf"))
        assertTrue(personalize.contains("android.R.attr.colorBackground"))

        val item = file("app/src/main/res/layout/item_palette_option.xml").readText()
        assertFalse("hard-coded dark label background is back", item.contains("#1E293B"))
        assertTrue(item.contains("?attr/colorSurfaceContainerHigh"))
        assertTrue(item.contains("?attr/colorOnSurface"))
    }

    @Test
    fun `setup layouts take their colours from the theme`() {
        val fixedPurple = Regex("#6750A4", RegexOption.IGNORE_CASE)
        listOf(
            "activity_setup.xml",
            "fragment_setup_welcome.xml",
            "fragment_setup_permission.xml",
            "fragment_setup_folders.xml",
            "fragment_setup_personalize.xml",
        ).forEach { name ->
            val text = file("app/src/main/res/layout/$name").readText()
            assertFalse("$name has the fixed purple", fixedPurple.containsMatchIn(text))
            assertFalse("$name has md_theme_default_primary", text.contains("md_theme_default_primary"))
            assertFalse("$name has surface_blue", text.contains("surface_blue"))
        }
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
}
