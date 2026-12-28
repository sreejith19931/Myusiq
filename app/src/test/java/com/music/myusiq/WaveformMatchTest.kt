package com.music.myusiq

import com.music.myusiq.domain.usecase.PreviewWaveform
import com.music.myusiq.domain.usecase.WaveformMatch
import com.music.myusiq.domain.usecase.WaveformVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** Pure waveform verification used by the Janitor before proposing a match. */
class WaveformMatchTest {

    private val trackDurationMs = 210_000L
    private val previewDurationMs = 30_000L

    private fun encode(values: FloatArray): String =
        values.joinToString(",") { String.format(Locale.US, "%.3f", it) }

    private fun smoothEnvelope(size: Int, variant: Int): FloatArray {
        val out = FloatArray(size)
        for (i in 0 until size) {
            val v = when (variant) {
                // Slow song-like dynamics.
                0 -> 0.28f + 0.12f * sin(i * 0.061f + 0.3f) + 0.08f * sin(i * 0.173f + 1.1f) + 0.05f * cos(i * 0.027f)
                // A much faster rhythmic pattern that cannot align with the slow envelope.
                else -> 0.30f + 0.14f * sin(i * 0.88f + 0.5f) + 0.06f * cos(i * 0.57f + 1.4f)
            }
            out[i] = v.coerceIn(0.02f, 0.75f)
        }
        return out
    }

    /** Simulates a 30 s preview decoded at [previewWindows] samples from [startMs]. */
    private fun previewFrom(
        track: FloatArray,
        trackMs: Long,
        startMs: Long,
        durationMs: Long,
        previewWindows: Int = 400,
    ): PreviewWaveform {
        val out = FloatArray(previewWindows)
        val lastIndex = track.size - 1
        for (i in 0 until previewWindows) {
            val t = startMs + durationMs * i / (previewWindows - 1).coerceAtLeast(1)
            val pos = (t.toDouble() / trackMs) * lastIndex
            val lo = pos.toInt().coerceIn(0, lastIndex)
            val hi = (lo + 1).coerceAtMost(lastIndex)
            val frac = (pos - lo).toFloat()
            out[i] = track[lo] + (track[hi] - track[lo]) * frac
        }
        return PreviewWaveform(encode(out), durationMs)
    }

    @Test
    fun `identical full-length preview is verified`() {
        val track = smoothEnvelope(400, 0)
        val preview = PreviewWaveform(encode(track), trackDurationMs)
        val score = WaveformMatch.score(encode(track), trackDurationMs, preview)
        assertNotNull(score)
        assertTrue("expected high correlation, got $score", score!! >= WaveformMatch.VERIFY_THRESHOLD)
        assertEquals(WaveformVerdict.VERIFIED, WaveformMatch.verdict(score))
    }

    @Test
    fun `preview excerpt at an arbitrary offset is verified`() {
        val track = smoothEnvelope(400, 0)
        for (startMs in listOf(0L, 42_000L, 95_000L, 155_000L)) {
            val preview = previewFrom(track, trackDurationMs, startMs, previewDurationMs)
            val score = WaveformMatch.score(encode(track), trackDurationMs, preview)
            assertNotNull("no score at offset $startMs", score)
            assertTrue(
                "offset $startMs should verify, got $score",
                score!! >= WaveformMatch.VERIFY_THRESHOLD,
            )
        }
    }

    @Test
    fun `unrelated preview is a mismatch`() {
        val track = smoothEnvelope(400, 0)
        val other = smoothEnvelope(400, 1)
        val preview = previewFrom(other, trackDurationMs, 60_000L, previewDurationMs)
        val score = WaveformMatch.score(encode(track), trackDurationMs, preview)
        assertNotNull("unrelated audio should still produce a score", score)
        assertTrue(
            "unrelated audio must stay below mismatch threshold, got $score",
            score!! < WaveformMatch.MISMATCH_THRESHOLD,
        )
        assertEquals(WaveformVerdict.MISMATCH, WaveformMatch.verdict(score))
    }

    @Test
    fun `between thresholds is unverified`() {
        assertEquals(WaveformVerdict.UNVERIFIED, WaveformMatch.verdict(0.57f))
        assertEquals(WaveformVerdict.UNVERIFIED, WaveformMatch.verdict(null))
        assertEquals(WaveformVerdict.VERIFIED, WaveformMatch.verdict(0.60f))
        assertEquals(WaveformVerdict.MISMATCH, WaveformMatch.verdict(0.54f))
    }

    @Test
    fun `missing invalid flat and saturated waveforms are not usable`() {
        assertNull(WaveformMatch.parse(null))
        assertNull(WaveformMatch.parse(""))
        assertNull(WaveformMatch.parse("not,numbers"))
        assertNull(WaveformMatch.parse(List(40) { "0.0" }.joinToString(",")))
        assertNull(WaveformMatch.parse(List(40) { "0.95" }.joinToString(",")))
        assertNull(WaveformMatch.parse(List(8) { "0.3" }.joinToString(",")))
        assertNull(WaveformMatch.usableTrackWaveform("0.9,0.9,0.9,0.9,0.9,0.9,0.9,0.9,0.9,0.9,0.9,0.9,0.9,0.9,0.9,0.9,0.9"))

        val track = smoothEnvelope(400, 0)
        val valid = encode(track)
        assertEquals(valid, WaveformMatch.usableTrackWaveform(valid))
        assertNull(WaveformMatch.score(valid, trackDurationMs, null))
        assertNull(WaveformMatch.score(null, trackDurationMs, PreviewWaveform(valid, trackDurationMs)))
        assertNull(WaveformMatch.score(valid, 0L, PreviewWaveform(valid, trackDurationMs)))
    }

    @Test
    fun `preview far shorter than a track window is not scored`() {
        val track = smoothEnvelope(400, 0)
        // 400 windows over a 10 minute track = 1.5 s per window; a 3 s clip
        // covers only ~2 windows, too little to compare.
        val preview = previewFrom(track, 600_000L, 100_000L, 3_000L)
        assertNull(WaveformMatch.score(encode(track), 600_000L, preview))
    }
}
