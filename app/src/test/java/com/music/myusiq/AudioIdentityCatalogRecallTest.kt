package com.music.myusiq

import com.music.myusiq.domain.models.AudioIdentitySource
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.usecase.ChromaMatch
import com.music.myusiq.domain.usecase.LocalFingerprintLoader
import com.music.myusiq.domain.usecase.MatchSearchUseCase
import com.music.myusiq.domain.usecase.PreviewWaveform
import com.music.myusiq.domain.usecase.PreviewWaveformLoader
import com.music.myusiq.domain.usecase.WaveformMatch
import com.music.myusiq.utils.CloudMetadata
import com.music.myusiq.utils.CloudMetadataResolver
import com.music.myusiq.utils.OfflineGate
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * Tier 1 audio-identity recall: when the tags point at a song whose length or
 * audio does not match the file, the Janitor searches the same artist's
 * catalog, keeps candidates with the file's exact length, and accepts only a
 * spectrally (chroma) verified preview. The Aasa Kooda / Pavazha Malli case is
 * the reference: a file tagged as one single by an artist that really holds a
 * different single by the same artist.
 */
class AudioIdentityCatalogRecallTest {

    private val trackMs = 252_610L
    private val pavazhaUrl = "https://preview.test/pavazha.m4a"
    private val aasaUrl = "https://preview.test/aasa.m4a"

    private fun encode(values: FloatArray): String =
        values.joinToString(",") { String.format(Locale.US, "%.3f", it) }

    private fun smoothEnvelope(size: Int, variant: Int): FloatArray {
        val out = FloatArray(size)
        for (i in 0 until size) {
            val v = when (variant) {
                0 -> 0.28f + 0.12f * sin(i * 0.061f + 0.3f) + 0.08f * sin(i * 0.173f + 1.1f) + 0.05f * cos(i * 0.027f)
                else -> 0.30f + 0.14f * sin(i * 0.88f + 0.5f) + 0.06f * cos(i * 0.57f + 1.4f)
            }
            out[i] = v.coerceIn(0.02f, 0.75f)
        }
        return out
    }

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
    private val localChroma = ChromaTestFixtures.randomFingerprint(400, seed = 11L)
    private val matchingPreview = previewFrom(smoothEnvelope(400, 0), trackMs, startMs = 31_000L)
        .copy(fingerprint = ChromaTestFixtures.excerpt(localChroma, startFrame = 40, frames = 120))
    private val unrelatedPreview = previewFrom(smoothEnvelope(400, 1), trackMs, startMs = 44_000L)
        .copy(fingerprint = ChromaTestFixtures.randomFingerprint(120, seed = 99L))

    private fun taggedAasaKooda() = Song(
        id = 9001,
        title = "Aasa Kooda (From \"Think Indie\")",
        artist = "Sai Abhyankkar",
        album = "Aasa Kooda (From \"Think Indie\")",
        duration = trackMs.toInt(),
        path = "/storage/emulated/0/Music/Aasa Kooda (From _Think Indie_).mp3",
        albumId = 1,
    )

    private fun candidate(
        title: String,
        artist: String,
        album: String,
        durationMs: Long?,
        previewUrl: String?,
        confidence: Double = 0.9,
    ) = CloudMetadata(
        album = album,
        year = "2026",
        genre = "Tamil",
        artworkUrl = "https://example.test/cover.jpg",
        foundArtist = artist,
        foundTitle = title,
        matchConfidence = confidence,
        durationMs = durationMs,
        previewUrl = previewUrl,
    )

    private val aasaCandidate = candidate(
        title = "Aasa Kooda (From \"Think Indie\")",
        artist = "Sai Abhyankkar & Sai Smriti",
        album = "Aasa Kooda (From \"Think Indie\") - Single",
        durationMs = 215_510L,
        previewUrl = aasaUrl,
    )

    private val pavazhaCandidate = candidate(
        title = "Pavazha Malli (From \"Think Indie\")",
        artist = "Sai Abhyankkar, Shruti Haasan & Vivek",
        album = "Pavazha Malli (From \"Think Indie\") - Single",
        durationMs = 252_600L,
        previewUrl = pavazhaUrl,
    )

