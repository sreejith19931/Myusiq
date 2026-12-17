package com.music.myusiq.audio

import com.music.myusiq.testutil.FakePrefsContext
import com.music.myusiq.utils.MyusiqPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Save and load paths for the audio/playback settings kept in app_prefs. */
class MyusiqPrefsTest {

    @Test
    fun `defaults match the settings screen`() {
        val ctx = FakePrefsContext().context
        assertFalse(MyusiqPrefs.isCrossfadeEnabled(ctx))
        assertEquals(2f, MyusiqPrefs.crossfadeDurationSeconds(ctx), 0.001f)
        assertFalse(MyusiqPrefs.isFadeInEnabled(ctx))
        assertFalse(MyusiqPrefs.isReplayGainEnabled(ctx))
        assertTrue(MyusiqPrefs.isAutoDjEnabled(ctx))
        assertTrue(MyusiqPrefs.isDuckingEnabled(ctx))
        assertFalse(MyusiqPrefs.isShakeToShuffleEnabled(ctx))
        assertTrue(MyusiqPrefs.showAudioQualityBadge(ctx))
        assertFalse(MyusiqPrefs.isAutoImproveEnabled(ctx))
        assertTrue(MyusiqPrefs.isTapLyricToSeekEnabled(ctx))
        assertFalse(MyusiqPrefs.isFftVisualizerEnabled(ctx))
        assertTrue(MyusiqPrefs.isFilterShortAudioEnabled(ctx))
        assertEquals(1f, MyusiqPrefs.playbackPitch(ctx), 0.001f)
        assertFalse(MyusiqPrefs.skipSilenceEnabled(ctx))
        assertEquals(0f, MyusiqPrefs.audioBalance(ctx), 0.001f)
        assertFalse(MyusiqPrefs.audioMonoEnabled(ctx))
        assertFalse(MyusiqPrefs.resumeOnBluetoothConnect(ctx))
        assertTrue(MyusiqPrefs.stopOnBluetoothUnplug(ctx))
        assertEquals(0, MyusiqPrefs.reverbPreset(ctx))
    }

    @Test
    fun `crossfade seconds read float and int values and clamp to the slider range`() {
        val fake = FakePrefsContext()
        val ctx = fake.context
        val store = fake.store()
        store.values[MyusiqPrefs.KEY_CROSSFADE_DURATION] = 6.7f
        assertEquals(7f, MyusiqPrefs.crossfadeDurationSeconds(ctx), 0.001f)
        store.values[MyusiqPrefs.KEY_CROSSFADE_DURATION] = 5
        assertEquals(5f, MyusiqPrefs.crossfadeDurationSeconds(ctx), 0.001f)
        store.values[MyusiqPrefs.KEY_CROSSFADE_DURATION] = 0.2f
        assertEquals(1f, MyusiqPrefs.crossfadeDurationSeconds(ctx), 0.001f)
        store.values[MyusiqPrefs.KEY_CROSSFADE_DURATION] = 99f
        assertEquals(10f, MyusiqPrefs.crossfadeDurationSeconds(ctx), 0.001f)
        store.values[MyusiqPrefs.KEY_CROSSFADE_DURATION] = Float.NaN
        assertEquals(2f, MyusiqPrefs.crossfadeDurationSeconds(ctx), 0.001f)
        store.values[MyusiqPrefs.KEY_CROSSFADE_DURATION] = "bad"
        assertEquals(2f, MyusiqPrefs.crossfadeDurationSeconds(ctx), 0.001f)
    }

    @Test
    fun `legacy reverb key is read and replaced on the next save`() {
        val fake = FakePrefsContext()
        val ctx = fake.context
        val store = fake.store("app_prefs")
        store.values[MyusiqPrefs.LEGACY_KEY_REVERB_PRESET] = 6
        assertEquals(6, MyusiqPrefs.reverbPreset(ctx))

        MyusiqPrefs.setReverbPreset(ctx, 5)
        assertEquals(5, store.values[MyusiqPrefs.KEY_REVERB_PRESET])
        assertFalse(store.values.containsKey(MyusiqPrefs.LEGACY_KEY_REVERB_PRESET))
        assertEquals(5, MyusiqPrefs.reverbPreset(ctx))

        // The new key wins once it exists.
        store.values[MyusiqPrefs.LEGACY_KEY_REVERB_PRESET] = 2
        store.values[MyusiqPrefs.KEY_REVERB_PRESET] = 5
        assertEquals(5, MyusiqPrefs.reverbPreset(ctx))
    }

