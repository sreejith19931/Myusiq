package com.music.myusiq.utils

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** I15: permission transparency and accessibility labels. */
class AccessibilityI15Test {

    @Test
    fun `slider value joins label and spoken value`() {
        assertEquals("Bass boost, 40%", SeekAccessibility.sliderValue("Bass boost", "40%"))
        assertEquals("Gain, +3.0 dB", SeekAccessibility.sliderValue("Gain", "+3.0 dB"))
    }

    @Test
    fun `slider percent is clamped and safe for a zero maximum`() {
        assertEquals("Bass boost, 0%", SeekAccessibility.sliderPercent("Bass boost", 0, 1000))
        assertEquals("Bass boost, 40%", SeekAccessibility.sliderPercent("Bass boost", 400, 1000))
        assertEquals("Bass boost, 100%", SeekAccessibility.sliderPercent("Bass boost", 1500, 1000))
        assertEquals("Bass boost, 0%", SeekAccessibility.sliderPercent("Bass boost", 0, 0))
        assertEquals("Bass boost, 0%", SeekAccessibility.sliderPercent("Bass boost", 5, 0))
    }

    @Test
    fun `an empty spoken label falls back to a static description`() {
        assertEquals("Playback position", SeekAccessibility.labelOrFallback("", "Playback position"))
        assertEquals("1 minute of 2 minutes", SeekAccessibility.labelOrFallback("1 minute of 2 minutes", "x"))
    }

    @Test
    fun `the permission dialog explains the microphone and ringtone permissions`() {
        val strings = file("app/src/main/res/values/strings_a11y.xml").readText()
        listOf(
            "a11y_permission_reasons_title",
            "a11y_permission_reasons_button",
            "a11y_perm_mic_title",
            "a11y_perm_mic_reason",
            "a11y_perm_write_settings_title",
            "a11y_perm_write_settings_reason",
            "a11y_perm_notif_reason",
            "a11y_perm_bt_reason",
            "a11y_perm_media_reason",
            "a11y_perm_other_note",
        ).forEach { key ->
            assertTrue("missing string $key", strings.contains("name=\"$key\""))
        }
        assertTrue("microphone reason must say visualizer only", strings.contains("real-time visualizer"))
        assertTrue("microphone reason must say no sound is recorded", strings.contains("never records or saves sound"))
        assertTrue("WRITE_SETTINGS reason must say ringtone only", strings.contains("Set as ringtone"))

        val fragment = file("app/src/main/java/com/music/myusiq/ui/SetupPermissionFragment.kt").readText()
        assertTrue(fragment.contains("showPermissionReasons()"))
        assertTrue(fragment.contains("R.string.a11y_perm_mic_reason"))
        assertTrue(fragment.contains("R.string.a11y_perm_write_settings_reason"))
        val layout = file("app/src/main/res/layout/fragment_setup_permission.xml").readText()
        assertTrue(layout.contains("@+id/btnWhyPermissions"))
        assertTrue(layout.contains("android:layout_height=\"48dp\"") || layout.contains("android:layout_height=\"48dp\""))
    }

    @Test
    fun `custom equalizer controls carry spoken labels`() {
        val eq = file("app/src/main/java/com/music/myusiq/ui/EqualizerFragment.kt").readText()
        assertTrue("band slider needs a frequency and gain label", eq.contains("R.string.a11y_eq_band, freqLabel"))
        assertTrue("bass boost needs a label", eq.contains("R.string.a11y_bass_boost_slider"))
        assertTrue("virtualizer needs a label", eq.contains("R.string.a11y_virtualizer_slider"))
        assertTrue("PEQ gain and Q sliders need labels", eq.contains("R.string.a11y_peq_gain") && eq.contains("R.string.a11y_peq_q"))
        assertTrue("PEQ preamp needs a label", eq.contains("R.string.a11y_peq_preamp"))
        assertTrue("remove band button must be 48dp", eq.contains("LinearLayout.LayoutParams(dp(48), dp(48))"))

        val layout = file("app/src/main/res/layout/fragment_equalizer.xml").readText()
        assertTrue(layout.contains("android:contentDescription=\"@string/a11y_bass_boost_slider\""))
        assertTrue(layout.contains("android:contentDescription=\"@string/a11y_virtualizer_slider\""))
        assertTrue(layout.contains("android:contentDescription=\"@string/a11y_peq_preamp\""))
        assertTrue(layout.contains("android:contentDescription=\"@string/a11y_eq_spectrum\""))
    }

    @Test
    fun `charts and the seek bar never read as empty views`() {
        val peq = file("app/src/main/java/com/music/myusiq/ui/components/PeqResponseView.kt").readText()
        assertTrue(peq.contains("R.string.a11y_peq_response"))
        assertTrue(peq.contains("updateAccessibilityLabel()"))

        val spectrum = file("app/src/main/java/com/music/myusiq/ui/components/EqualizerSpectrumView.kt").readText()
        assertTrue(spectrum.contains("R.string.a11y_eq_spectrum_on"))
        assertTrue(spectrum.contains("R.string.a11y_eq_spectrum_off"))

        val seek = file("app/src/main/java/com/music/myusiq/ui/components/AnimatedWaveSeekBar.kt").readText()
        assertTrue(seek.contains("R.string.a11y_seek_bar"))
        assertTrue(seek.contains("minimumHeight = (48f * context.resources.displayMetrics.density).toInt()"))
        assertTrue(seek.contains("labelOrFallback"))

        val visualizer = file("app/src/main/java/com/music/myusiq/ui/components/VisualizerStudioBottomSheet.kt").readText()
        assertTrue(visualizer.contains("R.string.a11y_visualizer_preview"))
        val dialog = file("app/src/main/res/layout/dialog_visualizer_studio.xml").readText()
        assertTrue(dialog.contains("android:contentDescription=\"@string/a11y_visualizer_preview\""))
    }

    private fun file(path: String): File {
        val candidates = listOf(File(path), File("../$path"))
        return candidates.firstOrNull { it.exists() }
            ?: error("Missing file: $path (checked ${candidates.map { it.absolutePath }})")
    }
}
