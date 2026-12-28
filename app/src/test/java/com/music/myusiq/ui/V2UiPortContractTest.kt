package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract checks for the reported UI bugs on commit 351f3fe. Each test names
 * one regression and fails if the old behaviour returns.
 */
class V2UiPortContractTest {

    private val player = file("app/src/main/java/com/music/myusiq/ui/PlayerFragment.kt").readText()
    private val animation = file("app/src/main/java/com/music/myusiq/ui/AnimationHelper.kt").readText()
    private val seekBar =
        file("app/src/main/java/com/music/myusiq/ui/components/AnimatedWaveSeekBar.kt").readText()
    private val appearance =
        file("app/src/main/java/com/music/myusiq/ui/AppearanceSettingsFragment.kt").readText()
    private val main = file("app/src/main/java/com/music/myusiq/ui/MainActivity.kt").readText()
    private val setup = file("app/src/main/java/com/music/myusiq/ui/SetupActivity.kt").readText()
    private val personalize =
        file("app/src/main/java/com/music/myusiq/ui/SetupPersonalizeFragment.kt").readText()

    @Test
    fun `setup screen has no fixed purple and applies the phone colours`() {
        val at = setup.indexOf("DynamicColors.applyToActivityIfAvailable(this)")
        assertTrue("setup must apply DynamicColors", at > 0)
        assertTrue(
            "phone colours must stay behind the default palette",
            setup.substring(0, at).contains("if (chosenPalette == \"system_colors\")"),
        )
        assertTrue(
            "colours must be applied before setContentView",
            setup.indexOf("setContentView") > at,
        )
        assertFalse(personalize.contains("md_theme_default_primary"))
        assertFalse(personalize.contains("surface_blue"))
        assertTrue(personalize.contains("DynamicColors.wrapContextIfAvailable"))
        assertTrue(personalize.contains("PaletteSwatch.accentOf"))
        val item = file("app/src/main/res/layout/item_palette_option.xml").readText()
        assertFalse(item.contains("#1E293B"))
        assertTrue(item.contains("?attr/colorSurfaceContainerHigh"))
        assertTrue(item.contains("?attr/colorOnSurface"))
        assertFalse(
            "Appearance still paints the fixed purple system swatch",
            appearance.contains("md_theme_default_primary"),
        )
    }

    @Test
    fun `setup and dark mode repaints dialogs and player too`() {
        assertTrue(main.contains("ThemeApplier.applyPaletteNow"))
        assertTrue(main.contains("ThemeApplier.refreshVisibleScreen"))
        assertTrue(main.contains("applyThemeChrome()"))
        val applier = file("app/src/main/java/com/music/myusiq/ui/ThemeApplier.kt").readText()
        assertTrue(applier.contains("fragment !is DialogFragment"))
        assertTrue(
            file("app/src/main/java/com/music/myusiq/ui/components/FullscreenLyricsStageDialogFragment.kt")
                .readText().contains("ThemeOverlay_Myusiq_LyricsStage"),
        )
        assertTrue(setup.contains("WindowCompat.getInsetsController"))
        val modeStart = player.indexOf("themeModeFlow.collectLatest")
        val modeEnd = player.indexOf("private fun showPlayerGuideDialog", modeStart)
        assertTrue(modeStart > 0 && modeEnd > modeStart)
        assertTrue("a theme change must repaint the player", player.substring(modeStart, modeEnd).contains("syncControlTints()"))
    }

    @Test
    fun `every player button uses the same album art colour helper`() {
        val start = player.indexOf("private fun syncControlTints()")
        val end = player.indexOf("private fun flipCard()", start)
        assertTrue("syncControlTints is missing", start > 0 && end > start)
        val tints = player.substring(start, end)
        listOf(
            "val buttons = PlayerButtonStyler(",
            "buttons.filled(btnPlayPause)",
            "buttons.plain(btnPrevious)",
            "buttons.plain(btnNext)",
            "buttons.plain(btnRewind)",
            "buttons.plain(btnForward)",
            "buttons.toggle(btnShuffle, shuffleActive)",
            "buttons.toggle(btnRepeat, repeatState != PlaybackService.RepeatState.OFF)",
            "buttons.plain(btnFavorite)",
            "buttons.plain(btnVolumeToggle)",
            "buttons.plain(btnSleepTimer)",
            "buttons.plain(btnDrivingMode)",
            "buttons.plain(btnMoreLikeThis)",
            "buttons.toggle(btnPlaybackSpeed, speed != 1.0f)",
            "buttons.toggle(btnEqToggle, com.music.myusiq.service.EqualizerManager.isEqualizerEnabled.value)",
            "buttons.badge(cardQualityBadge, tvQualityText)",
            "buttons.plain(it)",
            "val lyricsButtons = PlayerButtonStyler(",
            "lyricsButtons.plain(it)",
            "forEach { lyricsButtons.toggle(it, true) }",
            "lyricsButtons.plain(btnLyricsPoster)",
            "lyricsButtons.label(tvLyricsOffset)",
        ).forEach { call ->
            assertTrue("missing shared button styling: $call", tints.contains(call))
        }
        assertFalse(
            "lyrics tools must be checked against the dark lyrics stage, not the player page",
            tints.contains("forEach { buttons.toggle(it, true) }"),
        )
        assertFalse(
            "lyrics poster must be checked against the dark lyrics stage",
            tints.contains("buttons.plain(btnLyricsPoster)"),
        )
        assertFalse("play button must not use a separate fill", tints.contains("btnPlayPause.backgroundTintList = accentTint"))
        assertFalse("shuffle must not use a raw accent", tints.contains("btnShuffle.setIconTint(iconTintList)"))
        assertFalse("old per-button colour path is back", tints.contains("PlayerButtonColors.iconFor"))
        val styler =
            file("app/src/main/java/com/music/myusiq/ui/components/PlayerButtonStyler.kt").readText()
        assertTrue(styler.contains("PlayerPageColors.colorsFor"))
        assertTrue(styler.contains("PlayerButtonColors.colorsFor"))
    }

