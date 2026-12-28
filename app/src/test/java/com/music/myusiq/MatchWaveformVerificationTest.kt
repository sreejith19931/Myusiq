package com.music.myusiq

import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.SuggestedMetadataItem
import com.music.myusiq.domain.usecase.MatchSearchUseCase
import com.music.myusiq.domain.usecase.PreviewWaveform
import com.music.myusiq.domain.usecase.PreviewWaveformLoader
import com.music.myusiq.domain.usecase.WaveformMatch
import com.music.myusiq.utils.CloudMetadata
import com.music.myusiq.utils.CloudMetadataResolver
import io.mockk.coEvery
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * Janitor suggestions must be confirmed by the track's actual waveform, not
 * only by tags/filename. Alaakaa Loova is the reference case: a file tagged
 * "Unplugged" but holding the 3:30 original.
 */
class MatchWaveformVerificationTest {

    private val trackMs = 210_260L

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

    /** Simulates a 30 s preview decoded at 400 windows from [startMs]. */
    private fun previewFrom(
        track: FloatArray,
        trackDurationMs: Long,
        startMs: Long,
        durationMs: Long = 30_000L,
    ): PreviewWaveform {
        val samples = 400
        val out = FloatArray(samples)
        val lastIndex = track.size - 1
        for (i in 0 until samples) {
            val t = startMs + durationMs * i / (samples - 1)
            val pos = (t.toDouble() / trackDurationMs) * lastIndex
            val lo = pos.toInt().coerceIn(0, lastIndex)
            val hi = (lo + 1).coerceAtMost(lastIndex)
            val frac = (pos - lo).toFloat()
            out[i] = track[lo] + (track[hi] - track[lo]) * frac
        }
        return PreviewWaveform(encode(out), durationMs)
    }

    private val localEnvelope = encode(smoothEnvelope(400, 0))
    private val matchingPreview = previewFrom(smoothEnvelope(400, 0), trackMs, startMs = 31_000L)
    private val unrelatedPreview = previewFrom(smoothEnvelope(400, 1), trackMs, startMs = 44_000L)

    private fun song(
        title: String = "Alaakaa Loova",
        album: String = "Alaakaa Loova - Single",
        durationMs: Int = trackMs.toInt(),
    ) = Song(
        id = 7858,
        title = title,
        artist = "Sai Abhyankkar & Rokesh",
        album = album,
        duration = durationMs,
        path = "/storage/emulated/0/Music/track.mp3",
        albumId = 1,
    )

    private fun candidate(
        title: String = "Alaakaa Loova",
        album: String = "Alaakaa Loova - Single",
        durationMs: Long? = 210_197L,
        confidence: Double = 0.2,
        previewUrl: String? = "https://preview.test/clip.m4a",
    ) = CloudMetadata(
        album = album,
        year = "2026",
        genre = "Pop",
        artworkUrl = "https://example.test/cover.jpg",
        foundArtist = "Sai Abhyankkar & Rokesh",
        foundTitle = title,
        matchConfidence = confidence,
        durationMs = durationMs,
        previewUrl = previewUrl,
    )

    private fun collect(
        song: Song,
        meta: CloudMetadata,
        preview: PreviewWaveform?,
        trackWaveform: String? = localEnvelope,
    ): List<SuggestedMetadataItem> {
        mockkObject(CloudMetadataResolver)
        return try {
            coEvery { CloudMetadataResolver.searchMultiple(any(), any(), any()) } returns listOf(meta)
            coEvery { CloudMetadataResolver.searchCatalogByArtist(any()) } returns emptyList()
            val useCase = MatchSearchUseCase(PreviewWaveformLoader { _, _ -> preview })
            runBlocking {
                useCase.findMatches(
                    song,
                    suggestedYear = null,
                    suggestedGenre = null,
                    context = null,
                    trackWaveform = trackWaveform,
                ).toList()
            }
        } finally {
            unmockkObject(CloudMetadataResolver)
        }
    }

    @Test
    fun `matching preview is accepted and boosts confidence`() {
        val meta = candidate(confidence = 0.2)
        val verified = collect(song(), meta, matchingPreview)
        assertEquals(1, verified.size)
        val score = verified.first().waveformMatchScore
        assertNotNull(score)
        assertTrue("verified preview should reach threshold, got $score", score!! >= WaveformMatch.VERIFY_THRESHOLD)
        assertEquals("https://preview.test/clip.m4a", verified.first().previewUrl)
        // 0.2 base + 0.15 title + 0.15 near duration + 0.10 album + 0.10 waveform
        assertEquals(0.70f, verified.first().confidenceScore, 0.001f)

        val unchecked = collect(song(), meta, matchingPreview, trackWaveform = null)
        assertEquals(1, unchecked.size)
        assertEquals(null, unchecked.first().waveformMatchScore)
        assertEquals(0.60f, unchecked.first().confidenceScore, 0.001f)
    }

    @Test
    fun `mismatched preview is rejected even when text and duration agree`() {
        val result = collect(song(), candidate(confidence = 0.9), unrelatedPreview)
        assertTrue("unrelated audio must not be proposed", result.isEmpty())
    }

    @Test
    fun `unverified preview keeps existing behaviour without a boost`() {
        val result = collect(song(), candidate(confidence = 0.2), preview = null)
        assertEquals(1, result.size)
        assertEquals(null, result.first().waveformMatchScore)
        assertEquals(0.60f, result.first().confidenceScore, 0.001f)
    }

