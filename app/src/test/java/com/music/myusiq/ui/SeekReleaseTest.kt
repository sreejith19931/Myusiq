package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The seek bar called back on every finger move, so playback stuttered and the
 * audio chased the finger. The seek must happen once, on release.
 */
class SeekReleaseTest {

    private val source = file("app/src/main/java/com/music/myusiq/ui/components/AnimatedWaveSeekBar.kt").readText()

    @Test
    fun `dragging only moves the preview`() {
        val touch = block("private fun handleTouch(")
        assertFalse("handleTouch seeks while dragging", touch.contains("onSeekBarChangeListener"))
    }

    @Test
    fun `the seek happens on release`() {
        val up = block("MotionEvent.ACTION_UP -> {")
        assertTrue("release must seek", up.contains("onSeekBarChangeListener?.invoke(progress)"))
        val cancel = block("MotionEvent.ACTION_CANCEL -> {")
        assertFalse("a cancelled touch must not seek", cancel.contains("onSeekBarChangeListener"))
    }

    private fun block(marker: String): String {
        val start = source.indexOf(marker)
        assertTrue("$marker is missing", start >= 0)
        val end = source.indexOf("\n            }", start).let { if (it < 0) source.length else it }
        return source.substring(start, end)
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File("../$path")
}
