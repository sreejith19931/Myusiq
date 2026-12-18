package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression checks for the 2.0.7 POCO test fixes: sheet status bar icons,
 * landscape Sleep Timer, CRLF test checkout, lyric pill contrast, readable
 * disabled equalizer controls, Sleep Timer feedback, restore preview and
 * feedback, backup panel and the skip-tips option.
 */
class Poco207FixesContractTest {

    private fun file(path: String): File {
        val candidates = listOf(File(path), File("../$path"))
        return candidates.firstOrNull { it.exists() } ?: error("Missing file: $path")
    }

    private fun read(path: String): String = file(path).readText().replace("\r\n", "\n")

    @Test
    fun `sheet status bar icons follow the page or player behind the sheet`() {
        val applier = read("app/src/main/java/com/music/myusiq/ui/ThemeApplier.kt")
        assertTrue(applier.contains("fun applySystemBarIcons(\n        window: Window?,\n        statusBarSurfaceColor: Int,\n        navigationBarSurfaceColor: Int,\n    )"))
        assertTrue(applier.contains("SystemBarIcons.needsDarkIcons(statusBarSurfaceColor)"))
        assertTrue(applier.contains("SystemBarIcons.needsDarkIcons(navigationBarSurfaceColor)"))
        assertTrue(applier.contains("activity.barSurfaceColor()"))
        assertTrue(applier.contains("applySystemBarIcons(window, statusSurface, sheetColor)"))
        val main = read("app/src/main/java/com/music/myusiq/ui/MainActivity.kt")
        assertTrue(main.contains("fun barSurfaceColor(): Int"))
        // Every bottom sheet must use the shared themed base class.
        listOf(
            "SleepTimerBottomSheet.kt",
            "LyricEditorBottomSheet.kt",
            "TrackInfoBottomSheet.kt",
            "JanitorReviewBottomSheet.kt",
            "VisualizerStudioBottomSheet.kt",
        ).forEach { name ->
            val source = read("app/src/main/java/com/music/myusiq/ui/components/$name")
            assertTrue("$name must use ThemedBottomSheetDialogFragment", source.contains("ThemedBottomSheetDialogFragment"))
        }
        val base = read("app/src/main/java/com/music/myusiq/ui/components/ThemedBottomSheetDialogFragment.kt")
        assertTrue(base.contains("ThemeApplier.applySheetWindowTheme(it, this)"))
    }

    @Test
    fun `sleep timer sheet scrolls and expands in landscape`() {
        val layout = read("app/src/main/res/layout/dialog_sleep_timer.xml")
        assertTrue(layout.trimStart().startsWith("<?xml"))
        assertTrue("sleep timer must scroll", layout.contains("<ScrollView"))
        assertTrue(layout.contains("android:fillViewport=\"true\""))
        assertTrue(layout.contains("@+id/tvSleepTimerCountdown"))
        listOf("btnStopAfterTrack", "btnStopAfterQueue", "btnTurnOffTimer").forEach { id ->
            assertTrue("missing $id", layout.contains("@+id/$id"))
        }
        val sheet = read("app/src/main/java/com/music/myusiq/ui/components/SleepTimerBottomSheet.kt")
        assertTrue(sheet.contains("override fun onStart()"))
        assertTrue(sheet.contains("BottomSheetBehavior.STATE_EXPANDED"))
        assertTrue(sheet.contains("behavior.skipCollapsed = true"))
    }

    @Test
    fun `sleep timer keeps the sheet open briefly and shows the active end mode`() {
        val sheet = read("app/src/main/java/com/music/myusiq/ui/components/SleepTimerBottomSheet.kt")
        assertTrue(sheet.contains("sleep_timer_active_countdown"))
        assertTrue(sheet.contains("delay(COUNTDOWN_PREVIEW_MS)"))
        assertTrue(sheet.contains("if (isAdded) dismiss()"))
        assertTrue(sheet.contains("button.isSelected = isActive"))
        assertTrue(sheet.contains("button.backgroundTintList = ColorStateList.valueOf(accent)"))
        assertTrue(sheet.contains("R.drawable.ic_check"))
    }

    @Test
    fun `theme contract test normalizes CRLF line endings`() {
        val test = read("app/src/test/java/com/music/myusiq/ui/ThemeRefreshContractTest.kt")
        assertTrue(test.contains("replace(\"\\r\\n\", \"\\n\")"))
    }

    @Test
    fun `lyric overlay pill is opaque and targets stronger contrast`() {
        val drawable = read("app/src/main/res/drawable/bg_lyric_overlay.xml")
        assertTrue(drawable.contains("#FF17151B"))
        assertTrue(!drawable.contains("#CC000000"))
        val player = read("app/src/main/java/com/music/myusiq/ui/PlayerFragment.kt")
        assertTrue(player.contains("const val LYRIC_OVERLAY_PILL = 0xFF17151B.toInt()"))
        assertTrue(player.contains("const val LYRIC_OVERLAY_MIN_CONTRAST = 7.0"))
        assertTrue(player.contains("LYRIC_OVERLAY_PILL"))
        assertTrue(player.contains("LYRIC_OVERLAY_MIN_CONTRAST"))
    }

