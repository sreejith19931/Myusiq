package com.music.myusiq.domain.usecase

import android.content.Context
import android.net.Uri
import com.music.myusiq.domain.models.Song
import com.music.myusiq.utils.MusicEnergyAnalyzer
import com.music.myusiq.utils.WaveformExtractor
import java.io.File
import kotlin.math.abs

/**
 * Use case responsible for generating a unique acoustic fingerprint and waveform signature for a track.
 *
 * The fingerprint acts as a digital signature of the song's audio characteristics
 * (duration, energy score, peak density, and sampled wave envelope), allowing us to match it against
 * metadata databases even if the existing metadata tags are messy or missing, as well as detecting duplicates.
 */
class AudioFingerprintingUseCase {

    /**
     * Generates an acoustic fingerprint and waveform signature for a given song.
     *
     * @param song The song containing duration and audio file path.
     * @param context Optional Android Context for extracting waveform amplitudes.
     * @return A string signature representing the track's acoustic waveform characteristics.
     */
    /**
     * Returns a usable waveform envelope for [song], reusing the Mood Engine's
     * stored [cachedWaveform] when it is healthy and otherwise extracting it
     * once. A real decode only (no synthetic fallback): the Janitor compares
     * this envelope against previews, so made-up shapes must never count as
     * audio evidence.
     */
    suspend fun resolveWaveform(
        song: Song,
        context: Context? = null,
        cachedWaveform: String? = null,
    ): String? {
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // Reuse the waveform the Mood Engine already extracted and
                // stored for this track instead of a full second decode —
                // makes Janitor scans ~10x faster.
                val cached = cachedWaveform?.takeIf { isUsableWaveform(it) }
                if (cached != null) return@withContext cached

                val file = File(song.path)
                if (context == null || !file.exists()) return@withContext null
                val key = "${song.path}|${song.duration}|${file.lastModified()}"
                synchronized(decodedWaveforms) {
                    decodedWaveforms[key]?.let { return@withContext it }
                }
                val extracted = WaveformExtractor.extractWaveform(
                    context = context,
                    uri = Uri.fromFile(file),
                    allowSyntheticFallback = false,
                )?.takeIf { isUsableWaveform(it) }
                if (extracted != null) {
                    synchronized(decodedWaveforms) { decodedWaveforms[key] = extracted }
                }
                extracted
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }



    private fun isUsableWaveform(waveform: String): Boolean =
        waveform.isNotBlank() &&
            !WaveformExtractor.isBlank(waveform) &&
            !WaveformExtractor.isSaturated(waveform) &&
            !WaveformExtractor.isLegacyPeakEnvelope(waveform)

    /** Compact acoustic summary used for duplicate detection. */
    fun buildFingerprint(song: Song, waveform: String?): String {
        return try {
            val durationSec = (song.duration / 1000).coerceAtLeast(0)
            val file = File(song.path)
            val fileSizeKb = if (file.exists()) file.length() / 1024L else 0L

            val energyScore = if (!waveform.isNullOrBlank()) {
                MusicEnergyAnalyzer.analyze(waveform)
            } else {
                5
            }

            val waveSummary = if (!waveform.isNullOrBlank()) {
                val samples = waveform.split(",").mapNotNull { it.toFloatOrNull() }
                if (samples.isNotEmpty()) {
                    val mean = samples.average()
                    val maxPeak = samples.maxOrNull() ?: 0f
                    val minPeak = samples.minOrNull() ?: 0f
                    // Keep a compact sampled envelope. Duration, energy and
                    // mean alone made two different songs of the same length
                    // look like duplicates; the shape is what tells them
                    // apart.
                    val envelope = downsampleEnvelope(samples, FINGERPRINT_ENVELOPE_SIZE)
                    val envelopeText = envelope.joinToString(",") { String.format(java.util.Locale.US, "%.3f", it) }
                    "mean:%.2f|max:%.2f|min:%.2f|samples:%d|wave:%s".format(
                        java.util.Locale.US, mean, maxPeak, minPeak, samples.size, envelopeText,
                    )
                } else {
                    "p:none"
                }
            } else {
                "p:none"
            }

            "dur_ms:${song.duration}|dur:${durationSec}s|energy:${energyScore}|size:${fileSizeKb}KB|$waveSummary"
        } catch (_: Exception) {
            "dur_ms:${song.duration}|dur:${song.duration / 1000}s|hash:${song.path.hashCode().toString(16)}"
        }
    }

    suspend fun generateFingerprint(
        song: Song,
        context: Context? = null,
        cachedWaveform: String? = null,
    ): String {
        val waveform = resolveWaveform(song, context, cachedWaveform)
        return buildFingerprint(song, waveform)
    }