    @Test
    fun `turning adaptive colours off restores the theme at once without a restart`() {
        val adaptiveStart = appearance.indexOf("switchAlbumArtTheming.setOnCheckedChangeListener")
        val adaptiveEnd = appearance.indexOf("switchBlurredBackground.setOnCheckedChangeListener", adaptiveStart)
        val adaptive = appearance.substring(adaptiveStart, adaptiveEnd)
        assertTrue(adaptive.contains("saveUseAlbumArtTheming(isChecked)"))
        assertTrue(adaptive.contains("notifySettingsChanged()"))
        assertFalse("adaptive switch must not rebuild the activity", adaptive.contains("recreate()"))
        val paletteStart = appearance.indexOf("swatches.forEach { (styleKey, v) ->")
        val paletteEnd = appearance.indexOf("switchAlbumArtTheming.setOnCheckedChangeListener", paletteStart)
        assertFalse(
            "choosing a palette must not switch adaptive colours off",
            appearance.substring(paletteStart, paletteEnd).contains("saveUseAlbumArtTheming(false)"),
        )
        val collectorStart = player.indexOf("themeManager.useAlbumArtThemingFlow.collectLatest")
        val collectorEnd = player.indexOf("launch { viewModel.currentPlayingSong", collectorStart)
        val collector = player.substring(collectorStart, collectorEnd)
        assertTrue(collector.contains("useAdaptiveCached = useAdaptive"))
        assertTrue(collector.contains("artButtonColor = null"))
        assertTrue(collector.contains("refreshMiniPlayerTint()"))
        assertTrue(collector.contains("syncControlTints()"))
        assertTrue(main.contains("AdaptiveColorPolicy"))
        assertTrue(main.contains(".miniPlayerTint(themeSurface, adaptive, useAdaptiveColors(), playerSurfaceColor)"))
        val manager = file("app/src/main/java/com/music/myusiq/ui/ThemeSettingsManager.kt").readText()
        assertTrue(manager.contains("cached_use_album_art_theming"))
    }

    @Test
    fun `seek bar touch drag and release seek works`() {
        assertTrue(player.contains("waveformSeekBar.onSeekPreview ="))
        assertTrue(player.contains("waveformSeekBar.onSeekCommit = seekToProgress"))
        assertTrue(player.contains("viewModel.seekTo(target)"))
        assertTrue(player.contains("if (!waveformSeekBar.isUserSeeking) tvCurrentTime.text = formatTime(pos)"))
        assertTrue(seekBar.contains("SeekMath.fractionAt(x, width)"))
        assertTrue(seekBar.contains("onSeekCommit?.invoke(progress)"))
        assertTrue(seekBar.contains("event.actionMasked"))
        assertTrue(seekBar.contains("isUserSeeking = false"))
        assertTrue(seekBar.contains("SeekMath.MIN_TOUCH_DP"))
        assertFalse(
            "touch must not seek on every finger move",
            seekBar.substring(seekBar.indexOf("private fun handleTouch("))
                .contains("onSeekBarChangeListener"),
        )
    }

    @Test
    fun `mini player text and buttons are centred and aligned`() {
        listOf(
            "MiniBarGeometry.titleTop(",
            "MiniBarGeometry.artistTop(",
            "MiniBarGeometry.centeredTop(",
            "MiniBarGeometry.textCenterX(",
            "MiniBarGeometry.textHorizontalPadding(",
            "layoutLeftInRoot(",
            "layoutTopInRoot(",
            "Gravity.CENTER",
        ).forEach { check -> assertTrue("mini bar alignment missing $check", animation.contains(check)) }
        assertTrue(player.contains("tvFullTrackTitle.isSelected = false"))
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
}