    @Test
    fun `cross-version candidate is rescued only when waveform is verified`() {
        val unpluggedSong = song(
            title = "Alaakaa Loova Unplugged",
            album = "Alaakaa Loova Unplugged - Single",
        )
        val originalMeta = candidate(
            title = "Alaakaa Loova",
            album = "Alaakaa Loova - Single",
            confidence = 0.5,
        )

        assertFalse(
            "strict text check must still reject a different version",
            CloudMetadataResolver.isAcceptableMatch(
                "Alaakaa Loova Unplugged",
                "Sai Abhyankkar & Rokesh",
                "Alaakaa Loova",
                "Sai Abhyankkar & Rokesh",
                "Alaakaa Loova Unplugged - Single",
                "Alaakaa Loova - Single",
            ),
        )
        assertTrue(
            "relaxed compatibility should allow the base title",
            CloudMetadataResolver.isAcceptableMatch(
                "Alaakaa Loova Unplugged",
                "Sai Abhyankkar & Rokesh",
                "Alaakaa Loova",
                "Sai Abhyankkar & Rokesh",
                "Alaakaa Loova Unplugged - Single",
                "Alaakaa Loova - Single",
                ignoreVersion = true,
            ),
        )

        val rescued = collect(unpluggedSong, originalMeta, matchingPreview)
        assertEquals("verified audio should rescue the mislabelled version", 1, rescued.size)
        val item = rescued.first()
        assertTrue(item.waveformMatchScore!! >= WaveformMatch.VERIFY_THRESHOLD)
        assertEquals("Alaakaa Loova", item.suggestedTitle)
        assertFalse(
            "a rescued different-version match must never auto-fix",
            MatchSearchUseCase.canAutoFix(unpluggedSong, item),
        )

        assertTrue(
            "without usable preview audio the cross-version candidate stays rejected",
            collect(unpluggedSong, originalMeta, preview = null).isEmpty(),
        )
        assertTrue(
            "without a local waveform the cross-version candidate stays rejected",
            collect(unpluggedSong, originalMeta, matchingPreview, trackWaveform = null).isEmpty(),
        )
        // Mismatched audio is rejected outright, not rescued.
        assertTrue(collect(unpluggedSong, originalMeta, unrelatedPreview).isEmpty())
    }

    @Test
    fun `cross-version rescue still needs a matching known duration`() {
        val unpluggedSong = song(
            title = "Alaakaa Loova Unplugged",
            album = "Alaakaa Loova Unplugged - Single",
        )
        val unplugged = candidate(
            title = "Alaakaa Loova Unplugged",
            album = "Alaakaa Loova Unplugged - Single",
            durationMs = 73_669L,
            confidence = 0.9,
        )
        assertTrue(collect(unpluggedSong, unplugged, matchingPreview).isEmpty())

        val noDuration = candidate(
            title = "Alaakaa Loova",
            album = "Alaakaa Loova - Single",
            durationMs = null,
            confidence = 0.5,
        )
        assertTrue(collect(unpluggedSong, noDuration, matchingPreview).isEmpty())
    }

    @Test
    fun `canAutoFix refuses a checked waveform below verify threshold`() {
        val local = song()
        val meta = SuggestedMetadataItem(
            matchId = "m",
            originalSong = local,
            suggestedTitle = "Alaakaa Loova",
            suggestedArtist = "Sai Abhyankkar & Rokesh",
            suggestedAlbum = "Alaakaa Loova - Single",
            suggestedYear = "2026",
            suggestedGenre = null,
            suggestedArtUri = "https://example.test/cover.jpg",
            confidenceScore = 0.95f,
            durationMs = 210_197L,
            waveformMatchScore = WaveformMatch.VERIFY_THRESHOLD - 0.01f,
        )
        assertFalse(MatchSearchUseCase.canAutoFix(local, meta))
        assertTrue(MatchSearchUseCase.canAutoFix(local, meta.copy(waveformMatchScore = WaveformMatch.VERIFY_THRESHOLD)))
        assertTrue(MatchSearchUseCase.canAutoFix(local, meta.copy(waveformMatchScore = null)))
    }

    @Test
    fun `verified candidates helper drops mismatches and ranks verified first`() = runBlocking {
        val wrong = candidate(title = "Wrong Song", previewUrl = "https://preview.test/wrong")
        val unverified = candidate(title = "Maybe", previewUrl = null)
        val verified = candidate(title = "Alaakaa Loova", previewUrl = "https://preview.test/ok")
        val loader = PreviewWaveformLoader { _, url ->
            when (url) {
                "https://preview.test/wrong" -> unrelatedPreview
                "https://preview.test/ok" -> matchingPreview
                else -> null
            }
        }
        val useCase = MatchSearchUseCase(loader)
        val picked = useCase.verifiedCandidates(null, localEnvelope, trackMs, listOf(wrong, unverified, verified))
        assertEquals(listOf("Alaakaa Loova", "Maybe"), picked.map { it.foundTitle })
    }

    @Test
    fun `relaxed matching still rejects a different song`() {
        assertFalse(
            CloudMetadataResolver.isAcceptableMatch(
                "Alaakaa Loova Unplugged",
                "Sai Abhyankkar & Rokesh",
                "Some Other Song",
                "Sai Abhyankkar & Rokesh",
                "Alaakaa Loova Unplugged - Single",
                "Some Other Album - Single",
                ignoreVersion = true,
            ),
        )
        assertEquals("alaakaa loova", CloudMetadataResolver.baseTitle("Alaakaa Loova Unplugged (From \"OM\") [Tamil]"))
    }
}