    private suspend fun collect(
        song: Song,
        searchResults: List<CloudMetadata>,
        artistCatalog: List<CloudMetadata>,
        previews: (String) -> PreviewWaveform?,
        onMismatch: () -> Unit = {},
        localLoader: LocalFingerprintLoader = LocalFingerprintLoader { _, _ -> localChroma },
    ): List<com.music.myusiq.domain.models.SuggestedMetadataItem> {
        mockkObject(CloudMetadataResolver)
        return try {
            coEvery { CloudMetadataResolver.searchMultiple(any(), any(), any()) } returns searchResults
            coEvery { CloudMetadataResolver.searchCatalogByArtist(any()) } returns artistCatalog
            val useCase = MatchSearchUseCase(
                PreviewWaveformLoader { _, url -> previews(url) },
                localLoader,
            )
            useCase.findMatches(
                song,
                suggestedYear = null,
                suggestedGenre = null,
                context = null,
                trackWaveform = localEnvelope,
                onAudioMismatch = onMismatch,
            ).toList()
        } finally {
            unmockkObject(CloudMetadataResolver)
        }
    }

    @Test
    fun `artist catalog recall identifies the real song and is never auto fixed`() = runBlocking {
        val song = taggedAasaKooda()
        var mismatch = false
        mockkObject(CloudMetadataResolver)
        val results = try {
            coEvery { CloudMetadataResolver.searchMultiple(any(), any(), any()) } returns listOf(aasaCandidate)
            coEvery { CloudMetadataResolver.searchCatalogByArtist(any()) } returns
                listOf(aasaCandidate, pavazhaCandidate)
            val useCase = MatchSearchUseCase(
                PreviewWaveformLoader { _, url ->
                    if (url == pavazhaUrl) matchingPreview else unrelatedPreview
                },
                LocalFingerprintLoader { _, _ -> localChroma },
            )
            useCase.findMatches(
                song,
                suggestedYear = null,
                suggestedGenre = null,
                context = null,
                trackWaveform = localEnvelope,
                onAudioMismatch = { mismatch = true },
            ).toList().also {
                coVerify { CloudMetadataResolver.searchCatalogByArtist("Sai Abhyankkar") }
            }
        } finally {
            unmockkObject(CloudMetadataResolver)
        }

        assertFalse("a verified replacement must not report a manual-search fallback", mismatch)
        assertEquals(1, results.size)
        val match = results.single()
        assertEquals("Pavazha Malli (From \"Think Indie\")", match.suggestedTitle)
        assertEquals("Sai Abhyankkar, Shruti Haasan & Vivek", match.suggestedArtist)
        assertEquals("Pavazha Malli (From \"Think Indie\") - Single", match.suggestedAlbum)
        assertEquals("2026", match.suggestedYear)
        assertTrue(match.audioReplacement)
        assertEquals(AudioIdentitySource.ARTIST_CATALOG, match.audioIdentitySource)
        assertTrue(match.waveformMatchScore!! >= WaveformMatch.VERIFY_THRESHOLD)
        assertTrue(match.chromaMatchScore!! >= ChromaMatch.VERIFY_THRESHOLD)
        assertFalse("audio-identified replacement must never auto-fix", MatchSearchUseCase.canAutoFix(song, match))
    }

    @Test
    fun `envelope match without chroma confirmation is rejected`() = runBlocking {
        val envelopeOnly = matchingPreview.copy(
            fingerprint = ChromaTestFixtures.randomFingerprint(120, seed = 123L)
        )
        var mismatch = false
        val results = collect(
            taggedAasaKooda(),
            searchResults = listOf(aasaCandidate),
            artistCatalog = listOf(pavazhaCandidate),
            previews = { envelopeOnly },
            onMismatch = { mismatch = true },
        )
        assertTrue("a loudness-envelope coincidence must not confirm a replacement", results.isEmpty())
        assertTrue("an unconfirmed replacement keeps the manual-search fallback", mismatch)
    }

    @Test
    fun `missing local fingerprint cannot confirm a replacement`() = runBlocking {
        var mismatch = false
        val results = collect(
            taggedAasaKooda(),
            searchResults = listOf(aasaCandidate),
            artistCatalog = listOf(pavazhaCandidate),
            previews = { matchingPreview },
            onMismatch = { mismatch = true },
            localLoader = LocalFingerprintLoader { _, _ -> null },
        )
        assertTrue(results.isEmpty())
        assertTrue(mismatch)
    }