    /**
     * Calculates the acoustic similarity score (0.0f to 1.0f) between two fingerprints.
     */
    fun calculateSimilarityScore(fp1: String, fp2: String): Float {
        if (fp1 == fp2) return 1.0f
        
        val dur1 = extractValue(fp1, "dur_ms")?.toLongOrNull() ?: 0L
        val dur2 = extractValue(fp2, "dur_ms")?.toLongOrNull() ?: 0L

        if (dur1 <= 0L || dur2 <= 0L) return 0.0f
        val durDiffMs = abs(dur1 - dur2)

        // If duration difference > 4 seconds, they cannot be identical acoustic recordings
        if (durDiffMs > 4000L) return 0.0f

        val energy1 = extractValue(fp1, "energy")?.toIntOrNull() ?: 5
        val energy2 = extractValue(fp2, "energy")?.toIntOrNull() ?: 5
        val energyDiff = abs(energy1 - energy2)

        val wave1 = parseEnvelope(extractValue(fp1, "wave"))
        val wave2 = parseEnvelope(extractValue(fp2, "wave"))
        if (wave1 != null && wave2 != null) {
            // Compare the sampled RMS envelope shape. Unrelated tracks with the
            // same duration and loudness have a low or negative correlation, so
            // they no longer pass the duplicate threshold (0.82); the same
            // recording keeps a high positive correlation.
            val shape = envelopeCorrelation(wave1, wave2)
            if (shape != null) {
                val shapeScore = shape.coerceIn(0f, 1f)
                val durationScore = (1f - durDiffMs.toFloat() / 4000f).coerceIn(0f, 1f)
                val energyScore = (1f - energyDiff / 20f).coerceIn(0f, 1f)
                return (shapeScore * 0.80f + durationScore * 0.12f + energyScore * 0.08f)
                    .coerceIn(0f, 1f)
            }
        }

        // Older fingerprints have no sampled envelope: keep the previous
        // coarse score so old data still loads.
        var score = 1.0f - (durDiffMs.toFloat() / 4000L * 0.3f)
        score -= (energyDiff * 0.05f)

        val mean1 = extractValue(fp1, "mean")?.toFloatOrNull() ?: 0f
        val mean2 = extractValue(fp2, "mean")?.toFloatOrNull() ?: 0f
        if (mean1 > 0f && mean2 > 0f) {
            val meanDiff = abs(mean1 - mean2)
            score -= (meanDiff * 0.2f)
        }

        return score.coerceIn(0.0f, 1.0f)
    }

    /**
     * Determines whether two tracks are duplicates based on acoustic fingerprints.
     */
    fun areDuplicates(fp1: String, fp2: String, threshold: Float = 0.82f): Boolean {
        return calculateSimilarityScore(fp1, fp2) >= threshold
    }

    private fun extractValue(fp: String, key: String): String? {
        val parts = fp.split("|")
        for (part in parts) {
            if (part.startsWith("$key:")) {
                return part.substringAfter(":")
            }
        }
        return null
    }

    private fun downsampleEnvelope(samples: List<Float>, targetSize: Int): List<Float> {
        if (samples.size <= targetSize) return samples
        val out = ArrayList<Float>(targetSize)
        for (i in 0 until targetSize) {
            val start = (i * samples.size) / targetSize
            val end = (((i + 1) * samples.size) / targetSize).coerceAtLeast(start + 1)
            var sum = 0.0
            var count = 0
            for (j in start until end.coerceAtMost(samples.size)) {
                sum += samples[j]
                count++
            }
            out.add(if (count > 0) (sum / count).toFloat() else 0f)
        }
        return out
    }

    private fun parseEnvelope(raw: String?): FloatArray? {
        if (raw.isNullOrBlank()) return null
        val values = raw.split(",").mapNotNull { it.toFloatOrNull() }
        return if (values.size >= 2) values.toFloatArray() else null
    }

    /** Normalised Pearson correlation of two sampled envelopes, or null if flat. */
    private fun envelopeCorrelation(a: FloatArray, b: FloatArray): Float? {
        val n = minOf(a.size, b.size)
        if (n < 2) return null
        var meanA = 0.0
        var meanB = 0.0
        for (i in 0 until n) {
            meanA += a[i]
            meanB += b[i]
        }
        meanA /= n
        meanB /= n
        var cov = 0.0
        var varA = 0.0
        var varB = 0.0
        for (i in 0 until n) {
            val da = a[i] - meanA
            val db = b[i] - meanB
            cov += da * db
            varA += da * da
            varB += db * db
        }
        if (varA <= 1e-9 || varB <= 1e-9) return null
        return (cov / kotlin.math.sqrt(varA * varB)).toFloat().coerceIn(-1f, 1f)
    }

    private companion object {
        const val FINGERPRINT_ENVELOPE_SIZE = 32

        /**
         * Recently decoded local waveforms, keyed by path + duration + mtime.
         * Janitor review resolves the same track repeatedly (scan, bulk
         * online search, manual search); this keeps that to one decode.
         */
        val decodedWaveforms: MutableMap<String, String> = java.util.Collections.synchronizedMap(
            object : LinkedHashMap<String, String>(16, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 32
            }
        )
    }
}