    @Test
    fun `auto improve is enabled by either old or new key`() {
        val fake = FakePrefsContext()
        val ctx = fake.context
        val store = fake.store()
        store.values[MyusiqPrefs.KEY_AUTO_IMPROVE] = true
        assertTrue(MyusiqPrefs.isAutoImproveEnabled(ctx))
        store.values[MyusiqPrefs.KEY_AUTO_IMPROVE] = false
        store.values[MyusiqPrefs.KEY_BACKGROUND_AUTO_SCAN] = true
        assertTrue(MyusiqPrefs.isAutoImproveEnabled(ctx))
        store.values[MyusiqPrefs.KEY_BACKGROUND_AUTO_SCAN] = false
        assertFalse(MyusiqPrefs.isAutoImproveEnabled(ctx))
    }

    @Test
    fun `audio settings screen writes audio keys to app_prefs and scrobble keys to scrobble_prefs`() {
        val source = source("app/src/main/java/com/music/myusiq/ui/AudioSettingsFragment.kt")
        assertTrue(source.contains("val sharedPreferences = MyusiqPrefs.get(requireContext())"))
        assertTrue(source.contains("getSharedPreferences(\"scrobble_prefs\""))
        assertTrue(source.contains("putBoolean(MyusiqPrefs.KEY_CROSSFADE_ENABLED"))
        assertTrue(source.contains("putFloat(MyusiqPrefs.KEY_CROSSFADE_DURATION"))
        assertTrue(source.contains("putBoolean(MyusiqPrefs.KEY_DUCKING"))
        assertTrue(source.contains("putBoolean(MyusiqPrefs.KEY_SHAKE_TO_SHUFFLE"))
        assertTrue(source.contains("putBoolean(MyusiqPrefs.KEY_AUDIO_QUALITY_BADGE"))
        assertTrue(source.contains("MyusiqPrefs.crossfadeDurationSeconds(requireContext())"))
        assertTrue(source.contains("MyusiqPrefs.sanitizeCrossfadeDuration(value)"))
        // No audio key is written into the scrobble store.
        assertTrue(!source.contains("sharedPreferences.edit { putBoolean(\"scrobble_"))
        assertTrue(!source.contains("sharedPreferences.edit {\n                putString(\"scrobble_"))
        assertTrue(source.contains("scrobblePreferences.edit { putBoolean(\"scrobble_lb_enabled\""))
        assertTrue(source.contains("putString(\"scrobble_lb_token\""))
        assertTrue(source.contains("putBoolean(\"scrobble_lf_enabled\""))
        assertTrue(source.contains("putString(\"scrobble_lf_api_key\""))
        assertTrue(source.contains("putString(\"scrobble_lf_secret\""))
    }

    @Test
    fun `scrobble text fields save while typing and network calls stay off the main thread`() {
        val source = source("app/src/main/java/com/music/myusiq/ui/AudioSettingsFragment.kt")
        assertTrue(source.contains("etLbToken.doAfterTextChanged"))
        assertTrue(source.contains("etLfKey.doAfterTextChanged"))
        assertTrue(source.contains("etLfSecret.doAfterTextChanged"))
        assertTrue(source.contains("withContext(Dispatchers.IO)"))
        assertTrue(source.contains("ScrobbleManager.completeLastFmAuth(appContext)"))
        assertTrue(source.contains("ScrobbleManager.beginLastFmAuth(appContext)"))
        assertTrue(source.contains("ScrobbleManager.validateListenBrainzToken(token)"))
        // A rejected request token is cleared so resume does not retry forever.
        assertTrue(source.contains("ScrobbleManager.setPendingLastFmToken(appContext, null)"))
        // Saved enabled flag is shown even when no Last.fm session exists yet.
        assertTrue(source.contains("switchLf.isChecked = ScrobbleManager.isLastFmEnabled(requireContext())"))
        // A blank ListenBrainz token clears the old status text.
        assertTrue(source.contains("if (token.isBlank()) tvLbStatus.text = \"\""))
        assertTrue(!source.contains(".get()\n"))
    }

    private fun source(path: String): String {
        val f = if (java.io.File(path).exists()) java.io.File(path) else java.io.File(path.removePrefix("app/"))
        return f.readText().replace("\r\n", "\n")
    }
}