    @Test
    fun `artist catalog recall rejects a candidate outside the tight length gate`() = runBlocking {
        // 5 s longer: inside the old 10 s / 5% tolerance, outside 3 s / 1%.
        val slightlyLonger = pavazhaCandidate.copy(durationMs = trackMs + 5_000L)
        var mismatch = false
        val results = collect(
            taggedAasaKooda(),
            searchResults = listOf(aasaCandidate),
            artistCatalog = listOf(slightlyLonger),
            previews = { matchingPreview },
            onMismatch = { mismatch = true },
        )
        assertTrue(results.isEmpty())
        assertTrue(mismatch)
    }

    @Test
    fun `artist catalog recall rejects a different artist with the same duration`() = runBlocking {
        val stranger = candidate(
            title = "Pavazha Malli (From \"Think Indie\")",
            artist = "Some Other Band",
            album = "Some Other Album - Single",
            durationMs = 252_500L,
            previewUrl = pavazhaUrl,
        )
        var mismatch = false
        val results = collect(
            taggedAasaKooda(),
            searchResults = listOf(aasaCandidate),
            artistCatalog = listOf(stranger),
            previews = { matchingPreview },
            onMismatch = { mismatch = true },
        )
        assertTrue(results.isEmpty())
        assertTrue("no verified replacement means the mismatch fallback stays", mismatch)
    }

    @Test
    fun `artist catalog recall requires a matching duration`() = runBlocking {
        val shortVersion = candidate(
            title = "Pavazha Malli Unplugged (From \"Think Indie\")",
            artist = "Sai Abhyankkar, Shruti Haasan & Vivek",
            album = "Pavazha Malli Unplugged (From \"Think Indie\") - Single",
            durationMs = 80_400L,
            previewUrl = pavazhaUrl,
        )
        var mismatch = false
        val results = collect(
            taggedAasaKooda(),
            searchResults = listOf(aasaCandidate),
            artistCatalog = listOf(shortVersion),
            previews = { matchingPreview },
            onMismatch = { mismatch = true },
        )
        assertTrue(results.isEmpty())
        assertTrue(mismatch)
    }

    @Test
    fun `artist catalog recall requires a waveform-verified preview`() = runBlocking {
        var mismatch = false
        val results = collect(
            taggedAasaKooda(),
            searchResults = listOf(aasaCandidate),
            artistCatalog = listOf(pavazhaCandidate),
            previews = { unrelatedPreview },
            onMismatch = { mismatch = true },
        )
        assertTrue(results.isEmpty())
        assertTrue(mismatch)
    }

    @Test
    fun `candidate the tags already describe is not marked as an audio replacement`() = runBlocking {
        val song = Song(
            id = 9002,
            title = "Aasa Kooda",
            artist = "Sai Abhyankkar & Sai Smriti",
            album = "Aasa Kooda - Single",
            duration = trackMs.toInt(),
            path = "/storage/emulated/0/Music/track.mp3",
            albumId = 1,
        )
        val shortSameTag = candidate(
            title = "Aasa Kooda",
            artist = "Sai Abhyankkar & Sai Smriti",
            album = "Aasa Kooda - Single",
            durationMs = 215_510L,
            previewUrl = aasaUrl,
        )
        val longSameTag = candidate(
            title = "Aasa Kooda",
            artist = "Sai Abhyankkar & Sai Smriti",
            album = "Aasa Kooda - Single",
            durationMs = 252_600L,
            previewUrl = pavazhaUrl,
        )
        var mismatch = false
        val results = collect(
            song,
            searchResults = listOf(shortSameTag),
            artistCatalog = listOf(longSameTag),
            previews = { matchingPreview },
            onMismatch = { mismatch = true },
        )
        assertTrue("a tag-consistent candidate is handled by the normal path, not audio recall", results.isEmpty())
        assertTrue(mismatch)
        assertNull(results.firstOrNull()?.audioIdentitySource)
    }

    @Test
    fun `artist catalog search is offline gated`() = runBlocking {
        OfflineGate.setOfflineOnlyForTest(true)
        try {
            val results = CloudMetadataResolver.searchCatalogByArtist("Sai Abhyankkar")
            assertTrue(results.isEmpty())
        } finally {
            OfflineGate.setOfflineOnlyForTest(false)
        }
    }
}