    @Test
    fun `disabled equalizer controls stay readable and show the active preset`() {
        val layout = read("app/src/main/res/layout/fragment_equalizer.xml")
        assertTrue(layout.contains("@+id/tvActiveEqPreset"))
        val fragment = read("app/src/main/java/com/music/myusiq/ui/EqualizerFragment.kt")
        assertTrue(fragment.contains("R.string.eq_active_preset"))
        assertTrue(fragment.contains("tvActiveEqPreset"))
        assertTrue(fragment.contains("stylePresetChip"))
        assertTrue(fragment.contains("child.alpha = if (isEnabled) 1.0f else 0.8f"))
        val spectrum = read("app/src/main/java/com/music/myusiq/ui/components/EqualizerSpectrumView.kt")
        assertTrue(spectrum.contains("alpha = if (enabled) 1.0f else 0.85f"))
        assertTrue(spectrum.contains("onSurfaceVariantColor, 180"))
    }

    @Test
    fun `restore preview lists lyric overrides and replace gives touch feedback`() {
        val manager = read("app/src/main/java/com/music/myusiq/utils/BackupManager.kt")
        assertTrue(manager.contains("val lyricOverrides: Int = 0"))
        assertTrue(manager.contains("lyricOverrides = payload.lyrics.orEmpty().filterNotNull().size"))
        val maintenance = read("app/src/main/java/com/music/myusiq/ui/MaintenanceSettingsFragment.kt")
        assertTrue(maintenance.contains("preview.lyricOverrides"))
        assertTrue(maintenance.contains("performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)"))
        assertTrue(maintenance.contains("button.text = getString(R.string.restore_in_progress)"))
        val base = read("app/src/main/res/values/strings.xml")
        assertTrue(base.contains("%9\$d lyric overrides"))
        assertEquals(9, Regex("%(\\d+)\\$").findAll(base.substringAfter("name=\"restore_preview_message\">").substringBefore("</string>")).count())
    }

    @Test
    fun `backup result shows an inline panel as well as a toast`() {
        val layout = read("app/src/main/res/layout/fragment_settings_maintenance.xml")
        assertTrue(layout.contains("@+id/backupStatusCard"))
        assertTrue(layout.contains("@+id/backupStatusProgress"))
        assertTrue(layout.contains("@+id/tvBackupStatusTitle"))
        val maintenance = read("app/src/main/java/com/music/myusiq/ui/MaintenanceSettingsFragment.kt")
        assertTrue(maintenance.contains("showBackupPanel"))
        assertTrue(maintenance.contains("hideBackupPanelLater"))
        assertTrue(maintenance.contains("if (status.kind == BackupJobKind.EXPORT)"))
        assertTrue(maintenance.contains("showBackupPanel(message, percent = null)"))
    }

    @Test
    fun `skip tips option covers prefs backup guides changelog and settings`() {
        val prefs = read("app/src/main/java/com/music/myusiq/utils/MyusiqPrefs.kt")
        assertTrue(prefs.contains("KEY_SKIP_TIPS = \"skip_tips\""))
        assertTrue(prefs.contains("KEY_SKIP_TIPS,"))
        assertTrue(prefs.contains("fun setSkipTips(context: Context, skip: Boolean)"))
        val policy = read("app/src/main/java/com/music/myusiq/utils/backup/BackupPrefPolicy.kt")
        assertTrue(policy.contains("\"skip_tips\""))
        val guide = read("app/src/main/java/com/music/myusiq/utils/PageGuideManager.kt")
        assertTrue(guide.contains("if (!forceShow && MyusiqPrefs.skipTips(context)) return"))
        assertTrue(guide.contains("btnGuideSkipTips"))
        val changelog = read("app/src/main/java/com/music/myusiq/utils/ChangelogManager.kt")
        assertTrue(changelog.contains("if (!forceShow && MyusiqPrefs.skipTips(activity)) return"))
        assertTrue(changelog.contains("btnChangelogSkipTips"))
        assertTrue(read("app/src/main/res/layout/dialog_page_guide.xml").contains("@+id/btnGuideSkipTips"))
        assertTrue(read("app/src/main/res/layout/dialog_changelog.xml").contains("@+id/btnChangelogSkipTips"))
        val appearance = read("app/src/main/java/com/music/myusiq/ui/AppearanceSettingsFragment.kt")
        assertTrue(appearance.contains("R.id.switchSkipTips"))
        assertTrue(appearance.contains("MyusiqPrefs.setSkipTips"))
        assertTrue(read("app/src/main/res/layout/fragment_settings_appearance.xml").contains("@+id/switchSkipTips"))
    }
}
