package com.music.myusiq.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import com.google.common.collect.ImmutableList
import com.music.myusiq.service.PlaybackSessionCommands
import com.music.myusiq.testutil.FakePrefsContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Runs the exact processor chain the playback service gives to
 * DefaultAudioSink through Media3's own [AudioProcessingPipeline]. This is the
 * same pipeline DefaultAudioSink builds from the configured AudioProcessors,
 * including the flush that happens at stream start and on seeks/track changes.
 */
class PlaybackChainRuntimeTest {

    private val format = AudioFormat(48000, 2, C.ENCODING_PCM_16BIT)

    @Before
    fun setUp() {
        resetStores()
    }

    @After
    fun tearDown() {
        resetStores()
    }

    private fun resetStores() {
        PlaybackAudioChain.restore()
        val fake = FakePrefsContext()
        val ctx = fake.context
        BalanceMonoStore.attach(ctx)
        BalanceMonoStore.setBalance(ctx, 0f)
        BalanceMonoStore.setMono(ctx, false)
        ParametricEqStore.attach(ctx)
        for (route in 0 until ParametricEqStore.ROUTE_COUNT) {
            ParametricEqStore.selectRoute(ctx, route)
            ParametricEqStore.setEnabled(ctx, false)
            ParametricEqStore.setPreamp(ctx, 0.0)
        }
        ParametricEqStore.selectRoute(ctx, 0)
    }

    @Test
    fun `the sink chain uses both production processors`() {
        val chain = PlaybackAudioChain.createProcessors()
        assertTrue(chain.any { it is ParametricEqProcessor })
        assertTrue(chain.any { it is BalanceMonoProcessor })
        val service = source("app/src/main/java/com/music/myusiq/service/PlaybackService.kt")
        assertTrue(service.contains(".setAudioProcessors(PlaybackAudioChain.createProcessors())"))
        assertTrue(service.contains(".setEnableAudioOutputPlaybackParameters(false)"))
    }

    @Test
    fun `balance and mono work through the real sink pipeline and after a flush`() {
        val fake = FakePrefsContext()
        val ctx = fake.context
        BalanceMonoStore.attach(ctx)
        BalanceMonoStore.setMono(ctx, true)

        val pipeline = newPipeline()
        pipeline.configure(format)
        // DefaultAudioSink flushes right after configure and again on seeks/track changes.
        pipeline.flush(StreamMetadata.DEFAULT)
        pipeline.queueInput(shortBuffer(1000, 3000))
        assertEquals(listOf(2000, 2000), drain(pipeline).map { it.toInt() })

        pipeline.flush(StreamMetadata.DEFAULT)
        pipeline.queueInput(shortBuffer(400, 200))
        assertEquals(listOf(300, 300), drain(pipeline).map { it.toInt() })
    }

    @Test
    fun `turning balance on during playback takes effect without another flush`() {
        val fake = FakePrefsContext()
        val ctx = fake.context
        BalanceMonoStore.attach(ctx)
        BalanceMonoStore.setBalance(ctx, 0f)
        BalanceMonoStore.setMono(ctx, false)

        val pipeline = newPipeline()
        pipeline.configure(format)
        pipeline.flush(StreamMetadata.DEFAULT) // both effects are off at this flush

        pipeline.queueInput(shortBuffer(1000, 3000))
        assertEquals(listOf(1000, 3000), drain(pipeline).map { it.toInt() })

        BalanceMonoStore.setBalance(ctx, 1f)
        pipeline.queueInput(shortBuffer(1000, 3000))
        assertEquals(listOf(0, 3000), drain(pipeline).map { it.toInt() })

        BalanceMonoStore.setBalance(ctx, -1f)
        pipeline.queueInput(shortBuffer(1000, 3000))
        assertEquals(listOf(1000, 0), drain(pipeline).map { it.toInt() })

        BalanceMonoStore.setBalance(ctx, 0f)
        BalanceMonoStore.setMono(ctx, true)
        pipeline.queueInput(shortBuffer(1000, 3000))
        assertEquals(listOf(2000, 2000), drain(pipeline).map { it.toInt() })
    }

