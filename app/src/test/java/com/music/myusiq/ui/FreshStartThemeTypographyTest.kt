package com.music.myusiq.ui

import com.music.myusiq.testutil.FakePrefsContext
import com.music.myusiq.utils.MyusiqPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Fresh-install checks for the first setup page and the first app frame:
 * System theme and System colours must apply before any choice is made, and
 * the default typography must be applied without a settings toggle.
 */
class FreshStartThemeTypographyTest {

    @Test
    fun `fresh install cache defaults follow system theme, system colours and custom font`() {
        val ctx = FakePrefsContext().context
        assertEquals("system", MyusiqPrefs.cachedThemeMode(ctx))
        assertEquals("system_colors", MyusiqPrefs.cachedColorStyle(ctx))
        assertTrue(MyusiqPrefs.cachedUseCustomFont(ctx))
    }

    @Test
    fun `blank legacy cache values fall back to system theme and system colours`() {
        val fake = FakePrefsContext()
        val store = fake.store()
        store.values[MyusiqPrefs.KEY_CACHED_THEME_MODE] = ""
        store.values[MyusiqPrefs.KEY_CACHED_COLOR_STYLE] = ""
        assertEquals("system", MyusiqPrefs.cachedThemeMode(fake.context))
        assertEquals("system_colors", MyusiqPrefs.cachedColorStyle(fake.context))
    }

    @Test
    fun `setup applies phone colours and typography before the first layout`() {
        val setup = source("app/src/main/java/com/music/myusiq/ui/SetupActivity.kt")
        val dynamic = setup.indexOf("DynamicColors.applyToActivityIfAvailable(this)")
        val content = setup.indexOf("setContentView")
        val typography = setup.indexOf("themeSettingsManager.applyTypography(this, cachedFont)", dynamic)
        assertTrue("setup must apply DynamicColors", dynamic > 0)
        assertTrue("setup must apply typography after DynamicColors", typography > dynamic)
        assertTrue("setup must apply colours and typography before setContentView", content > typography)
        assertTrue(setup.contains("themeSettingsManager.applyThemeMode(chosenThemeMode)"))
        assertTrue(setup.contains("themeSettingsManager.applyColorStyle(this, chosenPalette)"))
    }

    @Test
    fun `main applies phone colours and typography before the first layout`() {
        val main = source("app/src/main/java/com/music/myusiq/ui/MainActivity.kt")
        val applier = source("app/src/main/java/com/music/myusiq/ui/ThemeApplier.kt")
        val superAt = main.indexOf("super.onCreate(savedInstanceState)")
        val palette = main.indexOf("ThemeApplier.applyPaletteNow(this, cachedStyle, cachedFont)")
        val content = main.indexOf("setContentView(R.layout.activity_main)")
        assertTrue("main must apply the final theme after super.onCreate", superAt > 0 && palette > superAt)
        assertTrue("main must apply colours and typography before setContentView", content > palette)
        val dynamic = applier.indexOf("DynamicColors.applyToActivityIfAvailable(activity)")
        val style = applier.indexOf("manager.applyColorStyle(activity, style)")
        val typography = applier.indexOf("manager.applyTypography(activity, useCustomFont)", dynamic)
        assertTrue("theme apply must apply DynamicColors", dynamic > style)
        assertTrue("theme apply must apply typography after DynamicColors", typography > dynamic)
    }

    @Test
    fun `typography saves update the cache and the app start syncs all theme caches`() {
        val manager = source("app/src/main/java/com/music/myusiq/ui/ThemeSettingsManager.kt")
        val saveFont = manager.substring(manager.indexOf("suspend fun saveUseCustomFont"))
        assertTrue(saveFont.contains("setCachedUseCustomFont"))
        assertTrue(manager.contains("?: true"))
        assertTrue(manager.contains("?: \"system_colors\""))
        val app = source("app/src/main/java/com/music/myusiq/MainApplication.kt")
        assertTrue(app.contains("themeSettingsManager.colorStyleFlow"))
        assertTrue(app.contains("themeSettingsManager.useCustomFontFlow"))
        assertTrue(app.contains("setCachedUseCustomFont"))
    }

    @Test
    fun `restore applies restored typography and syncs the saved theme values`() {
        val setup = source("app/src/main/java/com/music/myusiq/ui/SetupActivity.kt")
        val restore = setup.substring(setup.indexOf("if (result is BackupManager.RestoreResult.Success)"))
        assertTrue(restore.contains("cachedUseCustomFont"))
        assertTrue(restore.contains("applyTypography"))
        val backup = source("app/src/main/java/com/music/myusiq/utils/BackupManager.kt")
        assertTrue(backup.contains("saveUseCustomFont"))
        assertTrue(backup.contains("saveColorStyle"))
        assertTrue(backup.contains("saveThemeMode"))
        val finish = setup.substring(setup.indexOf("private fun finishSetup()"))
        assertTrue(finish.contains("saveUseCustomFont(cachedFont)"))
    }

    private fun source(path: String): String {
        val f = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
        return f.readText()
    }
}
