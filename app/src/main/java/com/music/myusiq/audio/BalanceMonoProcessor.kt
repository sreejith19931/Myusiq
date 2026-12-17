package com.music.myusiq.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Balance and mono as a media3 [AudioProcessor] inside the ExoPlayer audio
 * sink. It follows [BalanceMonoStore] on every buffer, accepts 16-bit and
 * float PCM, and passes the audio through untouched at the default settings
 * (balance 0, mono off). Mono output and single-channel input are left alone.
 *
 * Media3 snapshots a processor's [isActive] state only when it flushes the
 * pipeline (track start, seek, speed/pitch change). This processor stays
 * active once configured and applies the live setting per buffer, so a change
 * made while a track is playing takes effect at once.
 */
@OptIn(UnstableApi::class)
class BalanceMonoProcessor(
    private val configProvider: () -> BalanceMonoConfig = { BalanceMonoStore.config },
) : AudioProcessor {

    private var inputEnded = false
    private var buffer: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    private var outputBuffer: ByteBuffer = buffer
    private var format: AudioFormat = AudioFormat.NOT_SET
    private var processingSupported = false
    private var failed = false

    override fun configure(inputAudioFormat: AudioFormat): AudioFormat {
        // Never throw for an unusual PCM format: pass it through untouched so
        // one effect cannot fail the audio sink.
        val encoding = inputAudioFormat.encoding
        processingSupported = (encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT) &&
            inputAudioFormat.sampleRate > 0 &&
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
            if (config == null ||
                !BalanceMonoMath.isActive(config.balance, config.mono) ||
                activeFormat.channelCount < 2
            ) {
                copyThrough(inputBuffer)
                return
            }
            val channels = activeFormat.channelCount
            val bytesPerFrame = activeFormat.bytesPerFrame
            if (bytesPerFrame <= 0) {
                copyThrough(inputBuffer)
                return
            }
            val remainingBytes = inputBuffer.remaining()
            val frames = remainingBytes / bytesPerFrame
            if (frames == 0) {
                copyThrough(inputBuffer)
                return
            }

            val out = ensureCapacity(remainingBytes)
            if (activeFormat.encoding == C.ENCODING_PCM_FLOAT) {
                val inF = inputBuffer.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
                val frame = FloatArray(channels)
                for (f in 0 until frames) {
                    inF.get(frame)
                    val (l, r) = BalanceMonoMath.processStereo(frame[0], frame[1], config!!.balance, config.mono)
                    frame[0] = l
                    frame[1] = r
                    for (ch in 0 until channels) out.putFloat(frame[ch])
                }
            } else {
                val inS = inputBuffer.duplicate().order(ByteOrder.nativeOrder()).asShortBuffer()
                val frame = ShortArray(channels)
                for (f in 0 until frames) {
                    inS.get(frame)
                    val (l, r) = BalanceMonoMath.processStereo(
                        frame[0] / 32768f,
                        frame[1] / 32768f,
                        config!!.balance,
                        config.mono,
                    )
                    frame[0] = (l * 32768f).roundToInt().coerceIn(-32768, 32767).toShort()
                    frame[1] = (r * 32768f).roundToInt().coerceIn(-32768, 32767).toShort()
                    for (ch in 0 until channels) out.putShort(frame[ch])
                }
            }
            // Consume the whole input; any incomplete trailing frame is copied untouched.
            inputBuffer.position(start + frames * bytesPerFrame)
            while (inputBuffer.hasRemaining()) {
                out.put(inputBuffer.get())
            }
            out.flip()
            outputBuffer = out
        } catch (t: Throwable) {
            // Never fail playback because of this effect: disable it for the
            // session and pass the input through unchanged.
            failed = true
            resetStreamState()
            inputBuffer.position(start)
            copyThrough(inputBuffer)
        }
    }

    override fun queueEndOfStream() {
        inputEnded = true
    }

    override fun getOutput(): ByteBuffer = outputBuffer

    override fun isEnded(): Boolean = inputEnded && outputBuffer.remaining() == 0

    override fun flush(streamMetadata: AudioProcessor.StreamMetadata) {
        // Flush starts a new stream (track change, seek, speed/pitch change).
        // Keep the configured format; reset() clears it when the sink resets.
        resetStreamState()
    }

    override fun reset() {
        resetStreamState()
        format = AudioFormat.NOT_SET
        processingSupported = false
        failed = false
    }

    private fun copyThrough(inputBuffer: ByteBuffer) {
        buffer = ensureCapacity(inputBuffer.remaining())
        buffer.put(inputBuffer)
        buffer.flip()
        outputBuffer = buffer
    }

    private fun resetStreamState() {
        inputEnded = false
        buffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
        outputBuffer = buffer
    }

    private fun ensureCapacity(bytes: Int): ByteBuffer =
        if (buffer.capacity() >= bytes) (buffer.clear() as ByteBuffer)
        else ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
}
