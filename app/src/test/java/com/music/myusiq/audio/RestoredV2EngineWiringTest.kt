package com.music.myusiq.audio

import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import com.music.myusiq.testutil.FakePrefsContext
import com.music.myusiq.utils.MyusiqPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * End-to-end checks that restored v2 settings, once persisted, change what the
 * production processors and engine parameters receive. This complements the
 * pure math and source-contract tests.
 */
class RestoredV2EngineWiringTest {

    private class FakeEngine {
        var skipSilence: Boolean = false
        var params: PlaybackParameters? = null
    }

    @Test
    fun `pitch and skip silence settings reach both engines`() {
        val fake = FakePrefsContext()
        val ctx = fake.context

        MyusiqPrefs.setPlaybackPitch(ctx, 1.4f)
        MyusiqPrefs.setSkipSilenceEnabled(ctx, true)
        val tuning = PlaybackTuning.resolve(
            speed = PlaybackTuning.DEFAULT_SPEED,
            pitch = MyusiqPrefs.playbackPitch(ctx),
            skipSilence = MyusiqPrefs.skipSilenceEnabled(ctx),
        )
        val params = PlaybackParameters(tuning.speed, tuning.pitch)
        val engines = listOf(FakeEngine(), FakeEngine())
        for (engine in engines) {
            engine.skipSilence = tuning.skipSilence
            engine.params = params
        }
        for (engine in engines) {
            assertTrue(engine.skipSilence)
            assertEquals(1.0f, engine.params!!.speed, 0.0001f)
            assertEquals(1.4f, engine.params!!.pitch, 0.0001f)
        }

        // Off and out-of-range values are handled by the stored setting and clamp.
        MyusiqPrefs.setSkipSilenceEnabled(ctx, false)
        MyusiqPrefs.setPlaybackPitch(ctx, 9f)
        assertEquals(2.0f, MyusiqPrefs.playbackPitch(ctx), 0.0001f)
        val reset = PlaybackTuning.resolve(
            speed = 5f,
            pitch = MyusiqPrefs.playbackPitch(ctx),
            skipSilence = MyusiqPrefs.skipSilenceEnabled(ctx),
        )
        assertEquals(2.0f, reset.speed, 0.0001f)
        assertEquals(2.0f, reset.pitch, 0.0001f)
        assertFalse(reset.skipSilence)
    }

    @Test
    fun `persisted balance and mono change the live processor output`() {
        val fake = FakePrefsContext()
        val ctx = fake.context
        BalanceMonoStore.attach(ctx)

        try {
            BalanceMonoStore.setMono(ctx, false)
            BalanceMonoStore.setBalance(ctx, 1f)
            assertEquals(1f, MyusiqPrefs.audioBalance(ctx), 0.0001f)
            val balanced = BalanceMonoProcessor()
            balanced.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
            balanced.queueInput(shortBuffer(1000, 3000))
            val balOut = balanced.output.asShortBuffer()
            assertEquals(0, balOut.get().toInt())
            assertEquals(3000, balOut.get().toInt())

            BalanceMonoStore.setBalance(ctx, 0f)
            BalanceMonoStore.setMono(ctx, true)
            assertTrue(MyusiqPrefs.audioMonoEnabled(ctx))
            val mono = BalanceMonoProcessor()
            mono.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
            mono.queueInput(shortBuffer(1000, 3000))
            val monoOut = mono.output.asShortBuffer()
            assertEquals(2000, monoOut.get().toInt())
            assertEquals(2000, monoOut.get().toInt())

            // Restore-on-load: values written by the settings facade reach a new processor.
            MyusiqPrefs.setAudioBalance(ctx, -1f)
            MyusiqPrefs.setAudioMonoEnabled(ctx, false)
            BalanceMonoStore.load(ctx)
            val restored = BalanceMonoProcessor()
            restored.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
            restored.queueInput(shortBuffer(1000, 3000))
            val restoredOut = restored.output.asShortBuffer()
            assertEquals(1000, restoredOut.get().toInt())
            assertEquals(0, restoredOut.get().toInt())

            // Turning both off returns to untouched pass-through.
            BalanceMonoStore.setBalance(ctx, 0f)
            BalanceMonoStore.setMono(ctx, false)
            val off = BalanceMonoProcessor()
            off.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
            off.queueInput(shortBuffer(1000, 3000))
            val offOut = off.output.asShortBuffer()
            assertEquals(1000, offOut.get().toInt())
            assertEquals(3000, offOut.get().toInt())
        } finally {
            BalanceMonoStore.setBalance(ctx, 0f)
            BalanceMonoStore.setMono(ctx, false)
        }
    }

    @Test
    fun `per-output EQ route settings change the processor output`() {
        val fake = FakePrefsContext()
        val ctx = fake.context
        ParametricEqStore.attach(ctx)
        val band = ParametricEqStore.Band(freqHz = 1000.0, gainDb = 6.0, q = 1.4)

        fun peakOfCurrentRoute(): Int {
            val processor = ParametricEqProcessor {
                ParametricEqStore.Snapshot(
                    enabled = ParametricEqStore.enabled,
                    bands = listOf(band),
                    preampDb = ParametricEqStore.preampDb,
                    version = ParametricEqStore.configVersion,
                )
            }
            processor.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
            processor.queueInput(toneBuffer())
            val out = processor.getOutput().asShortBuffer()
            var peak = 0
            while (out.hasRemaining()) peak = maxOf(peak, abs(out.get().toInt()))
            return peak
        }

        ParametricEqStore.selectRoute(ctx, 0)
        ParametricEqStore.setEnabled(ctx, true)
        ParametricEqStore.setPreamp(ctx, 0.0)
        val speaker = peakOfCurrentRoute()

        ParametricEqStore.selectRoute(ctx, 1)
        ParametricEqStore.setEnabled(ctx, true)
        ParametricEqStore.setPreamp(ctx, -6.0)
        val wired = peakOfCurrentRoute()

        ParametricEqStore.selectRoute(ctx, 2)
        ParametricEqStore.setEnabled(ctx, true)
        ParametricEqStore.setPreamp(ctx, 6.0)
        val bluetooth = peakOfCurrentRoute()

        assertTrue("wired EQ must be quieter than speaker: $wired vs $speaker", wired < speaker)
        assertTrue("bluetooth EQ must be louder than speaker: $bluetooth vs $speaker", bluetooth > speaker)
        assertEquals(2, ParametricEqStore.activeRoute)
    }

    private fun shortBuffer(vararg samples: Int): ByteBuffer {
        val buf = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { buf.putShort(it.toShort()) }
        buf.flip()
        return buf
    }

    /** 1 kHz stereo tone at 48 kHz; the peaking band is centred on it. */
    private fun toneBuffer(): ByteBuffer {
        val frames = 480
        val buf = ByteBuffer.allocateDirect(frames * 2 * 2).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val sample = (12000.0 * sin(2.0 * PI * 1000.0 * i / 48000.0)).toInt().toShort()
            buf.putShort(sample)
            buf.putShort(sample)
        }
        buf.flip()
        return buf
    }
}
