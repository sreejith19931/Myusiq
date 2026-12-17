package com.music.myusiq.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Pure limits for speed and pitch, plus contract checks for the wiring. */
class PlaybackTuningTest {

    @Test
    fun `speed is clamped to the supported range`() {
        assertEquals(0.5f, PlaybackTuning.sanitizeSpeed(0.1f), 0.0001f)
        assertEquals(2.0f, PlaybackTuning.sanitizeSpeed(5.0f), 0.0001f)
        assertEquals(1.25f, PlaybackTuning.sanitizeSpeed(1.25f), 0.0001f)
    }

    @Test
    fun `pitch is clamped and invalid numbers fall back to normal`() {
        assertEquals(0.5f, PlaybackTuning.sanitizePitch(-1f), 0.0001f)
        assertEquals(2.0f, PlaybackTuning.sanitizePitch(9f), 0.0001f)
        assertEquals(1.0f, PlaybackTuning.sanitizePitch(Float.NaN), 0.0001f)
        assertEquals(1.0f, PlaybackTuning.sanitizePitch(Float.POSITIVE_INFINITY), 0.0001f)
        assertEquals(1.1f, PlaybackTuning.sanitizePitch(1.1f), 0.0001f)
    }

    @Test
    fun `pitch snaps to slider steps inside the range`() {
        assertEquals(1.0f, PlaybackTuning.snapPitch(1.01f), 0.0001f)
        assertEquals(0.5f, PlaybackTuning.snapPitch(0.0f), 0.0001f)
        assertEquals(2.0f, PlaybackTuning.snapPitch(3.0f), 0.0001f)
        for (i in 0..PlaybackTuning.PITCH_STEPS) {
            val v = PlaybackTuning.MIN_PITCH + i * PlaybackTuning.PITCH_STEP
            val snapped = PlaybackTuning.snapPitch(v)
            assertTrue("$v snapped to $snapped", abs(snapped - v) < 0.001f)
            assertTrue(snapped in PlaybackTuning.MIN_PITCH..PlaybackTuning.MAX_PITCH)
        }
    }

    @Test
    fun `service applies skip silence and pitch to both players and crossfade copies them`() {
        val service = source("app/src/main/java/com/music/myusiq/service/PlaybackService.kt")
        assertTrue("refresh must apply tuning", service.contains("applyPlaybackTuning()"))
        assertTrue("both engines get skip silence", service.contains("player.setSkipSilenceEnabled(skip)"))
        assertTrue("parameters combine speed and pitch", service.contains("PlaybackParameters(speed, pitch)"))
        assertTrue("both engines are updated", service.contains("for (player in listOf(playerA, playerB))"))
        assertTrue("crossfade copies tuning", service.contains("copyPlaybackTuning(current, next)"))
        assertTrue("incoming engine gets skip silence", service.contains("to.setSkipSilenceEnabled(from.skipSilenceEnabled)"))
    }

    @Test
    fun `speed button keeps the chosen pitch`() {
        val vm = source("app/src/main/java/com/music/myusiq/ui/viewmodels/PlaybackViewModel.kt")
        assertTrue("speed sets both values", vm.contains("it.setPlaybackParameters(PlaybackParameters(safeSpeed, pitch))"))
        assertTrue("pitch comes from settings", vm.contains("MyusiqPrefs.playbackPitch(getApplication())"))
        val start = vm.indexOf("fun setPlaybackSpeed(")
        val block = vm.substring(start, vm.indexOf("\n    fun ", start + 10).let { if (it < 0) vm.length else it })
        assertTrue("setPlaybackSpeed must not reset pitch", !block.contains("it.setPlaybackSpeed("))
    }

    @Test
    fun `audio settings expose skip silence and pitch in all four languages`() {
        val layout = source("app/src/main/res/layout/fragment_settings_audio.xml")
        assertTrue(layout.contains("@+id/switchSkipSilence"))
        assertTrue(layout.contains("@+id/sliderPitch"))
        assertTrue(layout.contains("@+id/tvPitchValue"))
        val fragment = source("app/src/main/java/com/music/myusiq/ui/AudioSettingsFragment.kt")
        assertTrue(fragment.contains("MyusiqPrefs.KEY_SKIP_SILENCE"))
        assertTrue(fragment.contains("MyusiqPrefs.KEY_PLAYBACK_PITCH"))
        assertTrue(fragment.contains("viewModel.refreshAudioSettings()"))
        val prefs = source("app/src/main/java/com/music/myusiq/utils/MyusiqPrefs.kt")
        assertTrue(prefs.contains("KEY_SKIP_SILENCE = \"skip_silence_enabled\""))
        assertTrue(prefs.contains("KEY_PLAYBACK_PITCH = \"playback_pitch\""))
        assertTrue(prefs.contains("fun skipSilenceEnabled("))
        assertTrue(prefs.contains("fun playbackPitch("))
        for (dir in listOf("values", "values-hi", "values-ta", "values-ml")) {
            val strings = source("app/src/main/res/$dir/strings.xml")
            assertTrue("$dir needs skip silence text", strings.contains("name=\"audio_skip_silence\""))
            assertTrue("$dir needs pitch text", strings.contains("name=\"audio_pitch\""))
        }
    }

    private fun source(path: String): String {
        val f = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
        return f.readText()
    }
}
