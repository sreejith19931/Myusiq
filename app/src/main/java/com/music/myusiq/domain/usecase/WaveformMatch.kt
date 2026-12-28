package com.music.myusiq.domain.usecase

import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A short audio preview decoded to the same RMS envelope format the Mood
 * Engine stores for local tracks, together with the preview's own length.
 */
data class PreviewWaveform(
    val amplitudes: String,
    val durationMs: Long,
    /** Spectral-chroma fingerprint, used for strict audio-identity checks. */
    val fingerprint: ChromaFingerprint? = null,
)

/** Outcome of comparing a metadata candidate's preview with the local track. */
enum class WaveformVerdict {
    /** Envelope correlation is strong enough to confirm the recording. */
    VERIFIED,
    /** No usable evidence (no preview, download/decode failed, flat waveform). */
    UNVERIFIED,
    /** Both waveforms were decoded and clearly describe different audio. */
    MISMATCH,
}

/**
 * Pure waveform comparison used by the Janitor before it proposes a cloud
 * name/cover.
 *
 * Metadata providers return a 30-second preview of each candidate. A preview
 * is an excerpt, so it does not start at 0:00 and its window scale differs from
 * the full track's 400-window envelope. We resample the preview to the track's
 * window length and slide it across the track's envelope, then take the best
 * normalised correlation. The same recording keeps a high positive correlation
 * at the preview's real offset; unrelated audio stays low (or negative).
 */
object WaveformMatch {

    /** Correlation at or above this confirms a candidate's audio. */
    const val VERIFY_THRESHOLD = 0.60f

    /**
     * Correlation below this rejects a candidate's audio as a mismatch.
     * Scores are adjusted for the number of offsets tried (see [score]), so
     * unrelated audio stays near zero instead of reaching ~0.55 by chance.
     */
    const val MISMATCH_THRESHOLD = 0.55f

    /** Window count used when decoding a preview or a missing track waveform. */
    const val WINDOW_COUNT = 400

    private const val MIN_SAMPLES = 16
    private const val MIN_OVERLAP_WINDOWS = 8

    /**
     * Real RMS envelopes stay below ~0.85; the old peak extractor produced
     * values around 0.9-1.0. Such waveforms are not usable audio evidence.
     */
    private const val MAX_PLAUSIBLE_RMS = 0.85f

    /** Parsed, plausible envelope, or null when the text is unusable. */
    fun parse(raw: String?): FloatArray? {
        if (raw.isNullOrBlank()) return null
        val values = raw.split(',').mapNotNull { it.trim().toFloatOrNull() }
        if (values.size < MIN_SAMPLES) return null
        val max = values.maxOrNull() ?: return null
        if (max <= 0.0001f || max > MAX_PLAUSIBLE_RMS) return null
        if (values.all { it == 0f }) return null
        return values.toFloatArray()
    }

    /** Returns [raw] when it contains a usable envelope, else null. */
    fun usableTrackWaveform(raw: String?): String? = if (parse(raw) != null) raw else null

    /**
     * Correlates [preview] against [trackWaveform] at every possible offset and
     * returns the best score in 0..1, or null when there is no usable evidence.
     */
    fun score(
        trackWaveform: String?,
        trackDurationMs: Long,
        preview: PreviewWaveform?,
    ): Float? {
        if (trackDurationMs <= 0L || preview == null || preview.durationMs <= 0L) return null
        val track = parse(trackWaveform) ?: return null
        val previewSamples = parse(preview.amplitudes) ?: return null

        val trackWindowMs = trackDurationMs.toDouble() / track.size
        if (trackWindowMs <= 0.0) return null
        val previewWindows = (preview.durationMs / trackWindowMs).roundToInt()
        if (previewWindows < MIN_OVERLAP_WINDOWS) return null

        val length = previewWindows.coerceAtMost(track.size)
        if (length < MIN_OVERLAP_WINDOWS) return null
        val template = boxResample(previewSamples, length)

        var best = Float.NEGATIVE_INFINITY
        val lastOffset = track.size - length
        for (offset in 0..lastOffset) {
            val correlation = pearson(template, track, offset, length) ?: continue
            if (correlation > best) best = correlation
        }
        if (best == Float.NEGATIVE_INFINITY) return null

        // Taking the best correlation over every offset inflates the maximum
        // for unrelated audio: with N trials on L samples a random series
        // reaches about sqrt(2 ln N / L). Remove that chance ceiling so the
        // reported score reflects real agreement, not the search width.
        // With a single offset (full-length preview) there is no penalty.
        val trials = (lastOffset + 1).coerceAtLeast(1)
        val chance = if (trials <= 1) {
            0.0
        } else {
            sqrt(2.0 * ln(trials.toDouble()) / length).coerceAtMost(0.95)
        }
        val adjusted = ((best - chance) / (1.0 - chance)).coerceIn(0.0, 1.0)
        return adjusted.toFloat()
    }

    fun verdict(score: Float?): WaveformVerdict = when {
        score == null -> WaveformVerdict.UNVERIFIED
        score >= VERIFY_THRESHOLD -> WaveformVerdict.VERIFIED
        score < MISMATCH_THRESHOLD -> WaveformVerdict.MISMATCH
        else -> WaveformVerdict.UNVERIFIED
    }

    private fun boxResample(samples: FloatArray, target: Int): FloatArray {
        if (samples.size == target) return samples.copyOf()
        val out = FloatArray(target)
        for (i in 0 until target) {
            val start = ((i.toLong() * samples.size) / target).toInt().coerceIn(0, samples.size - 1)
            val end = (((i + 1).toLong() * samples.size + target - 1) / target)
                .toInt()
                .coerceIn(start + 1, samples.size)
            var sum = 0f
            for (j in start until end) sum += samples[j]
            out[i] = sum / (end - start)
        }
        return out
    }

    private fun pearson(
        template: FloatArray,
        series: FloatArray,
        offset: Int,
        length: Int,
    ): Float? {
        var sumT = 0.0
        var sumS = 0.0
        for (i in 0 until length) {
            sumT += template[i]
            sumS += series[offset + i]
        }
        val meanT = sumT / length
        val meanS = sumS / length
        var cov = 0.0
        var varT = 0.0
        var varS = 0.0
        for (i in 0 until length) {
            val dt = template[i] - meanT
            val ds = series[offset + i] - meanS
            cov += dt * ds
            varT += dt * dt
            varS += ds * ds
        }
        if (varT <= 1e-9 || varS <= 1e-9) return null
        return (cov / sqrt(varT * varS)).toFloat().coerceIn(-1f, 1f)
    }
}
