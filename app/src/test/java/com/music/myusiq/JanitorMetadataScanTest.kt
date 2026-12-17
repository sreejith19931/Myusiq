package com.music.myusiq

import com.music.myusiq.domain.models.PendingTrackEdit
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.SuggestedMetadataItem
import com.music.myusiq.domain.usecase.MetadataEditMerger
import com.music.myusiq.domain.usecase.MetadataField
import com.music.myusiq.domain.usecase.MetadataFixPlanner
import com.music.myusiq.domain.usecase.MetadataMatchMerger
import com.music.myusiq.domain.usecase.MetadataSource
import com.music.myusiq.domain.usecase.TrackFixInput
import com.music.myusiq.utils.CloudMetadata
import com.music.myusiq.utils.CloudMetadataResolver
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Metadata scan completeness, embedded-art display and the release CI gate. */
class JanitorMetadataScanTest {

    private val song = Song(
        id = 11,
        title = "track_01",
        artist = "Unknown Artist",
        album = "Unknown Album",
        path = "/storage/emulated/0/Music/song.mp3",
        duration = 200_000,
        albumId = 12,
        year = null,
        genre = "",
    )

    private fun suggestion(
        title: String = "Golden Light",
        artist: String = "A Band",
        album: String = "Great Album",
        year: String? = null,
        genre: String? = null,
        art: String? = null,
        confidence: Float = 0.9f,
    ) = SuggestedMetadataItem(
        matchId = "m",
        originalSong = song,
        suggestedTitle = title,
        suggestedArtist = artist,
        suggestedAlbum = album,
        suggestedYear = year,
        suggestedGenre = genre,
        suggestedArtUri = art,
        confidenceScore = confidence,
    )

    @Test
    fun `merging metadata fills every blank field and keeps the primary values`() {
        val primary = CloudMetadata(
            album = "Great Album",
            year = null,
            genre = null,
            artworkUrl = null,
            foundArtist = "A Band",
            foundTitle = "Golden Light",
        )
        val extra = CloudMetadata(
            album = "Other Album",
            year = "1999-05-01",
            genre = "pop",
            artworkUrl = "https://example.test/cover.jpg",
            foundArtist = "Other",
            foundTitle = "Other",
        )

        val merged = CloudMetadataResolver.mergeMetadata(primary, extra)

        assertEquals("Great Album", merged.album)
        assertEquals("1999-05-01", merged.year)
        assertEquals("pop", merged.genre)
        assertEquals("https://example.test/cover.jpg", merged.artworkUrl)
        assertEquals("A Band", merged.foundArtist)
        assertEquals("Golden Light", merged.foundTitle)
        assertFalse(CloudMetadataResolver.needsEnrichment(merged))
    }

    @Test
    fun `a deezer candidate gets year and genre from a second candidate`() {
        val deezer = suggestion(year = null, genre = null, art = "https://example.test/art.jpg", confidence = 0.92f)
        val itunes = suggestion(year = "2018", genre = "hip hop", art = null, confidence = 0.90f)

        val best = MetadataMatchMerger.pickBest(listOf(deezer, itunes))!!

        assertEquals("2018", best.suggestedYear)
        assertEquals("Hip-Hop", best.suggestedGenre)
        assertEquals("https://example.test/art.jpg", best.suggestedArtUri)
        assertEquals(0.92f, best.confidenceScore, 0.0001f)
        assertEquals(6, MetadataMatchMerger.completeness(best))
    }

    @Test
    fun `a complete candidate is preferred over an incomplete one with a similar score`() {
        val incomplete = suggestion(year = null, genre = null, art = null, confidence = 0.90f)
        val complete = suggestion(
            year = "2001",
            genre = "rock",
            art = "https://example.test/cover.jpg",
            confidence = 0.86f,
        )

        val best = MetadataMatchMerger.pickBest(listOf(incomplete, complete))!!

        assertEquals("Golden Light", best.suggestedTitle)
        assertEquals("2001", best.suggestedYear)
        assertEquals(6, MetadataMatchMerger.completeness(best))
        assertEquals(0.90f, best.confidenceScore, 0.0001f)
    }

