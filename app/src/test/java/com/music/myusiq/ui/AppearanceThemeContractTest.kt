package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Appearance screen must follow the palette that is applied, and its title
 * must live in a string resource. These checks read the real files, so a
 * hard-coded purple or a literal English title fails the build again.
 */
class AppearanceThemeContractTest {

    @Test
    fun `the bottom bar follows the palette`() {
        val selector = file("app/src/main/res/color/selector_nav_item_tint.xml").readText()
        assertFalse("the fixed purple is back", selector.contains("md_theme_default_primary"))
        assertFalse("the light-only label colour is back", selector.contains("palette_on_surface_variant_light"))
        assertTrue(selector.contains("?attr/colorPrimary"))
        assertTrue(selector.contains("?attr/colorOnSurfaceVariant"))
    }

    @Test
    fun `the selected swatch border follows the palette`() {
        val appearance = file("app/src/main/java/com/music/myusiq/ui/AppearanceSettingsFragment.kt").readText()
        val setup = file("app/src/main/java/com/music/myusiq/ui/SetupPersonalizeFragment.kt").readText()
        assertFalse("Appearance still uses a grey border", appearance.contains("darker_gray"))
        assertFalse("Setup still uses a grey border", setup.contains("darker_gray"))
    }

    @Test
    fun `the Appearance title comes from a string`() {
        assertTrue(
            file("app/src/main/res/values/strings.xml").readText().contains("name=\"appearance_title\""),
        )
        listOf(
            "app/src/main/res/layout/fragment_settings.xml",
            "app/src/main/res/layout-land/fragment_settings.xml",
            "app/src/main/res/navigation/nav_graph.xml",
            "app/src/main/java/com/music/myusiq/ui/AppearanceSettingsFragment.kt",
        ).forEach { path ->
            assertFalse("$path still holds the literal title", file(path).readText().contains("Look &amp; Feel"))
            assertFalse("$path still holds the literal title", file(path).readText().contains("\"Look & Feel\""))
        }
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
}