    @Test
    fun `parametric EQ preset changes samples live and across flushes`() {
        val fake = FakePrefsContext()
        val ctx = fake.context
        ParametricEqStore.attach(ctx)
        ParametricEqStore.selectRoute(ctx, 0)
        ParametricEqStore.setEnabled(ctx, true)
        ParametricEqStore.setPreamp(ctx, 0.0)
        var band = ParametricEqStore.Band(1000.0, 6.0, 1.4)
        val processor = ParametricEqProcessor {
            val enabled = ParametricEqStore.enabled
            ParametricEqStore.Snapshot(
                enabled = enabled,
                bands = if (enabled) listOf(band) else emptyList(),
                preampDb = ParametricEqStore.preampDb,
                version = ParametricEqStore.configVersion,
            )
        }

        val tone = toneSamples()
        val inputPeak = tone.maxOf { abs(it.toInt()) }

        val pipeline = AudioProcessingPipeline(
            ImmutableList.of(processor, BalanceMonoProcessor())
        )
        pipeline.configure(format)
        pipeline.flush(StreamMetadata.DEFAULT)
        pipeline.queueInput(shortBuffer(tone))
        val boostedPeak = peakOf(drain(pipeline))
        assertTrue("boosted peak $boostedPeak must exceed input $inputPeak", boostedPeak > inputPeak * 3 / 2)

        // Track change / seek flushes the sink; the EQ must keep working.
        pipeline.flush(StreamMetadata.DEFAULT)
        pipeline.queueInput(shortBuffer(tone))
        val afterFlushPeak = peakOf(drain(pipeline))
        assertTrue("after-flush peak $afterFlushPeak must exceed input $inputPeak", afterFlushPeak > inputPeak * 3 / 2)

        // Switching to a cut preset mid-stream applies at once.
        band = ParametricEqStore.Band(1000.0, -6.0, 1.4)
        ParametricEqStore.setPreamp(ctx, -6.0)
        pipeline.queueInput(shortBuffer(tone))
        val quietPeak = peakOf(drain(pipeline))
        assertTrue("quiet peak $quietPeak must be below input $inputPeak", quietPeak < inputPeak * 3 / 4)
    }

    @Test
    fun `per-output PEQ profiles drive the live sink chain`() {
        val fake = FakePrefsContext()
        val ctx = fake.context
        ParametricEqStore.attach(ctx)
        val flatBand = ParametricEqStore.Band(1000.0, 0.0, 1.4)
        // Speaker: 0 dB, wired: -6 dB, Bluetooth: +6 dB, each own route profile.
        ParametricEqStore.selectRoute(ctx, 0)
        ParametricEqStore.setEnabled(ctx, true)
        ParametricEqStore.setPreamp(ctx, 0.0)
        ParametricEqStore.selectRoute(ctx, 1)
        ParametricEqStore.setEnabled(ctx, true)
        ParametricEqStore.setPreamp(ctx, -6.0)
        ParametricEqStore.selectRoute(ctx, 2)
        ParametricEqStore.setEnabled(ctx, true)
        ParametricEqStore.setPreamp(ctx, 6.0)
        val processor = ParametricEqProcessor {
            val enabled = ParametricEqStore.enabled
            ParametricEqStore.Snapshot(
                enabled = enabled,
                bands = if (enabled) listOf(flatBand) else emptyList(),
                preampDb = ParametricEqStore.preampDb,
                version = ParametricEqStore.configVersion,
            )
        }

        val pipeline = AudioProcessingPipeline(
            ImmutableList.of(processor, BalanceMonoProcessor())
        )
        pipeline.configure(format)
        pipeline.flush(StreamMetadata.DEFAULT)
        val tone = toneSamples()

        fun peakFor(route: Int): Int {
            ParametricEqStore.selectRoute(ctx, route)
            pipeline.queueInput(shortBuffer(tone))
            return peakOf(drain(pipeline))
        }

        val speaker = peakFor(0)
        val wired = peakFor(1)
        val bluetooth = peakFor(2)
        assertTrue("wired $wired must be quieter than speaker $speaker", wired < speaker * 3 / 4)
        assertTrue("bluetooth $bluetooth must be louder than speaker $speaker", bluetooth > speaker * 5 / 4)
    }

