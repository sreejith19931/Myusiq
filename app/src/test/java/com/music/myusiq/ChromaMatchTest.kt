package com.music.myusiq

import com.music.myusiq.domain.usecase.ChromaFeatures
import com.music.myusiq.domain.usecase.ChromaMatch
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** Spectral-chroma verification: true excerpts align, unrelated audio does not. */
class ChromaMatchTest {

    @Test
    fun `excerpt of the same fingerprint is verified at its offset`() {
        val local = ChromaTestFixtures.randomFingerprint(400, seed = 7L)
        val preview = ChromaTestFixtures.excerpt(local, startFrame = 120, frames = 80)
        val score = ChromaMatch.score(local, preview)
        assertNotNull(score)
        assertTrue("expected ~1.0 for an exact excerpt, got $score", score!! >= 0.99f)
        assertTrue(ChromaMatch.verified(score))
    }

    @Test
    fun `unrelated fingerprint stays below the verify threshold`() {
        val local = ChromaTestFixtures.randomFingerprint(400, seed = 7L)
        val preview = ChromaTestFixtures.randomFingerprint(80, seed = 99L)
        val score = ChromaMatch.score(local, preview)
        assertNotNull(score)
        assertTrue("unrelated audio must stay low, got $score", score!! < ChromaMatch.VERIFY_THRESHOLD)
    }

    @Test
    fun `missing or too-short fingerprints are unverified`() {
        val local = ChromaTestFixtures.randomFingerprint(400, seed = 7L)
        val preview = ChromaTestFixtures.excerpt(local, startFrame = 10, frames = 40)
        assertNull(ChromaMatch.score(null, preview))
        assertNull(ChromaMatch.score(local, null))
        val longer = ChromaTestFixtures.randomFingerprint(500, seed = 3L)
        assertNull("a preview longer than the local track cannot be aligned", ChromaMatch.score(local, longer))
        assertNull(ChromaMatch.score(local, ChromaTestFixtures.randomFingerprint(4, seed = 5L)))
    }

    @Test
    fun `pcm melody excerpt aligns while noise does not`() {
        val sr = ChromaFeatures.SAMPLE_RATE
        val total = sr * 6
        val notes = doubleArrayOf(261.63, 329.63, 392.0, 440.0)
        val melody = FloatArray(total) { i ->
            val t = i.toDouble() / sr
            val note = notes[((t / 0.5).toInt()) % notes.size]
            (sin(2.0 * PI * note * t) * 0.5 + sin(2.0 * PI * note * 2.0 * t) * 0.2).toFloat()
        }
        val local = ChromaFeatures.fromPcm(melody)
        assertNotNull(local)

        // Start exactly on a frame boundary so the excerpt is frame-aligned.
        val start = ChromaFeatures.HOP * 20
        val preview = ChromaFeatures.fromPcm(melody.copyOfRange(start, start + sr * 3))
        assertNotNull(preview)
        val matchScore = ChromaMatch.score(local, preview)
        assertTrue("melody excerpt should verify, got $matchScore", ChromaMatch.verified(matchScore))

        var state = 123456789L
        val noise = FloatArray(sr * 3) {
            state = state * 6364136223846793005L + 1442695040888963407L
            ((state ushr 33).toInt() / 2147483647f) * 2f - 1f
        }
        val noiseFp = ChromaFeatures.fromPcm(noise)
        val noiseScore = ChromaMatch.score(local, noiseFp)
        assertTrue("noise must not verify, got $noiseScore", !ChromaMatch.verified(noiseScore))
    }
}
