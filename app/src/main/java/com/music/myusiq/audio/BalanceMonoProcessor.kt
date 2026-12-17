package com.music.myusiq.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Balance and mono as a media3 [AudioProcessor] inside the ExoPlayer audio
 * sink. It follows [BalanceMonoStore] on every buffer, accepts 16-bit and
 * float PCM, and passes the audio through untouched at the default settings
 * (balance 0, mono off). Mono output and single-channel input are left alone.
 */
@OptIn(UnstableApi::class)
class BalanceMonoProcessor(
    private val configProvider: () -> BalanceMonoConfig = { BalanceMonoStore.config },
) : AudioProcessor {

    private var inputEnded = false
    private var buffer: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    private var outputBuffer: ByteBuffer = buffer
    private var pendingFormat: AudioFormat = AudioFormat.NOT_SET

    override fun configure(inputAudioFormat: AudioFormat): AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        if (inputAudioFormat.sampleRate <= 0 || inputAudioFormat.channelCount <= 0) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        pendingFormat = inputAudioFormat
        return inputAudioFormat
    }

    override fun isActive(): Boolean {
        val config = configProvider()
        return BalanceMonoMath.isActive(config.balance, config.mono)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val config = configProvider()
        val channels = pendingFormat.channelCount
        val bytesPerFrame = pendingFormat.bytesPerFrame
        if (!BalanceMonoMath.isActive(config.balance, config.mono) || channels < 2) {
            buffer = ensureCapacity(inputBuffer.remaining())
            buffer.put(inputBuffer)
            buffer.flip()
            outputBuffer = buffer
            return
        }
        val frames = inputBuffer.remaining() / bytesPerFrame
        if (frames == 0) return

        val out = ensureCapacity(frames * bytesPerFrame)
        val start = inputBuffer.position()
        if (pendingFormat.encoding == C.ENCODING_PCM_FLOAT) {
            val inF = inputBuffer.asFloatBuffer()
            val frame = FloatArray(channels)
            for (f in 0 until frames) {
                inF.get(frame)
                val (l, r) = BalanceMonoMath.processStereo(frame[0], frame[1], config.balance, config.mono)
                frame[0] = l
                frame[1] = r
                for (ch in 0 until channels) out.putFloat(frame[ch])
            }
        } else {
            val inS = inputBuffer.asShortBuffer()
            val frame = ShortArray(channels)
            for (f in 0 until frames) {
                inS.get(frame)
                val (l, r) = BalanceMonoMath.processStereo(
                    frame[0] / 32768f,
                    frame[1] / 32768f,
                    config.balance,
                    config.mono,
                )
                frame[0] = (l * 32768f).roundToInt().coerceIn(-32768, 32767).toShort()
                frame[1] = (r * 32768f).roundToInt().coerceIn(-32768, 32767).toShort()
                for (ch in 0 until channels) out.putShort(frame[ch])
            }
        }
        inputBuffer.position(start + frames * bytesPerFrame)
        out.flip()
        outputBuffer = out
    }

    override fun queueEndOfStream() {
        inputEnded = true
    }

    override fun getOutput(): ByteBuffer = outputBuffer

    override fun isEnded(): Boolean = inputEnded && outputBuffer.remaining() == 0

    override fun flush(streamMetadata: AudioProcessor.StreamMetadata) {
        reset()
    }

    override fun reset() {
        inputEnded = false
        buffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
        outputBuffer = buffer
        pendingFormat = AudioFormat.NOT_SET
    }

    private fun ensureCapacity(bytes: Int): ByteBuffer =
        if (buffer.capacity() >= bytes) (buffer.clear() as ByteBuffer)
        else ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
}
