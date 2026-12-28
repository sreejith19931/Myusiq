package com.music.myusiq.domain.usecase

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A compact spectral fingerprint of a recording: one 12-value pitch-class
 * (chroma) vector per ~93 ms frame, L2-normalised with the frame mean
 * removed. Unlike the RMS loudness envelope, chroma follows the notes and
 * harmony being played, so two different loud-mastered songs do not line up
 * by accident.
 */
class ChromaFingerprint(
    val frames: Int,
    val data: FloatArray,
) {
    init {
        require(frames > 0 && data.size == frames * PITCH_CLASSES) {
            "chroma data must be frames * $PITCH_CLASSES"
        }
    }

    companion object {
        const val PITCH_CLASSES = 12
    }
}

/** Converts mono PCM to fixed-rate chroma frames. Pure JVM, unit-testable. */
object ChromaFeatures {

    /** Fixed analysis rate shared by local tracks and previews. */
    const val SAMPLE_RATE = 11_025
    const val NFFT = 2_048
    const val HOP = 1_024

    private const val MIN_FREQ_HZ = 65.0
    private const val MAX_FREQ_HZ = 4_000.0
    private const val MIN_FRAMES = 16

    /**
     * Builds the chroma sequence for [samples] (mono, [sampleRate] Hz). The
     * same parameters are used for the local recording and provider previews,
     * so an excerpt of the same recording matches frame-for-frame.
     */
    fun fromPcm(samples: FloatArray, sampleRate: Int = SAMPLE_RATE): ChromaFingerprint? {
        if (sampleRate <= 0) return null
        val frames = 1 + (samples.size - NFFT) / HOP
        if (samples.size < NFFT || frames < MIN_FRAMES) return null

        val half = NFFT / 2
        val binPitchClass = IntArray(half) { -1 }
        for (k in 1 until half) {
            val freq = k.toDouble() * sampleRate / NFFT
            if (freq < MIN_FREQ_HZ || freq > MAX_FREQ_HZ) continue
            val midi = 69.0 + 12.0 * log2(freq / 440.0)
            binPitchClass[k] = ((midi.roundToInt() % 12) + 12) % 12
        }

        val window = FloatArray(NFFT) { i ->
            (0.5 - 0.5 * cos(2.0 * PI * i / (NFFT - 1))).toFloat()
        }
        val re = FloatArray(NFFT)
        val im = FloatArray(NFFT)
        val chroma = FloatArray(12)
        val data = FloatArray(frames * 12)

        for (frame in 0 until frames) {
            val base = frame * HOP
            for (i in 0 until NFFT) {
                re[i] = samples[base + i] * window[i]
                im[i] = 0f
            }
            fft(re, im)
            chroma.fill(0f)
            for (k in 1 until half) {
                val pc = binPitchClass[k]
                if (pc < 0) continue
                val mag = sqrt(re[k] * re[k] + im[k] * im[k])
                chroma[pc] += mag
            }
            var mean = 0f
            for (pc in 0 until 12) {
                // log compression like a cochlea/spectral-flux front end
                val v = ln(1.0 + chroma[pc] * 10.0).toFloat()
                chroma[pc] = v
                mean += v
            }
            mean /= 12f
            var normSq = 0f
            for (pc in 0 until 12) {
                val v = chroma[pc] - mean
                chroma[pc] = v
                normSq += v * v
            }
            val norm = sqrt(normSq)
            val outBase = frame * 12
            if (norm > 1e-6f) {
                for (pc in 0 until 12) data[outBase + pc] = chroma[pc] / norm
            }
        }
        return ChromaFingerprint(frames, data)
    }

    /** In-place iterative radix-2 FFT. */
    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wRe = cos(angle)
            val wIm = sin(angle)
            var i = 0
            while (i < n) {
                var curRe = 1.0
                var curIm = 0.0
                val halfLen = len / 2
                for (k in 0 until halfLen) {
                    val a = i + k
                    val b = a + halfLen
                    val vRe = (re[b] * curRe - im[b] * curIm).toFloat()
                    val vIm = (re[b] * curIm + im[b] * curRe).toFloat()
                    val uRe = re[a]
                    val uIm = im[a]
                    re[a] = uRe + vRe
                    im[a] = uIm + vIm
                    re[b] = uRe - vRe
                    im[b] = uIm - vIm
                    val nextRe = curRe * wRe - curIm * wIm
                    curIm = curRe * wIm + curIm * wRe
                    curRe = nextRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}

/**
 * Compares spectral-chroma fingerprints by sliding the preview across the
 * local recording and averaging the per-frame dot product at the best offset.
 * A true excerpt of the same recording scores ~0.9-0.98; unrelated audio
 * stays around 0-0.4.
 */
object ChromaMatch {

    /** Score at or above this confirms the preview is the same recording. */
    const val VERIFY_THRESHOLD = 0.75f

    private const val MIN_PREVIEW_FRAMES = 8

    /** Best alignment score in -1..1, or null when there is not enough data. */
    fun score(local: ChromaFingerprint?, preview: ChromaFingerprint?): Float? {
        if (local == null || preview == null) return null
        val m = preview.frames
        val n = local.frames
        if (m < MIN_PREVIEW_FRAMES || n <= m) return null
        val localData = local.data
        val previewData = preview.data
        var best = Float.NEGATIVE_INFINITY
        for (offset in 0..(n - m)) {
            var dot = 0f
            var l = offset * 12
            var p = 0
            for (frame in 0 until m) {
                dot += localData[l] * previewData[p] +
                    localData[l + 1] * previewData[p + 1] +
                    localData[l + 2] * previewData[p + 2] +
                    localData[l + 3] * previewData[p + 3] +
                    localData[l + 4] * previewData[p + 4] +
                    localData[l + 5] * previewData[p + 5] +
                    localData[l + 6] * previewData[p + 6] +
                    localData[l + 7] * previewData[p + 7] +
                    localData[l + 8] * previewData[p + 8] +
                    localData[l + 9] * previewData[p + 9] +
                    localData[l + 10] * previewData[p + 10] +
                    localData[l + 11] * previewData[p + 11]
                l += 12
                p += 12
            }
            val score = dot / m
            if (score > best) best = score
        }
        return best.coerceIn(0f, 1f)
    }

    fun verified(score: Float?): Boolean = score != null && score >= VERIFY_THRESHOLD
}
