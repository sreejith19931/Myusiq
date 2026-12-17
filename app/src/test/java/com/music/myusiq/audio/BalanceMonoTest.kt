package com.music.myusiq.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Balance and mono math, the PCM processor, and the wiring. */
class BalanceMonoTest {

    @Test
    fun `balance is clamped and snapped to slider steps`() {
        assertEquals(-1f, BalanceMonoMath.sanitizeBalance(-9f), 0.0001f)
        assertEquals(1f, BalanceMonoMath.sanitizeBalance(9f), 0.0001f)
        assertEquals(0f, BalanceMonoMath.sanitizeBalance(Float.NaN), 0.0001f)
        assertEquals(0.5f, BalanceMonoMath.snapBalance(0.51f), 0.0001f)
        assertEquals(0f, BalanceMonoMath.snapBalance(0f), 0.0001f)
        for (i in 0..BalanceMonoMath.BALANCE_STEPS) {
            val v = BalanceMonoMath.MIN_BALANCE + i * BalanceMonoMath.BALANCE_STEP
            val snapped = BalanceMonoMath.snapBalance(v)
            assertTrue("$v snapped to $snapped", abs(snapped - v) < 0.001f)
            assertTrue(snapped in BalanceMonoMath.MIN_BALANCE..BalanceMonoMath.MAX_BALANCE)
        }
    }

    @Test
    fun `centre leaves both channels at full gain`() {
        assertEquals(1f to 1f, BalanceMonoMath.gains(0f))
        assertEquals(1f to 0f, BalanceMonoMath.gains(-1f))
        assertEquals(0f to 1f, BalanceMonoMath.gains(1f))
        val (l, r) = BalanceMonoMath.gains(0.3f)
        assertEquals(0.7f, l, 0.0001f)
        assertEquals(1f, r, 0.0001f)
    }

    @Test
    fun `defaults are inactive and mono mixes the average`() {
        assertFalse(BalanceMonoMath.isActive(0f, false))
        assertTrue(BalanceMonoMath.isActive(0f, true))
        assertTrue(BalanceMonoMath.isActive(-0.4f, false))
        val (l, r) = BalanceMonoMath.processStereo(0.8f, -0.2f, 0f, true)
        assertEquals(0.3f, l, 0.0001f)
        assertEquals(0.3f, r, 0.0001f)
        val (ml, mr) = BalanceMonoMath.processStereo(0.8f, -0.2f, 1f, true)
        assertEquals(0f, ml, 0.0001f)
        assertEquals(0.3f, mr, 0.0001f)
    }

    @Test
    fun `hot samples clip instead of wrapping`() {
        val (l, r) = BalanceMonoMath.processStereo(1.5f, -1.5f, 0f, false)
        assertEquals(1f, l, 0.0001f)
        assertEquals(-1f, r, 0.0001f)
        val (ml, mr) = BalanceMonoMath.processStereo(1f, 1f, -1f, false)
        assertEquals(1f, ml, 0.0001f)
        assertEquals(0f, mr, 0.0001f)
    }

    @Test
    fun `processor passes 16-bit PCM through untouched at defaults`() {
        val processor = BalanceMonoProcessor { BalanceMonoConfig(0f, false) }
        val format = AudioFormat(48000, 2, C.ENCODING_PCM_16BIT)
        processor.configure(format)
        // Stays in the Media3 active chain so live changes apply; defaults pass through.
        assertTrue(processor.isActive)
        val input = shortBuffer(1000, 3000, -500, 700)
        processor.queueInput(input)
        val out = processor.output
        assertEquals(4, out.remaining() / 2)
        val shorts = out.asShortBuffer()
        assertEquals(1000.toShort(), shorts.get())
        assertEquals(3000.toShort(), shorts.get())
        assertEquals((-500).toShort(), shorts.get())
        assertEquals(700.toShort(), shorts.get())
    }

