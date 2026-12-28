package com.music.myusiq

import com.music.myusiq.domain.usecase.ChromaFingerprint
import kotlin.math.sqrt

/** Deterministic chroma fingerprints for tests: an excerpt of the same
 * fingerprint aligns strongly; another seed does not. */
object ChromaTestFixtures {

    fun randomFingerprint(frames: Int, seed: Long): ChromaFingerprint {
        var state = seed * 6364136223846793005L + 1442695040888963407L
        val data = FloatArray(frames * 12)
        for (f in 0 until frames) {
            val base = f * 12
            var mean = 0f
            for (pc in 0 until 12) {
                state = state * 6364136223846793005L + 1442695040888963407L
                val v = ((state ushr 33).toInt() / 2147483647f) * 2f - 1f
                data[base + pc] = v
                mean += v
            }
            mean /= 12f
            var normSq = 0f
            for (pc in 0 until 12) {
                val v = data[base + pc] - mean
                data[base + pc] = v
                normSq += v * v
            }
            val norm = sqrt(normSq).coerceAtLeast(1e-6f)
            for (pc in 0 until 12) data[base + pc] /= norm
        }
        return ChromaFingerprint(frames, data)
    }

    fun excerpt(source: ChromaFingerprint, startFrame: Int, frames: Int): ChromaFingerprint {
        val start = startFrame * 12
        return ChromaFingerprint(frames, source.data.copyOfRange(start, start + frames * 12))
    }
}