    @Test
    fun `applying an online match never blanks a field with a placeholder`() {
        val current = PendingTrackEdit(
            songId = 11,
            title = "Old Title",
            artist = "Old Artist",
            album = "Old Album",
            year = "2004",
            genre = "Rock",
            path = song.path,
            matchConfidence = 0,
        )
        val meta = CloudMetadata(
            album = "Unknown Album",
            year = null,
            genre = null,
            artworkUrl = null,
            foundArtist = "New Artist",
            foundTitle = "New Title",
            matchConfidence = 0.88,
        )

        val updated = MetadataEditMerger.applyOnline(current, meta)

        assertEquals("New Title", updated.title)
        assertEquals("New Artist", updated.artist)
        assertEquals("Old Album", updated.album)
        assertEquals("2004", updated.year)
        assertEquals("Rock", updated.genre)
        assertEquals(88, updated.matchConfidence)
    }

    @Test
    fun `a full online match leaves no field missing`() {
        val plan = MetadataFixPlanner.plan(
            TrackFixInput(
                currentTitle = song.title,
                currentArtist = song.artist,
                currentAlbum = song.album,
                currentYear = null,
                currentGenre = "",
                onlineTitle = "Golden Light",
                onlineArtist = "A Band",
                onlineAlbum = "Great Album",
                onlineYear = "2018",
                onlineGenre = "hip hop",
                hasArtwork = false,
                onlineArtwork = true,
            )
        )

        assertEquals("Golden Light", plan.title.value)
        assertEquals("A Band", plan.artist.value)
        assertEquals("Great Album", plan.album.value)
        assertEquals("2018", plan.year.value)
        assertEquals("Hip-Hop", plan.genre.value)
        assertTrue(plan.missing.isEmpty())
        assertEquals(
            listOf(
                MetadataField.TITLE,
                MetadataField.ARTIST,
                MetadataField.ALBUM,
                MetadataField.YEAR,
                MetadataField.GENRE,
                MetadataField.ARTWORK,
            ),
            plan.changed,
        )
    }

    @Test
    fun `embedded artwork is read from the media store uri and the tag reader`() {
        val artwork = file("app/src/main/java/com/music/myusiq/utils/ArtworkUtils.kt").readText()
        assertTrue(artwork.contains("readEmbeddedArtworkBytes"))
        assertTrue(artwork.contains("setDataSource(context, mediaUri)"))
        assertTrue(artwork.contains("setDataSource(context, Uri.parse(trimmed))"))
        assertTrue(artwork.contains("AudioFileIO.read(audioFile)"))
        assertTrue(artwork.contains("retriever.embeddedPicture"))
    }

    @Test
    fun `the scan shows the current cover and keeps embedded art out of missing art`() {
        val scan = file("app/src/main/java/com/music/myusiq/domain/usecase/JanitorScanUseCase.kt").readText()
        assertTrue(scan.contains("currentArtworkUri = currentArtUri"))
        assertTrue(scan.contains("hasArtwork = hasArtNow"))
        assertTrue(scan.contains("MetadataMatchMerger.pickBest(suggestions)"))
        assertTrue(scan.contains("localText.year ?: song.year"))
        assertTrue(scan.contains("localText.genre ?: song.genre"))

        val worker = file("app/src/main/java/com/music/myusiq/service/JanitorBackgroundWorker.kt").readText()
        assertTrue("background scan must keep the year", worker.contains("year = raw.year"))

        val sheet = file("app/src/main/java/com/music/myusiq/ui/components/JanitorReviewBottomSheet.kt").readText()
        assertTrue(sheet.contains("val currentArtUri = item.currentArtworkUri"))
        assertTrue(sheet.contains("MetadataEditMerger.applyOnline"))
        assertTrue(sheet.contains("item.fixPlan = MetadataFixPlanner.planForEdit"))

        val cache = file("app/src/main/java/com/music/myusiq/utils/JanitorResultsCache.kt").readText()
        assertTrue(cache.contains("e.optBoolean(\"hasArtwork\", false) || artUri != null"))
    }

    @Test
    fun `the ci debug signed release build skips the release keystore gate`() {
        val app = file("app/build.gradle.kts").readText()
        assertTrue(app.contains("!project.hasProperty(\"ciDebugSigning\")"))
        assertTrue(app.contains("signingConfigs.getByName(\"debug\")"))
        val wear = file("wear/build.gradle.kts").readText()
        assertTrue(wear.contains("!project.hasProperty(\"ciDebugSigning\")"))
    }

    private fun file(path: String): File {
        val candidates = listOf(File(path), File("../$path"))
        return candidates.firstOrNull { it.exists() } ?: error("Missing file: $path")
    }
}
