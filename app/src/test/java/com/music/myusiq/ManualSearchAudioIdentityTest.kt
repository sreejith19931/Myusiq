package com.music.myusiq

import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.usecase.ChromaMatch
import com.music.myusiq.domain.usecase.LocalFingerprintLoader
import com.music.myusiq.domain.usecase.MatchSearchUseCase
import com.music.myusiq.domain.usecase.PreviewWaveform
import com.music.myusiq.domain.usecase.PreviewWaveformLoader
import com.music.myusiq.utils.CloudMetadata
import com.music.myusiq.utils.CloudMetadataResolver
import com.music.myusiq.utils.OfflineGate
import com.music.myusiq.utils.YouTubeTitleCleaner
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * Manual "Search Online & Fix Metadata": the search runs the same audio
 * identity process as the scan (keyword hits + album/artist catalog recall,
 * tight duration gate, spectral-chroma verification, verified matches first)
 * instead of trusting artist/title keywords alone.
 */
class ManualSearchAudioIdentityTest {

    private val trackMs = 236_081L
    private val correctUrl = "https://preview.test/veera-tamil.m4a"
    private val teluguUrl = "https://preview.test/veera-telugu.m4a"
    private val wrongUrl = "https://preview.test/other.m4a"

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
        .copy(fingerprint = ChromaTestFixtures.excerpt(localChroma, startFrame = 40, frames = 120))
    private val unrelatedPreview = previewFrom(smoothEnvelope(400, 1), trackMs, startMs = 44_000L)
        .copy(fingerprint = ChromaTestFixtures.randomFingerprint(120, seed = 77L))

    private fun multiArtistTrack() = Song(
        id = 7001,
        title = "Veera Veera (From \"OM Chapter 1: Udhiram - The Blood Wood\") [Tamil]",
        artist = "Sai Abhyankkar & Rokesh",
        album = "OM Chapter 1: Udhiram - The Blood Wood",
        duration = trackMs.toInt(),
        path = "/storage/emulated/0/Music/Veera Veera.mp3",
        albumId = 1,
    )

