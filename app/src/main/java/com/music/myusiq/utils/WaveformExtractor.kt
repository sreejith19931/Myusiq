package com.music.myusiq.utils

import android.content.Context
import android.os.Build
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.music.myusiq.domain.usecase.ChromaFeatures
import com.music.myusiq.domain.usecase.ChromaFingerprint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withPermit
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

    private const val TAG = "WaveformExtractor"

    /**
     * Hardware audio decoders are a scarce resource (often 1-4 instances per
     * device). [AudioDecodeGate] caps concurrent decodes across waveform and
     * spectral extraction so parallel Janitor verification cannot exhaust them.
     */
    private const val WINDOW_COUNT = 400

    /** Higher window count used by the trimmer for deep zoom detail. */
    const val TRIMMER_WINDOW_COUNT = 2000

    /** Decoded RMS envelope plus the media's own length in milliseconds. */
    data class ExtractedWaveform(
        val amplitudes: String,
        val durationMs: Long,
    )

    /** One-decode result for previews: RMS envelope, length and chroma fingerprint. */
    data class ExtractedPreview(
        val amplitudes: String,
        val durationMs: Long,
        val fingerprint: ChromaFingerprint?,
    )

    suspend fun extractWaveform(
        context: Context,
        uri: Uri,
        windowCount: Int = WINDOW_COUNT,
        allowSyntheticFallback: Boolean = true,
    ): String? = extractWaveformInfo(context, uri, windowCount, allowSyntheticFallback)?.amplitudes

    suspend fun extractWaveformInfo(
        context: Context,
        uri: Uri,
        windowCount: Int = WINDOW_COUNT,
        allowSyntheticFallback: Boolean = true,
    ): ExtractedWaveform? {
        val windows = windowCount.coerceIn(100, 8000)
        return AudioDecodeGate.permits.withPermit {
            withContext(Dispatchers.IO) {
                ensureActive()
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
                var lastPtsUs = 0L

                while (!outputDone) {
                    // Cooperative cancellation: timeouts and scan cancellation
                    // stop the decode and the finally block releases the codec.
                    coroutineContext.ensureActive()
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
                        if (info.presentationTimeUs > lastPtsUs) lastPtsUs = info.presentationTimeUs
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

                    // Early exit once every window has data. Only when the real
                    // length is known: without a format duration the last
                    // presentation time is the fallback length, so the whole
                    // stream must be drained or the length would be truncated.
                    if (durationUs > 0L && windowCounts.all { it > 0 }) break
                }

                val effectiveDurationUs = if (durationUs > 0L) durationUs else lastPtsUs
                val durationMs = (effectiveDurationUs / 1000L).coerceAtLeast(0L)

                if (!sawPcm) {
                    return@withContext if (allowSyntheticFallback) {
                        ExtractedWaveform(syntheticFallback(uri, windows), durationMs)
                    } else {
                        null
                    }
                }
                // Float PCM samples are already in -1..1. Short PCM uses the
                // signed 16-bit range, so it keeps the /32768 scale.
                val pcmScale = if (sawFloatPcm) 1f else 32768f
                val amplitudeList = (0 until windows).map { i ->
                    if (windowCounts[i] == 0) 0f
                    else (sqrt(windowSumSq[i] / windowCounts[i]).toFloat() / pcmScale).coerceIn(0f, 1f)
                }

                ExtractedWaveform(
                    amplitudes = amplitudeList.joinToString(",") { String.format(Locale.US, "%.3f", it) },
                    durationMs = durationMs,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "Waveform decode failed for $uri", e)
                null
            } finally {
                try { decoder?.stop() } catch (_: Exception) {}
                try { decoder?.release() } catch (_: Exception) {}
                try { extractor.release() } catch (_: Exception) {}
            }
            }
        }
    }

    /**
     * Decodes a short preview once and returns both the RMS envelope and the
     * spectral-chroma fingerprint. Preview verification used to run two full
     * MediaCodec decodes (one per extractor) on the same temporary file.
     */
    suspend fun extractPreviewAudio(
        context: Context,
        uri: Uri,
        windowCount: Int = WINDOW_COUNT,
        allowSyntheticFallback: Boolean = false,
    ): ExtractedPreview? {
        val windows = windowCount.coerceIn(100, 8000)
        return AudioDecodeGate.permits.withPermit {
            withContext(Dispatchers.IO) {
                ensureActive()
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

                    val windowSumSq = DoubleArray(windows)
                    val windowCounts = IntArray(windows)
                    val info = MediaCodec.BufferInfo()
                    var inputDone = false
                    var outputDone = false
                    var sawPcm = false
                    var sawFloatPcm = false
                    var lastPtsUs = 0L

                    var haveOutputFormat = false
                    var channels = 1
                    var isFloatChroma = false
                    var resampler: SpectralFingerprintExtractor.LinearResampler? = null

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
                            if (info.presentationTimeUs > lastPtsUs) lastPtsUs = info.presentationTimeUs
                            val out = decoder.getOutputBuffer(outIndex)
                            if (out != null && info.size > 0) {
                                val start = info.offset.coerceIn(0, out.capacity())
                                val end = (info.offset + info.size).coerceIn(start, out.capacity())
                                out.position(start)
                                out.limit(end)
                                val isFloatPcm = isFloatOutput(decoder)
                                val windowIndex = if (durationUs > 0) {
                                    ((info.presentationTimeUs * windows) / durationUs)
                                        .toInt().coerceIn(0, windows - 1)
                                } else {
                                    (windowCounts.count { it > 0 }.coerceAtMost(windows - 1))
                                }

                                // RMS envelope from a duplicate view so the
                                // original buffer stays intact for the chroma
                                // resampler below.
                                val rmsOut = out.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                                var sumSq = 0.0
                                var count = 0
                                if (isFloatPcm) {
                                    while (rmsOut.remaining() >= 4) {
                                        val v = rmsOut.float.toDouble()
                                        sumSq += v * v
                                        count++
                                    }
                                } else {
                                    while (rmsOut.remaining() >= 2) {
                                        val v = rmsOut.short.toDouble()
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

                                if (!haveOutputFormat) {
                                    val outFormat = try {
                                        decoder.outputFormat
                                    } catch (_: Exception) {
                                        null
                                    }
                                    channels = outFormat.intOr(MediaFormat.KEY_CHANNEL_COUNT, 1)
                                        .coerceAtLeast(1)
                                    val sourceRate = outFormat.intOr(
                                        MediaFormat.KEY_SAMPLE_RATE, ChromaFeatures.SAMPLE_RATE
                                    ).coerceAtLeast(1_000)
                                    isFloatChroma = isFloatOutput(decoder)
                                    resampler = SpectralFingerprintExtractor.LinearResampler(
                                        sourceRate, ChromaFeatures.SAMPLE_RATE
                                    )
                                    haveOutputFormat = true
                                }
                                out.order(ByteOrder.LITTLE_ENDIAN)
                                val mono = SpectralFingerprintExtractor.toMono(
                                    out, isFloatChroma, channels
                                )
                                if (mono.isNotEmpty()) resampler?.feed(mono)
                            }
                            decoder.releaseOutputBuffer(outIndex, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                outputDone = true
                            }
                        }
                    }

                    val effectiveDurationUs = if (durationUs > 0L) durationUs else lastPtsUs
                    val durationMs = (effectiveDurationUs / 1000L).coerceAtLeast(0L)
                    if (!sawPcm) {
                        return@withContext if (allowSyntheticFallback) {
                            ExtractedPreview(syntheticFallback(uri, windows), durationMs, null)
                        } else {
                            null
                        }
                    }
                    val pcmScale = if (sawFloatPcm) 1f else 32768f
                    val amplitudes = (0 until windows).joinToString(",") { i ->
                        val value = if (windowCounts[i] == 0) 0f
                        else (sqrt(windowSumSq[i] / windowCounts[i]).toFloat() / pcmScale)
                            .coerceIn(0f, 1f)
                        String.format(Locale.US, "%.3f", value)
                    }
                    val fingerprint = try {
                        resampler?.finish()?.let { samples ->
                            ChromaFeatures.fromPcm(samples, ChromaFeatures.SAMPLE_RATE)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    ExtractedPreview(amplitudes, durationMs, fingerprint)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w(TAG, "Preview decode failed for $uri", e)
                    null
                } finally {
                    try { decoder?.stop() } catch (_: Exception) {}
                    try { decoder?.release() } catch (_: Exception) {}
                    try { extractor.release() } catch (_: Exception) {}
                }
            }
        }
    }

    private fun isFloatOutput(decoder: MediaCodec): Boolean {
        return if (Build.VERSION.SDK_INT >= 29) {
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
    }

    private fun MediaFormat?.intOr(key: String, default: Int): Int {
        if (this == null) return default
        return try {
            if (containsKey(key)) getInteger(key) else default
        } catch (_: Exception) {
            default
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
