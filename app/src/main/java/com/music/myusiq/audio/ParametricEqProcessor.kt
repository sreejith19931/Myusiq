package com.music.myusiq.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * True parametric EQ as a media3 [AudioProcessor]: a chain of RBJ peaking
 * biquads applied to decoded PCM inside the ExoPlayer audio sink, before it
 * reaches the platform equalizer/effects. Supports live band edits and a
 * global preamp (AutoEQ exports usually carry one).
 *
 * The band configuration lives in [ParametricEqStore] so the UI can edit it
 * live; this instance just follows the store's config version.
 *
 * Media3 checks [isActive] only when it builds its active chain for a stream
 * (configure/flush: start of a track, seek, speed or pitch change). A processor
 * that reported itself inactive while the EQ was off would be left out of the
 * chain for the whole track, so a preset turned on mid-track would do nothing.
 * This processor therefore stays active once configured and checks the live
 * config on every buffer in [queueInput], copying the PCM unchanged while the
 * EQ is off or has no bands.
 */
@OptIn(UnstableApi::class)
class ParametricEqProcessor(
    private val configProvider: () -> ParametricEqStore.Snapshot = { ParametricEqStore.snapshot() },
) : AudioProcessor {

    private var inputEnded = false
    private var buffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    private var outputBuffer: ByteBuffer = buffer
    private var format: AudioFormat = AudioFormat.NOT_SET
    private var processingSupported = false
    private var failed = false

    // Per-channel biquad state: [channel][band * 4 + x1/x2/y1/y2]
    private var channelStates: Array<DoubleArray> = emptyArray()

    // Coefficient snapshot
    private var coeffVersionSeen = -1L
    private var coeffSampleRate = -1
    private var bandB0 = DoubleArray(0)
    private var bandB1 = DoubleArray(0)
    private var bandB2 = DoubleArray(0)
    private var bandA1 = DoubleArray(0)
    private var bandA2 = DoubleArray(0)
    private var preampGain = 1.0

    override fun configure(inputAudioFormat: AudioFormat): AudioFormat {
        // Never throw for an unusual PCM format: an unsupported format is
        // passed through untouched so one effect cannot fail the audio sink.
        val encoding = inputAudioFormat.encoding
        processingSupported = (encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT) &&
            inputAudioFormat.sampleRate >= 4 &&
            inputAudioFormat.channelCount in 1..32
        failed = false
        format = inputAudioFormat
        return inputAudioFormat
    }

    override fun isActive(): Boolean = format != AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val activeFormat = format
        if (failed || !processingSupported || activeFormat == AudioFormat.NOT_SET) {
            copyThrough(inputBuffer)
            return
        }
        val start = inputBuffer.position()
        try {
            val config = if (PlaybackAudioChain.isBypassed()) null else configProvider()
            if (config == null || !config.enabled || config.bands.isEmpty()) {
                copyThrough(inputBuffer)
                return
            }
            val frameBytes = activeFormat.bytesPerFrame
            if (frameBytes <= 0) {
                copyThrough(inputBuffer)
                return
            }
            val remainingBytes = inputBuffer.remaining()
            val frames = remainingBytes / frameBytes
            if (frames == 0) {
                copyThrough(inputBuffer)
                return
            }

            val liveConfig = config!!
            ensureCoefficients(activeFormat.sampleRate, liveConfig)
            ensureChannelStates(activeFormat.channelCount)

            buffer = ensureCapacity(remainingBytes)

            val channels = activeFormat.channelCount
            val bandCount = bandB0.size
            val isFloat = activeFormat.encoding == C.ENCODING_PCM_FLOAT

            if (isFloat) {
                val floatBuf = inputBuffer.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
                for (f in 0 until frames) {
                    for (ch in 0 until channels) {
                        var x = floatBuf.get().toDouble()
                        for (b in 0 until bandCount) {
                            x = biquad(b, ch, x)
                        }
                        buffer.putFloat((x * preampGain).toFloat())
                    }
                }
            } else {
                val shortBuf = inputBuffer.duplicate().order(ByteOrder.nativeOrder()).asShortBuffer()
                for (f in 0 until frames) {
                    for (ch in 0 until channels) {
                        var x = shortBuf.get().toDouble()
                        for (b in 0 until bandCount) {
                            x = biquad(b, ch, x)
                        }
                        val out = x * preampGain
                        // Clamp to 16-bit range
                        val clamped = if (out > 32767.0) 32767.0 else if (out < -32768.0) -32768.0 else out
                        buffer.putShort(clamped.toInt().toShort())
                    }
                }
            }

            // Consume the whole input; any incomplete trailing frame is copied untouched.
            inputBuffer.position(start + frames * frameBytes)
            while (inputBuffer.hasRemaining()) {
                buffer.put(inputBuffer.get())
            }

            buffer.flip()
            outputBuffer = buffer
        } catch (t: Throwable) {
            // A bad band value or unexpected buffer must never fail playback:
            // disable this processor for the rest of the session and pass the
            // input through unchanged.
            failed = true
            resetStreamState()
            inputBuffer.position(start)
            copyThrough(inputBuffer)
        }
    }

    /** Direct form 1 biquad, single sample. State layout: 4 doubles per band per channel. */
    private fun biquad(band: Int, channel: Int, xIn: Double): Double {
        val s = channelStates[channel]
        val base = band * 4
        val x1 = s[base]
        val x2 = s[base + 1]
        val y1 = s[base + 2]
        val y2 = s[base + 3]
        val y0 = bandB0[band] * xIn + bandB1[band] * x1 + bandB2[band] * x2 - bandA1[band] * y1 - bandA2[band] * y2
        s[base] = xIn
        s[base + 1] = x1
        s[base + 2] = y0
        s[base + 3] = y1
        return y0
    }

    private fun ensureCoefficients(sampleRate: Int, config: ParametricEqStore.Snapshot) {
        val version = config.version
        if (version == coeffVersionSeen && sampleRate == coeffSampleRate && bandB0.isNotEmpty()) {
            val target = preampGainFor(config.preampDb)
            if (preampGain != target) preampGain = target
            return
        }
        coeffVersionSeen = version
        coeffSampleRate = sampleRate
        val bands = config.bands
        val n = bands.size
        bandB0 = DoubleArray(n); bandB1 = DoubleArray(n); bandB2 = DoubleArray(n)
        bandA1 = DoubleArray(n); bandA2 = DoubleArray(n)
        val maxFreq = (sampleRate / 2.0 - 1.0).coerceAtLeast(1.0)
        for (i in 0 until n) {
            val b = bands[i]
            // RBJ peaking EQ; sanitize every value so a bad preset cannot
            // produce NaN coefficients or an invalid frequency.
            val freq = if (b.freqHz.isFinite()) b.freqHz.coerceIn(1.0, maxFreq) else 1000.0.coerceAtMost(maxFreq)
            val gainDb = if (b.gainDb.isFinite()) b.gainDb else 0.0
            val q = if (b.q.isFinite()) b.q.coerceAtLeast(0.05) else 0.707
            val A = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freq / sampleRate
            val cw = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha / A
            bandB0[i] = (1.0 + alpha * A) / a0
            bandB1[i] = (-2.0 * cw) / a0
            bandB2[i] = (1.0 - alpha * A) / a0
            bandA1[i] = (-2.0 * cw) / a0
            bandA2[i] = (1.0 - alpha / A) / a0
        }
        // Reset filter state so stale history doesn't ring
        channelStates = emptyArray()
        preampGain = preampGainFor(config.preampDb)
    }

    private fun preampGainFor(db: Double): Double =
        if (!db.isFinite() || db == 0.0) 1.0 else 10.0.pow(db.coerceIn(-60.0, 60.0) / 20.0)

    private fun copyThrough(inputBuffer: ByteBuffer) {
        buffer = ensureCapacity(inputBuffer.remaining())
        buffer.put(inputBuffer)
        buffer.flip()
        outputBuffer = buffer
    }

    private fun ensureCapacity(bytes: Int): ByteBuffer {
        return if (buffer.capacity() >= bytes) (buffer.clear() as ByteBuffer)
        else ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
    }

    private fun ensureChannelStates(channelCount: Int) {
        val needed = bandB0.size * 4
        if (channelStates.size != channelCount || (channelStates.isNotEmpty() && channelStates[0].size != needed)) {
            channelStates = Array(channelCount) { DoubleArray(needed) }
        }
    }

    override fun queueEndOfStream() {
        inputEnded = true
    }

    override fun getOutput(): ByteBuffer = outputBuffer

    override fun isEnded(): Boolean = inputEnded && outputBuffer.remaining() == 0

    override fun flush(streamMetadata: AudioProcessor.StreamMetadata) {
        // Flush starts a new stream (track change, seek, speed/pitch change).
        // Keep the configured format: Media3 calls configure() again only when
        // the PCM format itself changes.
        resetStreamState()
    }

    override fun reset() {
        resetStreamState()
        format = AudioFormat.NOT_SET
        processingSupported = false
        failed = false
        coeffVersionSeen = -1L
        coeffSampleRate = -1
    }

    private fun resetStreamState() {
        inputEnded = false
        buffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
        outputBuffer = buffer
        channelStates = emptyArray()
    }
}