    private fun candidate(
        title: String,
        artist: String,
        album: String,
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

    private val wrongKeywordHit = candidate(
        title = "Alaakaa Loova",
        artist = "Sai Abhyankkar & Rokesh",
        album = "Alaakaa Loova - Single",
        durationMs = 210_197L,
        previewUrl = wrongUrl,
        confidence = 0.9,
    )
    private val correctTamil = candidate(
        title = "Veezha Veera (From \"OM Chapter 1: Udhiram - The Blood Wood\") [Tamil]",
        artist = "Sai Abhyankkar, Tippu & Arun Srinivasan",
        album = "Veezha Veera [Tamil] - Single",
        durationMs = trackMs,
        previewUrl = correctUrl,
        confidence = 0.4,
    )
    private val wrongTelugu = candidate(
        title = "Veera Veera [Telugu]",
        artist = "Sai Abhyankkar, Tippu & Arun Srinivasan",
        album = "Veera Veera [Telugu] - Single",
        durationMs = trackMs,
        previewUrl = teluguUrl,
        confidence = 0.5,
    )

    private suspend fun search(
        song: Song,
        query: String,
        keywordResults: List<CloudMetadata>,
        artistCatalog: List<CloudMetadata>,
        previews: (String) -> PreviewWaveform?,
        localLoader: LocalFingerprintLoader = LocalFingerprintLoader { _, _ -> localChroma },
        albumResults: List<CloudMetadata> = emptyList(),
    ): List<CloudMetadata> {
        mockkObject(CloudMetadataResolver)
        return try {
            coEvery { CloudMetadataResolver.searchMultiple(any(), any(), any()) } answers {
                if (firstArg<String>() == "OM Chapter 1: Udhiram - The Blood Wood") albumResults else keywordResults
            }
            coEvery { CloudMetadataResolver.searchCatalogByArtist(any()) } answers {
                if (firstArg<String>() == "Sai Abhyankkar") artistCatalog else emptyList()
            }
            coEvery { CloudMetadataResolver.enrich(any(), any(), any()) } answers { firstArg() }
            val useCase = MatchSearchUseCase(
                PreviewWaveformLoader { _, url -> previews(url) },
                localLoader,
            )
            useCase.searchByIdentity(
                context = null,
                song = song,
                query = query,
                trackWaveform = localEnvelope,
            )
        } finally {
            unmockkObject(CloudMetadataResolver)
        }
    }

    @Test
    fun `audio verified catalog match is promoted above keyword hits`() = runBlocking {
        val results = search(
            song = multiArtistTrack(),
            query = "Sai Abhyankkar & Rokesh Veera Veera",
            keywordResults = listOf(wrongKeywordHit),
            artistCatalog = listOf(correctTamil, wrongTelugu),
            previews = { url ->
                when (url) {
                    correctUrl -> matchingPreview
                    teluguUrl, wrongUrl -> unrelatedPreview
                    else -> null
                }
            },
        )
        assertTrue("expected a match", results.isNotEmpty())
        val top = results.first()
        assertEquals("Veezha Veera (From \"OM Chapter 1: Udhiram - The Blood Wood\") [Tamil]", top.foundTitle)
        assertTrue("verified match must be flagged", top.audioVerified)
        assertEquals(1.0, top.matchConfidence, 0.0001)
        assertFalse("keyword fallback must stay unverified", results.drop(1).any { it.audioVerified })
        assertTrue(results.any { it.foundTitle == "Alaakaa Loova" })
    }

    @Test
    fun `multi artist tag recalls the primary artist catalog`() = runBlocking {
        mockkObject(CloudMetadataResolver)
        try {
            coEvery { CloudMetadataResolver.searchMultiple(any(), any(), any()) } returns emptyList()
            coEvery { CloudMetadataResolver.searchCatalogByArtist(any()) } answers {
                if (firstArg<String>() == "Sai Abhyankkar") listOf(correctTamil) else emptyList()
            }
            coEvery { CloudMetadataResolver.enrich(any(), any(), any()) } answers { firstArg() }
            val useCase = MatchSearchUseCase(
                PreviewWaveformLoader { _, url -> if (url == correctUrl) matchingPreview else null },
                LocalFingerprintLoader { _, _ -> localChroma },
            )
            val results = useCase.searchByIdentity(
                context = null,
                song = multiArtistTrack(),
                query = "Sai Abhyankkar & Rokesh Veera Veera",
                trackWaveform = localEnvelope,
            )
            assertEquals(
                "Veezha Veera (From \"OM Chapter 1: Udhiram - The Blood Wood\") [Tamil]",
                results.firstOrNull()?.foundTitle,
            )
            coVerify(exactly = 1) { CloudMetadataResolver.searchCatalogByArtist("Sai Abhyankkar") }
        } finally {
            unmockkObject(CloudMetadataResolver)
        }
    }

    @Test
    fun `album context recall finds the real recording when keywords miss`() = runBlocking {
        val albumVersion = correctTamil.copy(album = "OM Chapter 1: Udhiram - The Blood Wood")
        val results = search(
            song = multiArtistTrack(),
            query = "wrong artist wrong title",
            keywordResults = listOf(wrongKeywordHit),
            artistCatalog = emptyList(),
            albumResults = listOf(albumVersion),
            previews = { url -> if (url == correctUrl) matchingPreview else unrelatedPreview },
        )
        assertEquals("Veezha Veera (From \"OM Chapter 1: Udhiram - The Blood Wood\") [Tamil]", results.first().foundTitle)
        assertTrue(results.first().audioVerified)
    }

    @Test
    fun `envelope match without chroma confirmation is not promoted`() = runBlocking {
        val envelopeOnly = matchingPreview.copy(
            fingerprint = ChromaTestFixtures.randomFingerprint(120, seed = 55L),
        )
        val results = search(
            song = multiArtistTrack(),
            query = "Sai Abhyankkar & Rokesh Veera Veera",
            keywordResults = listOf(wrongKeywordHit),
            artistCatalog = listOf(correctTamil),
            previews = { envelopeOnly },
        )
        assertFalse("no candidate passed chroma", results.any { it.audioVerified })
        assertEquals("Alaakaa Loova", results.first().foundTitle)
    }

    @Test
    fun `candidate outside the tight duration gate is not recalled`() = runBlocking {
        val slightlyLonger = correctTamil.copy(durationMs = trackMs + 5_000L)
        val results = search(
            song = multiArtistTrack(),
            query = "Sai Abhyankkar & Rokesh Veera Veera",
            keywordResults = listOf(wrongKeywordHit),
            artistCatalog = listOf(slightlyLonger),
            previews = { if (it == correctUrl) matchingPreview else unrelatedPreview },
        )
        assertEquals("Alaakaa Loova", results.first().foundTitle)
        assertFalse(results.any { it.audioVerified })
    }

    @Test
    fun `missing local fingerprint falls back to keyword results`() = runBlocking {
        val results = search(
            song = multiArtistTrack(),
            query = "Sai Abhyankkar & Rokesh Veera Veera",
            keywordResults = listOf(wrongKeywordHit),
            artistCatalog = listOf(correctTamil),
            previews = { if (it == correctUrl) matchingPreview else unrelatedPreview },
            localLoader = LocalFingerprintLoader { _, _ -> null },
        )
        assertEquals(listOf("Alaakaa Loova"), results.map { it.foundTitle })
        assertFalse(results.any { it.audioVerified })
    }

    @Test
    fun `search by identity is offline gated`() = runBlocking {
        OfflineGate.setOfflineOnlyForTest(true)
        try {
            val results = MatchSearchUseCase().searchByIdentity(
                context = null,
                song = multiArtistTrack(),
                query = "Sai Abhyankkar & Rokesh Veera Veera",
                trackWaveform = localEnvelope,
            )
            assertTrue(results.isEmpty())
        } finally {
            OfflineGate.setOfflineOnlyForTest(false)
        }
    }

    @Test
    fun `messy Aasa Kooda tags are recalled as Naanga Naalu Peru by audio identity`() = runBlocking {
        val messyMs = 197_224L
        val naangaUrl = "https://preview.test/naanga.m4a"
        val song = Song(
            id = 7100,
            title = "Aasa Kooda (From Think Indie)",
            artist = "Sai Abhyankkar & Sai Smriti",
            album = "Aasa Kooda (From Think Indie) - Single",
            duration = messyMs.toInt(),
            path = "/storage/emulated/0/Music/Test Messy Aasa Kooda.mp3",
            albumId = 1,
        )
        val wrongAasaHit = candidate(
            title = "Aasa Kooda (From \"Think Indie\")",
            artist = "Sai Abhyankkar & Sai Smriti",
            album = "Aasa Kooda (From \"Think Indie\") - Single",
            durationMs = 215_510L,
            previewUrl = wrongUrl,
            confidence = 1.0,
        )
        val naanga = candidate(
            title = "Naanga Naalu Peru (From \"Karuppu\")",
            artist = "Sai Abhyankkar, Silambarasan TR, Asal Kolaar & Arun Srinivasan",
            album = "Naanga Naalu Peru (From \"Karuppu\") - Single",
            durationMs = 197_086L,
            previewUrl = naangaUrl,
            confidence = 0.4,
        )
        val results = search(
            song = song,
            query = "Sai Abhyankkar & Sai Smriti Aasa Kooda (From Think Indie)",
            keywordResults = listOf(wrongAasaHit),
            artistCatalog = listOf(naanga),
            previews = { url ->
                when (url) {
                    naangaUrl -> matchingPreview
                    wrongUrl -> unrelatedPreview
                    else -> null
                }
            },
        )
        val top = results.first()
        assertEquals("Naanga Naalu Peru (From \"Karuppu\")", top.foundTitle)
        assertTrue("real recording must be flagged audio verified", top.audioVerified)
        assertEquals(1.0, top.matchConfidence, 0.0001)
        val fallback = results.firstOrNull { it.foundTitle == "Aasa Kooda (From \"Think Indie\")" }
        assertTrue("wrong keyword hit stays as an unverified fallback", fallback != null && !fallback.audioVerified)
    }

    @Test
    fun `artist catalog is not truncated before duration filtering`() {
        val catalog = read("app/src/main/java/com/music/myusiq/utils/CloudMetadataResolver.kt")
        assertFalse("raw provider order must not drop the Indian catalogue tail", catalog.contains("onArtist.take(25)"))
        assertTrue(catalog.contains("onArtist.take(60)"))
        assertTrue(catalog.contains("country = null, limit = 50"))
        assertTrue(catalog.contains("country = \"IN\", limit = 50"))
    }

    @Test
    fun `unverified search hits do not display as verified confidence`() {
        val adapter = read("app/src/main/java/com/music/myusiq/ui/components/CandidateResultsAdapter.kt")
        assertTrue(adapter.contains("if (item.audioVerified)"))
        assertTrue(adapter.contains("R.string.i18n_match_not_audio_verified"))
        assertTrue(adapter.contains("R.string.i18n_match_audio_verified"))
    }

    @Test
    fun `verified search hits show an audio verified label in every locale`() {
        val adapter = read("app/src/main/java/com/music/myusiq/ui/components/CandidateResultsAdapter.kt")
        assertTrue(adapter.contains("R.string.i18n_match_audio_verified"))
        val files = listOf(
            "app/src/main/res/values/strings_i18n.xml",
            "app/src/main/res/values-hi/strings.xml",
            "app/src/main/res/values-ml/strings.xml",
            "app/src/main/res/values-ta/strings.xml",
        )
        for (path in files) {
            assertTrue(
                "$path is missing i18n_match_audio_verified",
                read(path).contains("i18n_match_audio_verified"),
            )
        }
    }

    @Test
    fun `title with a spaced dash is not split when the artist tag is real`() = runBlocking {
        mockkObject(CloudMetadataResolver)
        val capturedTitles = mutableListOf<String>()
        try {
            coEvery { CloudMetadataResolver.searchMultiple(any(), any(), any()) } answers {
                capturedTitles.add(secondArg())
                emptyList()
            }
            coEvery { CloudMetadataResolver.searchCatalogByArtist(any()) } returns emptyList()
            val useCase = MatchSearchUseCase(
                PreviewWaveformLoader { _, _ -> null },
                LocalFingerprintLoader { _, _ -> null },
            )
            useCase.searchByIdentity(
                context = null,
                song = multiArtistTrack(),
                query = "",
                trackWaveform = localEnvelope,
            )
            val expected = YouTubeTitleCleaner.cleanTitle(multiArtistTrack().title)
            assertTrue(
                "expected full cleaned title '$expected' but got $capturedTitles",
                capturedTitles.any { it == expected },
            )
            assertFalse(capturedTitles.any { it.startsWith("The Blood Wood") })
        } finally {
            unmockkObject(CloudMetadataResolver)
        }
    }

    @Test
    fun `generic artist tag still splits artist and title on a spaced dash`() = runBlocking {
        mockkObject(CloudMetadataResolver)
        val capturedTitles = mutableListOf<String>()
        val capturedArtists = mutableListOf<String>()
        try {
            coEvery { CloudMetadataResolver.searchMultiple(any(), any(), any()) } answers {
                capturedTitles.add(secondArg())
                capturedArtists.add(thirdArg())
                emptyList()
            }
            coEvery { CloudMetadataResolver.searchCatalogByArtist(any()) } answers {
                capturedArtists.add(firstArg())
                emptyList()
            }
            val song = Song(
                id = 7101,
                title = "Sai Abhyankkar - Naanga Naalu Peru",
                artist = "<unknown>",
                album = "<unknown>",
                duration = 197_000,
                path = "/storage/emulated/0/Music/Unknown - track.mp3",
                albumId = 1,
            )
            val useCase = MatchSearchUseCase(
                PreviewWaveformLoader { _, _ -> null },
                LocalFingerprintLoader { _, _ -> null },
            )
            useCase.searchByIdentity(
                context = null,
                song = song,
                query = "",
                trackWaveform = localEnvelope,
            )
            assertTrue(
                "title should be 'Naanga Naalu Peru' in $capturedTitles",
                capturedTitles.any { it == "Naanga Naalu Peru" },
            )
            assertTrue(
                "artist should be 'Sai Abhyankkar' in $capturedArtists",
                capturedArtists.contains("Sai Abhyankkar"),
            )
        } finally {
            unmockkObject(CloudMetadataResolver)
        }
    }

    @Test
    fun `preview verification decodes audio once for waveform and fingerprint`() {
        val loader = read("app/src/main/java/com/music/myusiq/domain/usecase/PreviewWaveformLoader.kt")
        assertTrue(loader.contains("WaveformExtractor.extractPreviewAudio("))
        assertFalse(loader.contains("WaveformExtractor.extractWaveformInfo("))
        assertFalse(loader.contains("SpectralFingerprintExtractor.extract("))
        val waveform = read("app/src/main/java/com/music/myusiq/utils/WaveformExtractor.kt")
        assertTrue(waveform.contains("fun extractPreviewAudio("))
        assertTrue(waveform.contains("ChromaFeatures.fromPcm("))
        assertTrue(waveform.contains("SpectralFingerprintExtractor.LinearResampler("))
    }

    @Test
    fun `manual janitor scan results are persisted and reopened after dismissal`() {
        val viewModel = read("app/src/main/java/com/music/myusiq/ui/viewmodels/PlaybackViewModel.kt")
        assertTrue(viewModel.contains("fun persistJanitorResults("))
        assertTrue(viewModel.contains("persistJanitorResults(state.results)"))
        assertTrue(viewModel.contains("lastJanitorScannedIds"))
        val cache = read("app/src/main/java/com/music/myusiq/utils/JanitorResultsCache.kt")
        assertTrue(cache.contains("scannedIds"))
        assertTrue(cache.contains("CachedResults("))
        val sheet = read("app/src/main/java/com/music/myusiq/ui/components/JanitorReviewBottomSheet.kt")
        assertTrue(sheet.contains("viewModel.persistJanitorResults(candidateItems)"))
        assertTrue(sheet.contains("viewModel.persistJanitorResults(emptyList())"))
        val fragment = read("app/src/main/java/com/music/myusiq/ui/LibraryJanitorFragment.kt")
        assertTrue(fragment.contains("loaded.scannedIds"))
        assertTrue(fragment.contains("viewModel.showCachedJanitorResults(cached.first, cached.second)"))
        val worker = read("app/src/main/java/com/music/myusiq/service/JanitorBackgroundWorker.kt")
        assertTrue(worker.contains("scopedSongs.map { it.id.toString() }.toSet()"))
    }

    private fun read(path: String): String {
        val candidates = listOf(File(path), File("../$path"))
        val file = candidates.firstOrNull { it.exists() } ?: error("Missing file: $path")
        return file.readText().replace("\r\n", "\n")
    }

    @Test
    fun `keyword and audio search is not truncated with the old first-eight cap`() {
        val source = read("app/src/main/java/com/music/myusiq/domain/usecase/MatchSearchUseCase.kt")
        assertFalse(source.contains(".take(8)"))
        assertTrue(source.contains("suspend fun searchByIdentity("))
        assertTrue(source.contains("const val MAX_AUDIO_IDENTITY_CANDIDATES = 8"))
    }

    @Test
    fun `both manual search dialogs use the audio identity search`() {
        val trackInfo = read("app/src/main/java/com/music/myusiq/ui/components/TrackInfoBottomSheet.kt")
        assertTrue(trackInfo.contains("searchByIdentity(appCtx, song, q, waveform)"))
        assertFalse(trackInfo.contains("CloudMetadataResolver.searchMultiple(q, song.title, song.artist)"))

        val janitor = read("app/src/main/java/com/music/myusiq/ui/components/JanitorReviewBottomSheet.kt")
        assertTrue(janitor.contains(".searchByIdentity(appContext, item.song, q, waveform)"))
        assertTrue(janitor.contains("matcher.searchByIdentity("))
        assertFalse(janitor.contains("verifiedCandidates(appContext"))
        val manual = janitor.substringAfter("private fun showManualSearchDialog(")
            .substringBefore("/** Field names for the review summary")
        val inflate = manual.indexOf("LayoutInflater.from(context).inflate(R.layout.dialog_manual_cloud_search")
        val guard = manual.indexOf("if (!OfflineGate.networkAllowed())")
        assertTrue("offline guard must stay before the dialog is built", guard in 0 until inflate)
    }
}
