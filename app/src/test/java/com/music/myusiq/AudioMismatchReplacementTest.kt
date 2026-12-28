package com.music.myusiq

import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.usecase.LocalFingerprintLoader
import com.music.myusiq.domain.usecase.MatchSearchUseCase
import com.music.myusiq.domain.usecase.MetadataField
import com.music.myusiq.domain.usecase.MetadataFixPlanner
import com.music.myusiq.domain.usecase.MetadataSource
import com.music.myusiq.domain.usecase.PreviewWaveform
import com.music.myusiq.domain.usecase.PreviewWaveformLoader
import com.music.myusiq.domain.usecase.TrackFixInput
import com.music.myusiq.domain.usecase.WaveformMatch
import com.music.myusiq.utils.CloudMetadata
import com.music.myusiq.utils.CloudMetadataResolver
import com.music.myusiq.utils.YouTubeTitleCleaner
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * A file's title/artist tags can point at the wrong song entirely. The Janitor
 * must identify the recording from its length and audio, using the album as
 * context, and never auto-apply such a replacement.
 */
class AudioMismatchReplacementTest {

    private val album = "O.M: Operation Mole (Original Motion Picture Soundtrack)"
    private val trackMs = 176_300L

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
    private val localChroma = ChromaTestFixtures.randomFingerprint(400, seed = 21L)
    private val matchingPreview = previewFrom(smoothEnvelope(400, 0), trackMs, startMs = 31_000L)
        .copy(fingerprint = ChromaTestFixtures.excerpt(localChroma, startFrame = 30, frames = 120))
    private val unrelatedPreview = previewFrom(smoothEnvelope(400, 1), trackMs, startMs = 44_000L)
        .copy(fingerprint = ChromaTestFixtures.randomFingerprint(120, seed = 77L))

    private fun wrongTagsSong() = Song(
        id = 7432,
        title = "Alaakaa Loova Unplugged (From \"O.M: Operation Mole\")",
        artist = "Sai Abhyankkar & Rokesh",
        album = album,
        duration = trackMs.toInt(),
        path = "/storage/emulated/0/Download/track.mp3",
        albumId = 1,
    )

