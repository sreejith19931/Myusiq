package com.music.myusiq.utils

import android.content.Context
import android.os.Build
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.sqrt
import kotlin.math.sin

/**
 * Extracts a per-window peak envelope (0..1) for a track by fully decoding
 * the audio to PCM with [MediaCodec].
 *
 * IMPORTANT: this MUST NOT read compressed bytes via readSampleData() as PCM —
 * doing so produced saturated garbage (every sample ≈ 1.0) which broke the
 * energy analyzer, BPM estimation and the Mood Engine. Decoding to PCM is the
 * only correct path.
 */
object WaveformExtractor {

    private const val WINDOW_COUNT = 400

    /** Higher window count used by the trimmer for deep zoom detail. */
    const val TRIMMER_WINDOW_COUNT = 2000

    suspend fun extractWaveform(
        context: Context,
        uri: Uri,
        windowCount: Int = WINDOW_COUNT,
        allowSyntheticFallback: Boolean = true,
    ): String? {
        val windows = windowCount.coerceIn(100, 8000)
        return withContext(Dispatchers.IO) {
            val extractor = MediaExtractor()
            var decoder: MediaCodec? = null
            try {
                extractor.setDataSource(context, uri, null)
                var audioTrackIndex = -1
                var format: MediaFormat? = null
                var durationUs = 0L
                for (i in 0 until extractor.trackCount) {
                    val f = extractor.getTrackFormat(i)
                    val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                    if (mime.startsWith("audio/")) {
                        audioTrackIndex = i
                        format = f
                        if (f.containsKey(MediaFormat.KEY_DURATION)) {
                            durationUs = f.getLong(MediaFormat.KEY_DURATION)
                        }
                        break
                    }
                }
                if (audioTrackIndex == -1 || format == null) return@withContext null
                extractor.selectTrack(audioTrackIndex)

                val mime = format.getString(MediaFormat.KEY_MIME) ?: return@withContext null
                decoder = MediaCodec.createDecoderByType(mime)
                decoder.configure(format, null, null, 0)
                decoder.start()

                // RMS envelope: root-mean-square |PCM| per time window.
                // RMS (not peak) is used because modern loud masters clip
                // near full scale in every window, which makes peak
                // envelopes quasi-saturated and dynamics-free.
                val windowSumSq = DoubleArray(windows)
                val windowCounts = IntArray(windows)
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var sawPcm = false
                var sawFloatPcm = false

                while (!outputDone) {
                    // Feed input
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

                    // Drain output
                    val outIndex = decoder.dequeueOutputBuffer(info, 10_000L)
                    if (outIndex >= 0) {
                        val out = decoder.getOutputBuffer(outIndex)
                        if (out != null && info.size > 0) {
                            val windowIndex = if (durationUs > 0) {
                                ((info.presentationTimeUs * windows) / durationUs)
                                    .toInt().coerceIn(0, windows - 1)
                            } else {
                                (windowCounts.count { it > 0 }.coerceAtMost(windows - 1))
                            }
                            // BufferInfo.offset/size describe the valid PCM bytes;
                            // reading from position 0 included stale bytes from the
                            // previous output buffer and padding.
                            val start = info.offset.coerceIn(0, out.capacity())
                            val end = (info.offset + info.size).coerceIn(start, out.capacity())
                            out.position(start)
                            out.limit(end)
                            // MediaFormat.getInteger(key, default) needs API 29; on 26-28
                            // fall back to the single-arg form wrapped for a missing key.
                            val isFloatPcm = if (Build.VERSION.SDK_INT >= 29) {
                                decoder.outputFormat
                                    ?.getInteger(MediaFormat.KEY_PCM_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT) ==
                                    android.media.AudioFormat.ENCODING_PCM_FLOAT
                            } else {
                                try {
                                    decoder.outputFormat
                                        ?.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                                } catch (_: Exception) {
                                    false
                                }
                            }
                            var sumSq = 0.0
                            var count = 0
                            if (isFloatPcm) {
                                out.order(ByteOrder.LITTLE_ENDIAN)
                                while (out.remaining() >= 4) {
                                    val v = out.float.toDouble()
                                    sumSq += v * v
                                    count++
                                }
                            } else {
                                out.order(ByteOrder.LITTLE_ENDIAN)
                                while (out.remaining() >= 2) {
                                    val v = out.short.toDouble()
                                    sumSq += v * v
                                    count++
                                }
                            }
                            if (count > 0) {
                                sawPcm = true
                                if (isFloatPcm) sawFloatPcm = true
                                windowSumSq[windowIndex] += sumSq
                                windowCounts[windowIndex] += count
                            }
                        }
                        decoder.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }

                    // Early exit once every window has data
                    if (windowCounts.all { it > 0 }) break
                }

                if (!sawPcm) {
                    return@withContext if (allowSyntheticFallback) syntheticFallback(uri, windows) else null
                }
                // Float PCM samples are already in -1..1. Short PCM uses the
                // signed 16-bit range, so it keeps the /32768 scale.
                val pcmScale = if (sawFloatPcm) 1f else 32768f
                val amplitudeList = (0 until windows).map { i ->
                    if (windowCounts[i] == 0) 0f
                    else (sqrt(windowSumSq[i] / windowCounts[i]).toFloat() / pcmScale).coerceIn(0f, 1f)
                }

                amplitudeList.joinToString(",") { String.format(Locale.US, "%.3f", it) }
            } catch (e: Exception) {
                e.printStackTrace()
                null
            } finally {
                try { decoder?.stop() } catch (_: Exception) {}
                try { decoder?.release() } catch (_: Exception) {}
                try { extractor.release() } catch (_: Exception) {}
            }
        }
    }

