package com.music.myusiq.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Wiring checks for the settings fixes that cannot run without Android UI. */
class SettingsAuditContractTest {

    @Test
    fun `PlaybackService follows live audio settings and the ducking switch`() {
        val service = source("app/src/main/java/com/music/myusiq/service/PlaybackService.kt")
        assertTrue(service.contains("MyusiqPrefs.isDuckingEnabled(applicationContext)"))
        assertTrue(service.contains("\"REFRESH_SETTINGS\" -> {\n                        refreshLiveAudioSettings()"))
        assertTrue(service.contains("private fun refreshLiveAudioSettings()"))
        assertTrue(service.contains("refreshReplayGainForCurrentTrack()"))
        val live = service.substring(service.indexOf("private fun refreshLiveAudioSettings()"))
        assertTrue(live.contains("startPlaybackMonitoring()"))
        assertTrue(live.contains("refreshAudioSettings()"))
        // Disabled ReplayGain resets both engines to unity immediately.
        assertTrue(service.contains("setReplayGain(playerA, 1.0f)"))
        assertTrue(service.contains("setReplayGain(playerB, 1.0f)"))
    }

    @Test
    fun `player badge follows its switch immediately`() {
        val player = source("app/src/main/java/com/music/myusiq/ui/PlayerFragment.kt")
        val collectorStart = player.indexOf("viewModel.settingsChangedSignal.collectLatest")
        val nextLaunch = player.indexOf("themeManager.useAlbumArtThemingFlow.collectLatest", collectorStart)
        val block = player.substring(collectorStart, nextLaunch)
        assertTrue(block.contains("updateSongUI(viewModel.currentPlayingSong.value)"))
        assertTrue(player.contains("MyusiqPrefs.showAudioQualityBadge(ctx)"))
        assertFalse(player.contains("sharedPrefs.getBoolean(\"show_audio_quality_badge\""))
    }

    @Test
    fun `fft visualizer does not prompt on screen open`() {
        val source = source("app/src/main/java/com/music/myusiq/ui/AppearanceSettingsFragment.kt")
        val start = source.indexOf("switchFftVisualizer.setOnCheckedChangeListener")
        assertTrue(start > 0)
        val guard = source.indexOf("if (isInitialSetup) return@setOnCheckedChangeListener", start)
        val prompt = source.indexOf("requestAudioPermissionLauncher.launch", start)
        assertTrue("listener must ignore restored state", guard in (start + 1) until prompt)
        assertTrue(source.contains("MyusiqPrefs.KEY_FFT_VISUALIZER"))
    }

    @Test
    fun `equalizer reverb uses the shared key and export uses the JSON builder`() {
        val eq = source("app/src/main/java/com/music/myusiq/ui/EqualizerFragment.kt")
        assertTrue(eq.contains("MyusiqPrefs.reverbPreset(requireContext(), 0)"))
        assertTrue(eq.contains("MyusiqPrefs.setReverbPreset(requireContext(), preset)"))
        assertFalse(eq.contains("getInt(\"reverb_preset\""))
        assertFalse(eq.contains("putInt(\"reverb_preset\""))
        assertTrue(eq.contains("EqualizerPresetJson.build("))
        assertFalse(eq.contains("\"bands\": \$bands}"))
        val prefs = source("app/src/main/java/com/music/myusiq/utils/MyusiqPrefs.kt")
        assertTrue(prefs.contains("KEY_REVERB_PRESET = \"audio_reverb_preset\""))
        assertTrue(prefs.contains("LEGACY_KEY_REVERB_PRESET = \"reverb_preset\""))
    }

    @Test
    fun `settings hub search hides empty cards and layouts use localized rows`() {
        val settings = source("app/src/main/java/com/music/myusiq/ui/SettingsFragment.kt")
        assertTrue(settings.contains("card3.visibility = if (q.isEmpty() || vis3) View.VISIBLE else View.GONE"))
        val portrait = source("app/src/main/res/layout/fragment_settings.xml")
        val land = source("app/src/main/res/layout-land/fragment_settings.xml")
        for (layout in listOf(portrait, land)) {
            assertFalse(layout.contains("app:hubTitle=\"Playback &amp; Audio\""))
            assertFalse(layout.contains("app:hubTitle=\"Lyrics Settings\""))
            assertFalse(layout.contains("app:hubTitle=\"Library &amp; Storage\""))
            assertFalse(layout.contains("app:hubTitle=\"About Myusiq\""))
            assertTrue(layout.contains("@string/playback_audio_title"))
            assertTrue(layout.contains("@string/settings_hub_audio_subtitle"))
            assertTrue(layout.contains("@string/settings_hub_about_subtitle"))
            assertTrue(layout.contains("@string/whats_new_settings_title"))
        }
        assertTrue(land.contains("android:id=\"@+id/hubWhatsNew\""))
        val keys = listOf(
            "settings_hub_audio_subtitle",
            "settings_hub_appearance_subtitle",
            "settings_hub_lyrics_subtitle",
            "settings_hub_library_subtitle",
            "settings_hub_maintenance_subtitle",
            "settings_hub_about_subtitle",
        )
        for (dir in listOf("values", "values-hi", "values-ta", "values-ml")) {
            val strings = source("app/src/main/res/$dir/strings.xml")
            for (key in keys) {
                assertTrue("$dir missing $key", strings.contains("name=\"$key\""))
            }
        }
    }

    @Test
    fun `settings screens use shared audio keys`() {
        val library = source("app/src/main/java/com/music/myusiq/ui/LibrarySettingsFragment.kt")
        assertTrue(library.contains("MyusiqPrefs.KEY_FILTER_SHORT_AUDIO"))
        assertTrue(library.contains("MyusiqPrefs.isFilterShortAudioEnabled(requireContext())"))
        val appearance = source("app/src/main/java/com/music/myusiq/ui/AppearanceSettingsFragment.kt")
        assertTrue(appearance.contains("MyusiqPrefs.KEY_FFT_VISUALIZER"))
    }

    private fun source(path: String): String {
        val f = if (File(path).exists()) File(path) else File("app/$path").let {
            if (it.exists()) it else File("../$path")
        }
        return f.readText().replace("\r\n", "\n")
    }
}
