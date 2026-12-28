package com.music.myusiq.utils

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import com.music.myusiq.domain.usecase.ChromaFeatures
import com.music.myusiq.domain.usecase.ChromaFingerprint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * Decodes audio with [MediaCodec] to mono PCM, resamples it to the fixed
 * analysis rate and builds a spectral-chroma fingerprint. Used to verify that
 * a provider preview really is the same recording as the local file before an
 * audio-identified replacement is proposed.
 */
object SpectralFingerprintExtractor {

    private const val TAG = "SpectralFingerprint"
    private const val MAX_FRAMES_PER_BUFFER = 1 shl 16

    suspend fun extract(context: Context, uri: Uri): ChromaFingerprint? {
        return try {
            AudioDecodeGate.permits.withPermit {
                withContext(Dispatchers.IO) {
                    decode(context, uri)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun decode(context: Context, uri: Uri): ChromaFingerprint? {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrack = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    format = f
                    break
                }
            }
            if (audioTrack == -1 || format == null) return null
            extractor.selectTrack(audioTrack)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(format, null, null, 0)
            decoder.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var haveFormat = false
            var channels = 1
            var isFloatPcm = false
            var resampler: LinearResampler? = null
            var sawPcm = false

            while (!outputDone) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val inIndex = decoder.dequeueInputBuffer(10_000L)
                    if (inIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inIndex)
                        if (inputBuffer == null) {
                            inputDone = true
                        } else {
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(
                                    inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                inputBuffer.position(0)
                                inputBuffer.limit(sampleSize)
                                decoder.queueInputBuffer(
                                    inIndex, 0, sampleSize, extractor.sampleTime, 0
                                )
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIndex = decoder.dequeueOutputBuffer(info, 10_000L)
                if (outIndex >= 0) {
                    val out = decoder.getOutputBuffer(outIndex)
                    if (out != null && info.size > 0) {
                        if (!haveFormat) {
                            val outFormat = try {
                                decoder.outputFormat
                            } catch (_: Exception) {
                                null
                            }
                            channels = outFormat.intOr(MediaFormat.KEY_CHANNEL_COUNT, 1).coerceAtLeast(1)
                            val sourceRate = outFormat.intOr(
                                MediaFormat.KEY_SAMPLE_RATE, ChromaFeatures.SAMPLE_RATE
                            ).coerceAtLeast(1_000)
                            isFloatPcm = outFormat.isFloatPcm()
                            resampler = LinearResampler(sourceRate, ChromaFeatures.SAMPLE_RATE)
                            haveFormat = true
                        }
                        val start = info.offset.coerceIn(0, out.capacity())
                        val end = (info.offset + info.size).coerceIn(start, out.capacity())
                        out.position(start)
                        out.limit(end)
                        out.order(ByteOrder.LITTLE_ENDIAN)
                        val mono = toMono(out, isFloatPcm, channels)
                        if (mono.isNotEmpty()) {
                            sawPcm = true
                            resampler?.feed(mono)
                        }
                    }
                    decoder.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputDone = true
                    }
                }
            }
            if (!sawPcm) return null
            val samples = resampler?.finish() ?: return null
            return ChromaFeatures.fromPcm(samples, ChromaFeatures.SAMPLE_RATE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Spectral decode failed for $uri", e)
            return null
        } finally {
            try { decoder?.stop() } catch (_: Exception) {}
            try { decoder?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    internal fun toMono(buffer: ByteBuffer, isFloatPcm: Boolean, channels: Int): FloatArray {
        val frameBytes = (if (isFloatPcm) 4 else 2) * channels
        if (frameBytes <= 0) return FloatArray(0)
        val frames = minOf((buffer.remaining() / frameBytes).coerceAtLeast(0), MAX_FRAMES_PER_BUFFER)
        if (frames == 0) return FloatArray(0)
        val mono = FloatArray(frames)
        for (f in 0 until frames) {
            var sum = 0f
            for (c in 0 until channels) {
                sum += if (isFloatPcm) buffer.float else buffer.short / 32768f
            }
            mono[f] = sum / channels
        }
        return mono
    }

    private fun MediaFormat?.intOr(key: String, default: Int): Int {
        if (this == null) return default
        return try {
            if (containsKey(key)) getInteger(key) else default
        } catch (_: Exception) {
            default
        }
    }

    private fun MediaFormat?.isFloatPcm(): Boolean {
        if (this == null) return false
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                getInteger(
                    MediaFormat.KEY_PCM_ENCODING,
                    AudioFormat.ENCODING_PCM_16BIT,
                ) == AudioFormat.ENCODING_PCM_FLOAT
            } else {
                getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            }
        } catch (_: Exception) {
            false
        }
    }

    /** Streaming linear-interpolating resampler to the fixed chroma rate. */
    internal class LinearResampler(sourceRate: Int, targetRate: Int) {
        private val step = sourceRate.toDouble() / targetRate
        private var havePrev = false
        private var prev = 0f
        private var index = -1L
        private var nextOutPos = 0.0
        private var out = FloatList(1 shl 16)

        fun feed(samples: FloatArray) {
            for (cur in samples) {
                index++
                if (!havePrev) {
                    prev = cur
                    havePrev = true
                    while (nextOutPos <= index) {
                        out.add(cur)
                        nextOutPos += step
                    }
                    continue
                }
                while (nextOutPos <= index) {
                    val frac = (nextOutPos - (index - 1)).toFloat().coerceIn(0f, 1f)
                    out.add(prev + (cur - prev) * frac)
                    nextOutPos += step
                }
                prev = cur
            }
        }

        fun finish(): FloatArray = out.toArray()
    }

    private class FloatList(initialCapacity: Int) {
        private var data = FloatArray(initialCapacity.coerceAtLeast(16))
        private var size = 0

        fun add(value: Float) {
            if (size == data.size) {
                data = data.copyOf(data.size * 2)
            }
            data[size++] = value
        }

        fun toArray(): FloatArray = data.copyOf(size)
    }
}
