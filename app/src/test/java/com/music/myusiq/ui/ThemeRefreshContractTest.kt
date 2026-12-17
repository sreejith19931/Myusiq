package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression checks for the 2.0.6 theme switch bug: switching Light/Dark must
 * repaint every surface at once, including hidden settings pages, the player,
 * open dialogs, the bottom navigation and views that used to cache colours.
 */
class ThemeRefreshContractTest {

    private val applier = file("app/src/main/java/com/music/myusiq/ui/ThemeApplier.kt").readText()
    private val main = file("app/src/main/java/com/music/myusiq/ui/MainActivity.kt").readText()
    private val player = file("app/src/main/java/com/music/myusiq/ui/PlayerFragment.kt").readText()
    private val adapter = file("app/src/main/java/com/music/myusiq/ui/adapters/TrackAdapter.kt").readText()
    private val seekBar = file("app/src/main/java/com/music/myusiq/ui/components/AnimatedWaveSeekBar.kt").readText()
    private val sleepSheet = file("app/src/main/java/com/music/myusiq/ui/components/SleepTimerBottomSheet.kt").readText()

    @Test
    fun `every page including hidden settings pages is rebuilt on theme change`() {
        assertTrue(applier.contains("fragment !is DialogFragment"))
        assertFalse("hidden pages must not be skipped", applier.contains("fragment.isVisible"))
        assertTrue(applier.contains("fragment !is PlayerFragment"))
        assertTrue(applier.contains("refreshDialogs"))
        assertTrue(applier.contains("player.refreshTheme()"))
    }

    @Test
    fun `player repaints static views and seek thumb from live theme`() {
        assertTrue(player.contains("fun refreshTheme()"))
        assertTrue(player.contains("R.id.layoutSuggestionBanner"))
        assertTrue(player.contains("R.id.layoutSliderExpandable"))
        assertTrue(player.contains("R.id.ivAudioQualityIcon"))
        assertTrue(player.contains("R.id.tvSleepTimerStatus"))
        assertTrue(player.contains("R.id.tvLyricsError"))
        assertTrue(player.contains("R.id.tvLyricsLoading"))
        assertTrue(player.contains("R.id.writingLoadingView"))
        assertTrue(seekBar.contains("thumbPaint.color = thumbColor()"))
    }

    @Test
    fun `main chrome updates navigation background and active indicator`() {
        val start = main.indexOf("private fun applyThemeChrome()")
        val end = main.indexOf("override fun onStart()", start)
        assertTrue(start > 0 && end > start)
        val chrome = main.substring(start, end)
        assertTrue(chrome.contains("setBackgroundColor(themeSurface)"))
        assertTrue(chrome.contains("itemActiveIndicatorColor"))
        assertTrue(chrome.contains("layoutExitConfirm"))
        assertTrue(chrome.contains("R.id.replayBanner"))
    }

    @Test
    fun `track rows read theme colours on every bind`() {
        assertFalse(adapter.contains("private val colorPrimary = ThemeUtils.getThemeColor"))
        assertTrue(adapter.contains("private val colorPrimary: Int"))
        assertTrue(adapter.contains("get() = ThemeUtils.getThemeColor(itemView.context"))
    }

    @Test
    fun `theme change repaints chrome before pages and notifies the player`() {
        val start = main.indexOf("override fun onConfigurationChanged")
        val end = main.indexOf("override fun onSaveInstanceState", start)
        assertTrue(start > 0 && end > start)
        val block = main.substring(start, end)
        val palette = block.indexOf("ThemeApplier.applyPaletteNow")
        val chrome = block.indexOf("applyThemeChrome()")
        val pages = block.indexOf("ThemeApplier.refreshVisibleScreen")
        val notify = block.indexOf("viewModel.notifySettingsChanged()")
        assertTrue(palette >= 0 && chrome > palette && pages > chrome && notify > pages)
    }

    @Test
    fun `settings pages rebuild with the recreate fallback enabled`() {
        assertTrue(applier.contains("fun refreshVisibleScreen(activity: FragmentActivity, recreateOnFailure: Boolean = true)"))
        assertTrue(applier.contains("if (failed && recreateOnFailure)"))
        assertTrue(applier.contains("activity.recreate()"))
        assertTrue(main.contains("ThemeApplier.refreshVisibleScreen(this, recreateOnFailure = true)"))
        assertFalse(main.contains("recreateOnFailure = false"))
    }

    @Test
    fun `open bottom sheets take the live theme and rerun chip colours`() {
        assertTrue(applier.contains("fun applySheetWindowTheme(activity: Activity, fragment: BottomSheetDialogFragment)"))
        assertTrue(applier.contains("window.context?.theme?.setTo(activity.theme)"))
        assertTrue(applier.contains("design_bottom_sheet"))
        assertTrue(applier.contains("window.setDimAmount(SystemBarIcons.dimAmountFor(sheetColor))"))
        assertTrue(applier.contains("applySystemBarIcons(window, sheetColor)"))
        assertTrue(applier.contains("if (fragment is ThemeRefreshable) fragment.refreshTheme()"))
        assertTrue(sleepSheet.contains("ThemeRefreshable"))
        assertTrue(sleepSheet.contains("ThemeApplier.applySheetWindowTheme"))
        assertTrue(sleepSheet.contains("PlayerButtonColors.contentOn(accent)"))
        assertTrue(sleepSheet.contains("activity ?: requireContext()"))
    }

    @Test
    fun `system bar icons use the visible page player or sheet surface`() {
        assertFalse(applier.contains("barIconsAreDark"))
        assertFalse(applier.contains("PlayerButtonColors.relativeLuminance(background) > 0.5"))
        assertTrue(applier.contains("fun applySystemBarIcons(window: Window?, surfaceColor: Int)"))
        assertTrue(applier.contains("SystemBarIcons.needsDarkIcons(surfaceColor)"))
        assertTrue(main.contains("currentPlayerSurfaceColor"))
        assertTrue(main.contains("playerSurfaceColor"))
        assertTrue(main.contains("barSurfaceColor()"))
        assertTrue(main.contains("ThemeApplier.applySystemBarIcons(window, barSurfaceColor())"))
        assertTrue(main.contains("updateSystemBarIcons()"))
        assertTrue(player.contains("viewModel.currentPlayerSurfaceColor.value = surface"))
        assertTrue(main.contains(".miniPlayerTint(themeSurface, adaptive, useAdaptiveColors(), playerSurfaceColor)"))
    }

    @Test
    fun `player title and time labels are styled once`() {
        val pattern = Regex(
            "listOf\\(tvFullTrackTitle, tvPlayerTitle, tvFullArtistName, tvCurrentTime, tvTotalDuration\\)\\s*\\.forEach \\{ buttons\\.label\\(it\\) \\}",
        )
        assertEquals(1, pattern.findAll(player).count())
    }

    @Test
    fun `custom views re-read theme colours`() {
        listOf(
            "SettingsHubItem.kt",
            "WritingLoadingView.kt",
            "EqualizerSpectrumView.kt",
            "AnimatedLoadingBars.kt",
            "PulseLoadingView.kt",
            "PeqResponseView.kt",
        ).forEach { name ->
            val text = file("app/src/main/java/com/music/myusiq/ui/components/$name").readText()
            assertTrue("$name must refresh theme colours", text.contains("refreshThemeColors"))
        }
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
}
