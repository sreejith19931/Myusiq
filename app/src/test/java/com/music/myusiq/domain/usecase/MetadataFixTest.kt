package com.music.myusiq.domain.usecase

import com.music.myusiq.domain.models.PendingTrackEdit
import com.music.myusiq.domain.models.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataFixTest {

    private fun input(
        currentTitle: String = "Song",
        currentArtist: String = "Artist",
        currentAlbum: String = "Album",
        currentYear: String? = "1999",
        currentGenre: String? = "Rock",
        tagTitle: String? = null,
        tagArtist: String? = null,
        tagAlbum: String? = null,
        tagYear: String? = null,
        tagGenre: String? = null,
        fileNameTitle: String? = null,
        fileNameArtist: String? = null,
        folderAlbum: String? = null,
        folderYear: String? = null,
        onlineTitle: String? = null,
        onlineArtist: String? = null,
        onlineAlbum: String? = null,
        onlineYear: String? = null,
        onlineGenre: String? = null,
        hasArtwork: Boolean = true,
        onlineArtwork: Boolean = false,
    ) = TrackFixInput(
        currentTitle = currentTitle,
        currentArtist = currentArtist,
        currentAlbum = currentAlbum,
        currentYear = currentYear,
        currentGenre = currentGenre,
        tagTitle = tagTitle,
        tagArtist = tagArtist,
        tagAlbum = tagAlbum,
        tagYear = tagYear,
        tagGenre = tagGenre,
        fileNameTitle = fileNameTitle,
        fileNameArtist = fileNameArtist,
        folderAlbum = folderAlbum,
        folderYear = folderYear,
        onlineTitle = onlineTitle,
        onlineArtist = onlineArtist,
        onlineAlbum = onlineAlbum,
        onlineYear = onlineYear,
        onlineGenre = onlineGenre,
        hasArtwork = hasArtwork,
        onlineArtwork = onlineArtwork,
    )

    @Test
    fun `one pass fills every field it can`() {
        val plan = MetadataFixPlanner.plan(
            input(
                currentTitle = "track_01",
                currentArtist = "<unknown>",
                currentAlbum = "<unknown>",
                currentYear = null,
                currentGenre = null,
                tagTitle = "Aakhri Ishq",
                tagArtist = "Didi",
                tagAlbum = "Nightfall",
                tagYear = "2021-05-01",
                tagGenre = "hip hop",
                hasArtwork = false,
                onlineArtwork = true,
            )
        )

        assertEquals("Aakhri Ishq", plan.title.value)
        assertEquals("Didi", plan.artist.value)
        assertEquals("Nightfall", plan.album.value)
        assertEquals("2021", plan.year.value)
        assertEquals("Hip-Hop", plan.genre.value)
        assertEquals(MetadataFixPlanner.ARTWORK_VALUE, plan.artwork.value)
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
        assertTrue(plan.missing.isEmpty())
    }

    @Test
    fun `only the missing fields change`() {
        val plan = MetadataFixPlanner.plan(
            input(
                currentTitle = "Song",
                currentArtist = "Artist",
                currentAlbum = "Album",
                currentYear = null,
                currentGenre = null,
                tagYear = "2004",
                tagGenre = "pop",
            )
        )

        assertEquals(listOf(MetadataField.YEAR, MetadataField.GENRE), plan.changed)
        assertEquals("Song", plan.title.value)
        assertEquals("Artist", plan.artist.value)
        assertTrue(plan.missing.isEmpty())
    }

    @Test
    fun `a field with no source stays empty and is reported missing`() {
        val plan = MetadataFixPlanner.plan(
            input(
                currentTitle = "Unknown",
                currentArtist = "Unknown Artist",
                currentAlbum = "Unknown Album",
                currentYear = "0",
                currentGenre = "Unknown",
                hasArtwork = false,
            )
        )

        assertNull(plan.title.value)
        assertNull(plan.artist.value)
        assertNull(plan.album.value)
        assertNull(plan.year.value)
        assertNull(plan.genre.value)
        assertFalse(plan.hasChanges)
        assertEquals(
            listOf(
                MetadataField.TITLE,
                MetadataField.ARTIST,
                MetadataField.ALBUM,
                MetadataField.YEAR,
                MetadataField.GENRE,
                MetadataField.ARTWORK,
            ),
            plan.missing,
        )
    }

    @Test
    fun `the file tag wins over the file name and the online match`() {
        val plan = MetadataFixPlanner.plan(
            input(
                tagTitle = "Tag Title",
                tagArtist = "Tag Artist",
                tagAlbum = "Tag Album",
                fileNameTitle = "Name Title",
                fileNameArtist = "Name Artist",
                folderAlbum = "Folder Album",
                onlineTitle = "Online Title",
                onlineArtist = "Online Artist",
                onlineAlbum = "Online Album",
            )
        )

        assertEquals("Tag Title", plan.title.value)
        assertEquals(MetadataSource.FILE_TAG, plan.title.source)
        assertEquals("Tag Artist", plan.artist.value)
        assertEquals("Tag Album", plan.album.value)
    }

    @Test
    fun `the file and folder names win over the online match`() {
        val plan = MetadataFixPlanner.plan(
            input(
                fileNameTitle = "Name Title",
                fileNameArtist = "Name Artist",
                folderAlbum = "Folder Album",
                folderYear = "1998",
                onlineTitle = "Online Title",
                onlineArtist = "Online Artist",
                onlineAlbum = "Online Album",
                onlineYear = "2019",
            )
        )

        assertEquals("Name Title", plan.title.value)
        assertEquals(MetadataSource.FILE_NAME, plan.title.source)
        assertEquals("Folder Album", plan.album.value)
        assertEquals(MetadataSource.FILE_NAME, plan.album.source)
        assertEquals("1998", plan.year.value)
    }

    @Test
    fun `the online match fills what the file does not give`() {
        val plan = MetadataFixPlanner.plan(
            input(
                currentTitle = "track_01",
                currentArtist = "<unknown>",
                currentAlbum = "<unknown>",
                currentYear = null,
                currentGenre = null,
                onlineTitle = "Online Title",
                onlineArtist = "Online Artist",
                onlineAlbum = "Online Album",
                onlineYear = "2019",
                onlineGenre = "rnb",
            )
        )

        assertEquals("Online Title", plan.title.value)
        assertEquals(MetadataSource.ONLINE, plan.title.source)
        assertEquals("2019", plan.year.value)
        assertEquals("R&B", plan.genre.value)
    }

    @Test
    fun `a placeholder is never written into a field`() {
        val plan = MetadataFixPlanner.plan(
            input(
                currentTitle = "Song",
                currentArtist = "Artist",
                currentAlbum = "Album",
                tagTitle = "Unknown",
                tagArtist = "0",
                tagAlbum = "  ",
                tagYear = "0",
                tagGenre = "Other",
            )
        )

        assertEquals("Song", plan.title.value)
        assertEquals("Artist", plan.artist.value)
        assertEquals("Album", plan.album.value)
        assertEquals("1999", plan.year.value)
        assertEquals("Rock", plan.genre.value)
        assertTrue(plan.changed.isEmpty())
    }

    @Test
    fun `the review row lists what changed and what is still missing`() {
        val plan = MetadataFixPlanner.plan(
            input(
                currentTitle = "track_01",
                currentArtist = "Artist",
                currentAlbum = "Album",
                currentYear = null,
                currentGenre = null,
                tagTitle = "Real Title",
                hasArtwork = false,
            )
        )

        assertEquals(listOf(MetadataField.TITLE), plan.changed)
        assertEquals(listOf(MetadataField.YEAR, MetadataField.GENRE, MetadataField.ARTWORK), plan.missing)
    }

    @Test
    fun `an edit plan compares the edit with the stored values`() {
        val song = Song(
            id = 7,
            title = "Old",
            artist = "Artist",
            album = "Album",
            year = "1999",
            genre = "Rock",
            path = "/music/song.mp3",
            duration = 200,
            albumId = 1,
        )
        val edit = PendingTrackEdit(
            songId = 7,
            title = "New",
            artist = "Artist",
            album = "Album",
            year = "1999",
            genre = "Rock",
            path = "/music/song.mp3",
        )

        val plan = MetadataFixPlanner.planForEdit(song, edit, hasArtwork = true)

        assertEquals(listOf(MetadataField.TITLE), plan.changed)
        assertTrue(plan.missing.isEmpty())
    }

    @Test
    fun `a run counts fixed, skipped and failed tracks`() = runBlocking {
        val plans = listOf(
            planWithChange(),
            planWithoutChange(),
            planWithChange(),
        )
        val runner = MetadataFixRunner.forPlans { plan -> plan.title.value != "fail" }

        val report = runner.run(plans)

        assertEquals(2, report.fixed)
        assertEquals(1, report.skipped)
        assertEquals(0, report.failed)
        assertFalse(report.stopped)
        assertEquals(3, report.total)
    }

    @Test
    fun `a failed write is counted as failed`() = runBlocking {
        val runner = MetadataFixRunner.forPlans { false }

        val report = runner.run(listOf(planWithChange(), planWithChange()))

        assertEquals(0, report.fixed)
        assertEquals(2, report.failed)
    }

    @Test
    fun `a stop ends the run after the current track`() = runBlocking {
        val plans = List(5) { planWithChange() }
        var applied = 0
        val runner = MetadataFixRunner.forPlans {
            applied++
            true
        }

        val report = runner.run(plans, isStopped = { applied >= 2 })

        assertEquals(2, report.fixed)
        assertEquals(0, report.skipped)
        assertEquals(0, report.failed)
        assertTrue(report.stopped)
        assertEquals(2, report.total)
    }

    @Test
    fun `progress reports each track it starts`() = runBlocking {
        val seen = mutableListOf<Pair<Int, Int>>()
        val runner = MetadataFixRunner.forPlans { true }

        runner.run(List(3) { planWithChange() }) { current, total -> seen.add(current to total) }

        assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), seen)
    }

    private fun planWithChange(): MetadataFixPlan = MetadataFixPlanner.plan(
        input(currentTitle = "track_01", tagTitle = "Real Title")
    )

    private fun planWithoutChange(): MetadataFixPlan = MetadataFixPlanner.plan(
        input(currentTitle = "Song", currentArtist = "Artist", currentAlbum = "Album")
    )
}