    @Test
    fun `processor applies 16-bit balance and mono`() {
        val mono = BalanceMonoProcessor { BalanceMonoConfig(0f, true) }
        mono.configure(AudioFormat(44100, 2, C.ENCODING_PCM_16BIT))
        mono.queueInput(shortBuffer(1000, 3000))
        val monoOut = mono.output.asShortBuffer()
        assertEquals(2000.toShort(), monoOut.get())
        assertEquals(2000.toShort(), monoOut.get())

        val left = BalanceMonoProcessor { BalanceMonoConfig(1f, false) }
        left.configure(AudioFormat(44100, 2, C.ENCODING_PCM_16BIT))
        left.queueInput(shortBuffer(1000, 3000, 500, 500))
        val leftOut = left.output.asShortBuffer()
        assertEquals(0.toShort(), leftOut.get())
        assertEquals(3000.toShort(), leftOut.get())
        assertEquals(0.toShort(), leftOut.get())
        assertEquals(500.toShort(), leftOut.get())
    }

    @Test
    fun `processor handles float PCM and leaves mono input alone`() {
        val mono = BalanceMonoProcessor { BalanceMonoConfig(0f, true) }
        mono.configure(AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT))
        mono.queueInput(floatBuffer(0.5f, -0.25f))
        val out = mono.output.asFloatBuffer()
        assertEquals(0.125f, out.get(), 0.0001f)
        assertEquals(0.125f, out.get(), 0.0001f)

        val oneChannel = BalanceMonoProcessor { BalanceMonoConfig(1f, true) }
        oneChannel.configure(AudioFormat(48000, 1, C.ENCODING_PCM_16BIT))
        oneChannel.queueInput(shortBuffer(1234, -1234))
        val single = oneChannel.output.asShortBuffer()
        assertEquals(1234.toShort(), single.get())
        assertEquals((-1234).toShort(), single.get())
    }

    @Test
    fun `the sink chain, store and settings screen carry both controls`() {
        val chain = source("app/src/main/java/com/music/myusiq/audio/PlaybackAudioChain.kt")
        assertTrue(chain.contains("ParametricEqProcessor(),"))
        assertTrue(chain.contains("BalanceMonoProcessor(),"))
        val service = source("app/src/main/java/com/music/myusiq/service/PlaybackService.kt")
        assertTrue(service.contains("setAudioProcessors(PlaybackAudioChain.createProcessors())"))
        assertTrue(service.contains("BalanceMonoStore.load(this)"))
        val app = source("app/src/main/java/com/music/myusiq/MainApplication.kt")
        assertTrue(app.contains("BalanceMonoStore.attach(this)"))
        val prefs = source("app/src/main/java/com/music/myusiq/utils/MyusiqPrefs.kt")
        assertTrue(prefs.contains("KEY_AUDIO_BALANCE = \"audio_balance\""))
        assertTrue(prefs.contains("KEY_AUDIO_MONO = \"audio_mono\""))
        val fragment = source("app/src/main/java/com/music/myusiq/ui/AudioSettingsFragment.kt")
        assertTrue(fragment.contains("R.id.sliderBalance"))
        assertTrue(fragment.contains("R.id.switchMono"))
        assertTrue(fragment.contains("BalanceMonoStore.setBalance("))
        assertTrue(fragment.contains("BalanceMonoStore.setMono("))
        val layout = source("app/src/main/res/layout/fragment_settings_audio.xml")
        assertTrue(layout.contains("@+id/sliderBalance"))
        assertTrue(layout.contains("@+id/tvBalanceValue"))
        assertTrue(layout.contains("@+id/switchMono"))
        for (dir in listOf("values", "values-hi", "values-ta", "values-ml")) {
            val strings = source("app/src/main/res/$dir/strings.xml")
            assertTrue("$dir needs balance text", strings.contains("name=\"audio_balance\""))
            assertTrue("$dir needs mono text", strings.contains("name=\"audio_mono\""))
        }
    }

    private fun shortBuffer(vararg samples: Int): ByteBuffer {
        val buf = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { buf.putShort(it.toShort()) }
        buf.flip()
        return buf
    }

    private fun floatBuffer(vararg samples: Float): ByteBuffer {
        val buf = ByteBuffer.allocateDirect(samples.size * 4).order(ByteOrder.nativeOrder())
        samples.forEach { buf.putFloat(it) }
        buf.flip()
        return buf
    }

    private fun source(path: String): String {
        val f = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
        return f.readText()
    }
}