    @Test
    fun `unsupported PCM encodings pass through without throwing`() {
        val format24 = AudioFormat(48000, 2, C.ENCODING_PCM_24BIT)
        val eq = ParametricEqProcessor {
            ParametricEqStore.Snapshot(true, listOf(ParametricEqStore.Band(1000.0, 6.0, 1.4)), 0.0, 1L)
        }
        val bm = BalanceMonoProcessor { BalanceMonoConfig(0f, true) }
        assertEquals(format24, eq.configure(format24))
        assertEquals(format24, bm.configure(format24))
        val bytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)
        val inEq = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).apply { flip() }
        eq.queueInput(inEq)
        val outEq = ByteArray(eq.output.remaining())
        eq.output.get(outEq)
        assertTrue(bytes.contentEquals(outEq))
        val inBm = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).apply { flip() }
        bm.queueInput(inBm)
        val outBm = ByteArray(bm.output.remaining())
        bm.output.get(outBm)
        assertTrue(bytes.contentEquals(outBm))
    }

    @Test
    fun `very low sample rates pass through without throwing`() {
        val low = AudioFormat(2, 2, C.ENCODING_PCM_16BIT)
        val eq = ParametricEqProcessor {
            ParametricEqStore.Snapshot(true, listOf(ParametricEqStore.Band(1000.0, 6.0, 1.4)), 0.0, 1L)
        }
        assertEquals(low, eq.configure(low))
        eq.queueInput(shortBuffer(1000, 3000))
        val out = eq.output.asShortBuffer()
        assertEquals(1000.toShort(), out.get())
        assertEquals(3000.toShort(), out.get())
    }

    @Test
    fun `a throwing config provider falls back to pass-through`() {
        val eq = ParametricEqProcessor { throw IllegalStateException("bad config") }
        eq.configure(format)
        eq.queueInput(shortBuffer(1000, 3000))
        val eqOut = eq.output.asShortBuffer()
        assertEquals(1000.toShort(), eqOut.get())
        assertEquals(3000.toShort(), eqOut.get())
        // Stays pass-through on later buffers.
        eq.queueInput(shortBuffer(400, 200))
        val eqOut2 = eq.output.asShortBuffer()
        assertEquals(400.toShort(), eqOut2.get())
        assertEquals(200.toShort(), eqOut2.get())

        val bm = BalanceMonoProcessor { throw IllegalStateException("bad config") }
        bm.configure(format)
        bm.queueInput(shortBuffer(1000, 3000))
        val bmOut = bm.output.asShortBuffer()
        assertEquals(1000.toShort(), bmOut.get())
        assertEquals(3000.toShort(), bmOut.get())
    }

    @Test
    fun `bad band values are sanitized and never throw`() {
        val eq = ParametricEqProcessor {
            ParametricEqStore.Snapshot(
                enabled = true,
                bands = listOf(ParametricEqStore.Band(Double.NaN, Double.POSITIVE_INFINITY, Double.NaN)),
                preampDb = Double.NaN,
                version = 1L,
            )
        }
        val floatFormat = AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT)
        eq.configure(floatFormat)
        val buf = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder())
        buf.putFloat(0.5f)
        buf.putFloat(-0.5f)
        buf.flip()
        eq.queueInput(buf)
        val out = eq.output.asFloatBuffer()
        val l = out.get()
        val r = out.get()
        assertTrue("left $l must be finite", l.isFinite())
        assertTrue("right $r must be finite", r.isFinite())
    }

    @Test
    fun `bypass makes the whole chain pass audio through`() {
        val fake = FakePrefsContext()
        val ctx = fake.context
        BalanceMonoStore.attach(ctx)
        BalanceMonoStore.setMono(ctx, true)
        ParametricEqStore.attach(ctx)
        ParametricEqStore.selectRoute(ctx, 0)
        ParametricEqStore.setEnabled(ctx, true)
        ParametricEqStore.setPreamp(ctx, 0.0)
        val pipeline = newPipeline()
        pipeline.configure(format)
        pipeline.flush(StreamMetadata.DEFAULT)
        try {
            assertTrue(PlaybackAudioChain.hasActiveEffects())
            PlaybackAudioChain.bypass()
            assertTrue(!PlaybackAudioChain.hasActiveEffects())
            pipeline.queueInput(shortBuffer(1000, 3000))
            assertEquals(listOf(1000, 3000), drain(pipeline).map { it.toInt() })
        } finally {
            PlaybackAudioChain.restore()
        }
    }

    @Test
    fun `the settings refresh command is advertised and wired to pitch updates`() {
        assertTrue(
            PlaybackSessionCommands.TRUSTED_CUSTOM_ACTIONS
                .contains(PlaybackSessionCommands.ACTION_REFRESH_SETTINGS)
        )
        assertEquals("REFRESH_SETTINGS", PlaybackSessionCommands.ACTION_REFRESH_SETTINGS)
        val service = source("app/src/main/java/com/music/myusiq/service/PlaybackService.kt")
        assertTrue(service.contains("PlaybackSessionCommands.TRUSTED_CUSTOM_ACTIONS.forEach"))
        assertTrue(service.contains("\"REFRESH_SETTINGS\" -> {\n                        refreshLiveAudioSettings()"))
        assertTrue(service.contains("applyPlaybackTuning()"))
        val vm = source("app/src/main/java/com/music/myusiq/ui/viewmodels/PlaybackViewModel.kt")
        assertTrue(vm.contains("PlaybackSessionCommands.ACTION_REFRESH_SETTINGS"))
    }

    private fun newPipeline(): AudioProcessingPipeline =
        AudioProcessingPipeline(ImmutableList.copyOf(PlaybackAudioChain.createProcessors()))

    /** Copies the pipeline output out and marks it drained, like the audio sink does. */
    private fun drain(pipeline: AudioProcessingPipeline): ShortArray {
        val out = pipeline.getOutput()
        val view = out.slice().order(ByteOrder.nativeOrder()).asShortBuffer()
        val samples = ShortArray(view.remaining())
        view.get(samples)
        out.position(out.limit())
        return samples
    }

    private fun peakOf(samples: ShortArray): Int = samples.maxOf { abs(it.toInt()) }

    private fun shortBuffer(vararg samples: Int): ByteBuffer =
        shortBuffer(samples.map { it.toShort() }.toShortArray())

    private fun shortBuffer(samples: ShortArray): ByteBuffer {
        val buf = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { buf.putShort(it) }
        buf.flip()
        return buf
    }

    /** 1 kHz stereo tone at 48 kHz; the peaking band is centred on it. */
    private fun toneSamples(): ShortArray {
        val frames = 480
        return ShortArray(frames * 2) { i ->
            val frame = i / 2
            (12000.0 * sin(2.0 * PI * 1000.0 * frame / 48000.0)).toInt().toShort()
        }
    }

    private fun source(path: String): String {
        val f = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
        return f.readText().replace("\r\n", "\n")
    }
}
