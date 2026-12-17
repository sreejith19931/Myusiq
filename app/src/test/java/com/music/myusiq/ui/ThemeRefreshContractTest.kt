package com.music.myusiq.ui

import java.io.File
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