    /** Deterministic shape used only when decoding fails outright. */
    private fun syntheticFallback(uri: Uri, windows: Int): String {
        val hash = uri.toString().hashCode()
        val list = mutableListOf<Float>()
        for (i in 0 until windows) {
            val pseudoVal = (sin(i * 0.3 + hash) * 0.5 + 0.5).toFloat()
            val noise = ((i * 37) % 10) / 20f
            list.add((pseudoVal * 0.7f + noise * 0.3f).coerceIn(0.08f, 1f))
        }
        return list.joinToString(",") { String.format(Locale.US, "%.3f", it) }
    }

    /**
     * Detects the corrupt saturated waveforms produced by the old
     * readSampleData-based extractor (every value ≈ 1.0). These must be
     * re-extracted and must never be treated as a usable audio signal.
     */
    /** True when no window decoded any PCM (decode failed outright). */
    fun isBlank(waveform: String?): Boolean {
        if (waveform.isNullOrBlank()) return true
        return waveform.split(",").all { (it.toFloatOrNull() ?: 0f) == 0f }
    }

    /**
     * Detects waveforms produced by the legacy full-scale peak metric.
     * Real RMS envelopes of music stay far below 0.85 (sustained -1.4 dBFS
     * RMS is physically impossible), while legacy peak envelopes sit at
     * 0.9-1.0 for loud masters. Such entries are stale and must be
     * re-extracted with the RMS metric.
     */
    fun isLegacyPeakEnvelope(waveform: String?): Boolean {
        if (waveform.isNullOrBlank()) return false
        val values = waveform.split(",").mapNotNull { it.toFloatOrNull() }
        if (values.size < 10) return false
        return values.max() > 0.85f
    }

    /**
     * True for waveforms stored with the old 100-window resolution. Tempo
     * estimation needs windows shorter than a beat (~0.9s or less), so
     * low-resolution envelopes carry energy but no BPM evidence.
     */
    fun isLowResolution(waveform: String?): Boolean {
        if (waveform.isNullOrBlank()) return true
        return waveform.split(",").size < 200
    }

    fun isSaturated(waveform: String?): Boolean {
        if (waveform.isNullOrBlank()) return false
        val values = waveform.split(",").mapNotNull { it.toFloatOrNull() }
        if (values.size < 10) return false
        return values.all { it in 0.90f..1.01f }
    }
}
