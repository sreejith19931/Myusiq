package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wiring checks for the trimmer zoom above 4x fix: the waveform must have a
 * pan gesture that is not limited by zoom level, and the screen must have a
 * seek bar whose mapping covers the whole song at every zoom level.
 */
class TrimmerZoomSeekContractTest {

    private fun file(path: String): File = File(path).let { if (it.exists()) it else File("../$path") }
    private fun read(path: String): String = file(path).readText().replace("\r\n", "\n")

    private val fragment by lazy { read("app/src/main/java/com/music/myusiq/ui/AudioTrimmerFragment.kt") }
    private val view by lazy { read("app/src/main/java/com/music/myusiq/ui/components/TrimmerWaveformView.kt") }
    private val layout by lazy { read("app/src/main/res/layout/fragment_audio_trimmer.xml") }

    @Test
    fun `waveform has a horizontal pan gesture that runs at every zoom level`() {
        assertTrue(view.contains("onViewportChangedListener"))
        assertTrue(view.contains("TrimmerMath.panRange(downZoomFromMs, span, deltaMs, durationMs)"))
        assertTrue(view.contains("private var panning = false"))
        // Panning is driven by the drag distance only; no zoom-level cutoff exists.
        assertFalse(view.contains("zoomLevel"))
        assertFalse(view.contains("<= 4f"))
        assertFalse(view.contains("< 4"))
    }

    @Test
    fun `tapping the waveform still seeks, and a pan does not seek`() {
        assertTrue(view.contains("val wasDraggingHandle = activeDraggingHandle != null"))
        assertTrue(view.contains("else if (event.action == MotionEvent.ACTION_UP && !wasPanning)"))
        assertTrue(view.contains("onSeekListener?.invoke(xToTime(event.x))"))
        assertTrue(view.contains("performClick()"))
        // The old code seeked on ACTION_DOWN, which would fight the pan gesture.
        assertFalse(view.contains("val time = xToTime(touchX)"))
    }

    @Test
    fun `zoom uses shared math with no fixed 4x or 1000ms cutoff`() {
        assertTrue(fragment.contains("TrimmerMath.clampZoomLevel(zoomLevel)"))
        assertTrue(fragment.contains("TrimmerMath.zoomSpan(durationMs, zoomLevel)"))
        assertTrue(fragment.contains("TrimmerMath.zoomRangeAround(center, span, durationMs)"))
        assertTrue(fragment.contains("TrimmerMath.MAX_ZOOM"))
        assertTrue(fragment.contains("zoomLevel < TrimmerMath.MAX_ZOOM"))
        assertFalse(fragment.contains("zoomToMs - zoomFromMs < 1000f"))
        assertFalse(fragment.contains("zoomLevel < 16f"))
        assertFalse(fragment.contains("if (zoomLevel <= 4f"))
        // The reset button shows its value from the first frame.
        assertTrue(fragment.contains("btnZoomReset?.text = \"1x\""))
    }

    @Test
    fun `seek bar exists in the trimmer layout and spans the whole song`() {
        assertTrue(layout.contains("@+id/seekBarTrim"))
        assertTrue(layout.contains("com.google.android.material.slider.Slider"))
        assertTrue(layout.contains("android:valueFrom=\"0.0\""))
        assertTrue(layout.contains("android:valueTo=\"1.0\""))
        assertTrue(layout.contains("@string/a11y_seek_bar"))
    }

    @Test
    fun `seek bar drag moves the playhead, follows the waveform and starts playback`() {
        assertTrue(fragment.contains("seekBarTrim?.addOnChangeListener"))
        assertTrue(fragment.contains("seekBarTrim?.addOnSliderTouchListener"))
        assertTrue(fragment.contains("Slider.OnSliderTouchListener"))
        assertTrue(fragment.contains("TrimmerMath.timeForSeekFraction(value, durationMs)"))
        assertTrue(fragment.contains("TrimmerMath.ensureVisible(zoomFromMs, span, timeMs, durationMs)"))
        assertTrue(fragment.contains("followSeek(seekTime)"))
        assertTrue(fragment.contains("localPlayer?.seekTo(seekTime.toLong())"))
        assertTrue(fragment.contains("localPlayer?.play()"))
        // The seek bar is kept in step with the player, but not while the user drags it.
        assertTrue(fragment.contains("if (!userSeeking && seekBarTrim != null)"))
        assertTrue(fragment.contains("TrimmerMath.fractionForTime(player.currentPosition.toFloat(), durationMs)"))
        assertTrue(fragment.contains("if (!fromUser) return@addOnChangeListener"))
    }

    @Test
    fun `handles still drag after the viewport changes`() {
        assertTrue(view.contains("DragHandle.START ->"))
        assertTrue(view.contains("DragHandle.END ->"))
        assertTrue(view.contains("TrimmerMath.MIN_SELECTION_MS"))
        assertTrue(view.contains("onRangeChangedListener?.invoke(selectionStartMs, selectionEndMs)"))
        // Handle positions are computed from the live window, so panning moves the hit test with them.
        assertTrue(view.contains("TrimmerMath.xForTime(timeMs, w, window)"))
    }
}