    private fun candidate(
        title: String,
        artist: String,
        album: String = this.album,
        durationMs: Long?,
        previewUrl: String?,
        confidence: Double = 0.5,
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

    private val wrongCandidate = candidate(
        title = "Alaakaa Loova Unplugged (From \"O.M: Operation Mole\")",
        artist = "Sai Abhyankkar & Rokesh",
        durationMs = 73_669L,
        previewUrl = "https://preview.test/unplugged.m4a",
    )

    private val actualCandidate = candidate(
        title = "FA FA FA (From \"O.M: Operation Mole\")",
        artist = "Sai Abhyankkar & Thamizh Aadhavan",
        durationMs = 176_220L,
        previewUrl = "https://preview.test/fafafa.m4a",
    )

    @Test
    fun `wrong tags are replaced by album-context audio match`() = runBlocking {
        val song = wrongTagsSong()
        val albumQuery = YouTubeTitleCleaner.cleanAlbum(album)
        mockkObject(CloudMetadataResolver)
        try {
            coEvery { CloudMetadataResolver.searchMultiple(any(), any(), any()) } answers {
                val query = firstArg<String>()
                if (query == albumQuery) listOf(actualCandidate, wrongCandidate) else listOf(wrongCandidate)
            }
            coEvery { CloudMetadataResolver.searchCatalogByArtist(any()) } returns emptyList()
            var mismatch = false
            val loader = PreviewWaveformLoader { _, url ->
                if (url == "https://preview.test/fafafa.m4a") matchingPreview else unrelatedPreview
            }
            val results = MatchSearchUseCase(
                loader,
                LocalFingerprintLoader { _, _ -> localChroma },
            ).findMatches(
                song,
                suggestedYear = null,
                suggestedGenre = null,
                context = null,
                trackWaveform = localEnvelope,
                onAudioMismatch = { mismatch = true },
            ).toList()

            assertFalse("a verified replacement must not report a mismatch fallback", mismatch)
            assertEquals(1, results.size)
            val match = results.single()
            assertEquals("FA FA FA (From \"O.M: Operation Mole\")", match.suggestedTitle)
            assertEquals("Sai Abhyankkar & Thamizh Aadhavan", match.suggestedArtist)
            assertTrue(match.audioReplacement)
            assertTrue(match.waveformMatchScore!! >= WaveformMatch.VERIFY_THRESHOLD)
            assertFalse("audio replacement is never auto-fixed", MatchSearchUseCase.canAutoFix(song, match))
            // The album pass searches the cleaned album but scores with the
            // cleaned title and artist, not blank strings.
            coVerify { CloudMetadataResolver.searchMultiple(albumQuery, any(), any()) }
        } finally {
            unmockkObject(CloudMetadataResolver)
        }
    }

    @Test
    fun `duration conflict without a verified replacement reports audio mismatch`() = runBlocking {
        mockkObject(CloudMetadataResolver)
        try {
            coEvery { CloudMetadataResolver.searchMultiple(any(), any(), any()) } returns listOf(wrongCandidate)
            coEvery { CloudMetadataResolver.searchCatalogByArtist(any()) } returns emptyList()
            var mismatch = false
            val results = MatchSearchUseCase(PreviewWaveformLoader { _, _ -> unrelatedPreview }).findMatches(
                wrongTagsSong(),
                suggestedYear = null,
                suggestedGenre = null,
                context = null,
                trackWaveform = localEnvelope,
                onAudioMismatch = { mismatch = true },
            ).toList()

            assertTrue("wrong-length metadata must signal an audio mismatch", mismatch)
            assertTrue(results.isEmpty())
        } finally {
            unmockkObject(CloudMetadataResolver)
        }
    }

    @Test
    fun `waveform conflict without a verified replacement reports audio mismatch`() = runBlocking {
        val song = Song(
            id = 7858,
            title = "Alaakaa Loova",
            artist = "Sai Abhyankkar & Rokesh",
            album = "Alaakaa Loova - Single",
            duration = 210_260,
            path = "/storage/emulated/0/Music/track.mp3",
            albumId = 1,
        )
        val local = encode(smoothEnvelope(400, 0))
        val preview = previewFrom(smoothEnvelope(400, 1), 210_260L, startMs = 44_000L)
        val meta = candidate(
            title = "Alaakaa Loova",
            artist = "Sai Abhyankkar & Rokesh",
            album = "Alaakaa Loova - Single",
            durationMs = 210_197L,
            previewUrl = "https://preview.test/wrong.m4a",
            confidence = 0.9,
        )
        mockkObject(CloudMetadataResolver)
        try {
            coEvery { CloudMetadataResolver.searchMultiple(any(), any(), any()) } returns listOf(meta)
            coEvery { CloudMetadataResolver.searchCatalogByArtist(any()) } returns emptyList()
            var mismatch = false
            val results = MatchSearchUseCase(PreviewWaveformLoader { _, _ -> preview }).findMatches(
                song,
                suggestedYear = null,
                suggestedGenre = null,
                context = null,
                trackWaveform = local,
                onAudioMismatch = { mismatch = true },
            ).toList()

            assertTrue("mismatched preview must signal an audio mismatch", mismatch)
            assertTrue(results.isEmpty())
        } finally {
            unmockkObject(CloudMetadataResolver)
        }
    }

    @Test
    fun `album context requires same language and recording version`() {
        assertTrue(
            CloudMetadataResolver.sameAlbumForAudioReplacement(
                "O.M: Operation Mole (Original Motion Picture Soundtrack)",
                "O.M: Operation Mole (Original Motion Picture Soundtrack)",
            ),
        )
        assertFalse(
            "different language releases are not the same album",
            CloudMetadataResolver.sameAlbumForAudioReplacement(
                "O.M: Operation Mole (Original Motion Picture Soundtrack) [Tamil]",
                "O.M: Operation Mole (Original Motion Picture Soundtrack) [Telugu]",
            ),
        )
        assertFalse(
            "unplugged and plain albums are different releases",
            CloudMetadataResolver.sameAlbumForAudioReplacement(
                "Alaakaa Loova Unplugged - Single",
                "Alaakaa Loova - Single",
            ),
        )
        assertFalse(
            "generic albums are not context",
            CloudMetadataResolver.sameAlbumForAudioReplacement("Unknown Album", "Unknown Album"),
        )
    }

    @Test
    fun `planner prefers online values only for audio replacement`() {
        val input = TrackFixInput(
            currentTitle = "Alaakaa Loova Unplugged",
            currentArtist = "Sai Abhyankkar & Rokesh",
            currentAlbum = "O.M: Operation Mole (Original Motion Picture Soundtrack)",
            currentYear = "2026",
            currentGenre = "Tamil",
            tagTitle = "Alaakaa Loova Unplugged",
            tagArtist = "Sai Abhyankkar & Rokesh",
            tagAlbum = "O.M: Operation Mole (Original Motion Picture Soundtrack)",
            tagYear = "2026",
            tagGenre = "Tamil",
            onlineTitle = "FA FA FA (From \"O.M: Operation Mole\")",
            onlineArtist = "Sai Abhyankkar & Thamizh Aadhavan",
            onlineAlbum = "O.M: Operation Mole (Original Motion Picture Soundtrack)",
            onlineYear = "2026",
            onlineGenre = "Tamil",
            preferOnline = true,
        )
        val plan = MetadataFixPlanner.plan(input)
        assertEquals("FA FA FA (From \"O.M: Operation Mole\")", plan.title.value)
        assertEquals("Sai Abhyankkar & Thamizh Aadhavan", plan.artist.value)
        assertEquals(MetadataSource.ONLINE, plan.title.source)
        assertTrue(plan.changed.contains(MetadataField.TITLE))
        assertTrue(plan.changed.contains(MetadataField.ARTIST))

        val tagFirst = MetadataFixPlanner.plan(input.copy(preferOnline = false))
        assertEquals("Alaakaa Loova Unplugged", tagFirst.title.value)
        assertEquals(MetadataSource.FILE_TAG, tagFirst.title.source)
        assertFalse(tagFirst.changed.contains(MetadataField.TITLE))
    }
}
