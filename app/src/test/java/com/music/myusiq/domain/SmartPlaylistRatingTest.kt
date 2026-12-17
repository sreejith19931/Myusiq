package com.music.myusiq.domain

import com.music.myusiq.domain.models.CustomSmartPlaylist
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.usecase.SmartPlaylistEvaluator
import com.music.myusiq.utils.PlatformUtils
import com.music.myusiq.utils.RatingPaths
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class SmartPlaylistRatingTest {

    @Before
    fun setUp() {
        mockkObject(PlatformUtils)
        every { PlatformUtils.normalizePath(any()) } answers {
            firstArg<String>().replace("//", "/")
        }
    }

    @After
    fun tearDown() {
        unmockkObject(PlatformUtils)
    }

    private fun song(id: Long, path: String) = Song(
        id = id,
        title = "T$id",
        artist = "Artist",
        path = path,
        duration = 180_000,
        albumId = 1,
        album = "Album",
        genre = "Rock",
    )

    @Test
    fun `minRating zero keeps every track even with no ratings`() {
        val songs = listOf(song(1, "/Music/a.mp3"), song(2, "/Music/b.mp3"))
        val rules = CustomSmartPlaylist(name = "All", genrePattern = "", artistPattern = "")
        assertEquals(0, rules.minRating)
        assertEquals(
            setOf(1L, 2L),
            SmartPlaylistEvaluator.evaluate(rules, songs, emptyMap()).map { it.id }.toSet(),
        )
    }

    @Test
    fun `minRating keeps tracks at or above the threshold and drops unrated ones`() {
        val songs = listOf(
            song(1, "/Music/a.mp3"),
            song(2, "/Music/b.mp3"),
            song(3, "/Music/c.mp3"),
            song(4, "/Music/d.mp3"),
        )
        val rules = CustomSmartPlaylist(
            name = "Good",
            genrePattern = "",
            artistPattern = "",
            minRating = 4,
        )
        val ratings = mapOf("/music/a.mp3" to 5, "/music/b.mp3" to 4, "/music/c.mp3" to 3)
        assertEquals(
            setOf(1L, 2L),
            SmartPlaylistEvaluator.evaluate(rules, songs, emptyMap(), ratings).map { it.id }.toSet(),
        )
        // Stored keys are normalised and lowercased, so an uppercase song path
        // still finds its rating.
        val upperSong = listOf(song(1, "/Music/A.mp3"))
        val storedKeys = mapOf("/music/a.mp3" to 5)
        assertEquals(
            listOf(1L),
            SmartPlaylistEvaluator.evaluate(rules, upperSong, emptyMap(), storedKeys).map { it.id },
        )
    }

    @Test
    fun `rating rule combines with the other smart playlist filters`() {
        val songs = listOf(
            Song(1, "A", "Rock Band", "/Music/a.mp3", 1_000, 1, "A", "Rock"),
            Song(2, "B", "Pop Band", "/Music/b.mp3", 1_000, 1, "B", "Pop"),
            Song(3, "C", "Rock Band", "/Music/c.mp3", 1_000, 1, "C", "Rock"),
        )
        val rules = CustomSmartPlaylist(
            name = "Rock 5",
            genrePattern = "rock",
            minRating = 5,
            limitCount = 10,
        )
        val ratings = mapOf("/music/a.mp3" to 5, "/music/b.mp3" to 5, "/music/c.mp3" to 4)
        assertEquals(
            listOf(1L),
            SmartPlaylistEvaluator.evaluate(rules, songs, emptyMap(), ratings).map { it.id },
        )
        val limited = rules.copy(minRating = 4, limitCount = 1)
        assertEquals(1, SmartPlaylistEvaluator.evaluate(limited, songs, emptyMap(), ratings).size)
    }

    @Test
    fun `smart playlist artist and genre rules match multi-value fields`() {
        val songs = listOf(
            song(1, "/Music/a.mp3").copy(
                albumArtist = "Various Artists",
                extraArtists = "Guest Singer",
                extraGenres = "Jazz; Soul",
            ),
            song(2, "/Music/b.mp3"),
        )
        val jazz = CustomSmartPlaylist(
            name = "Jazz", genrePattern = "jazz", artistPattern = "", sortMode = "plays",
        )
        assertEquals(listOf(1L), SmartPlaylistEvaluator.evaluate(jazz, songs, emptyMap()).map { it.id })
        val guest = jazz.copy(genrePattern = "", artistPattern = "guest")
        assertEquals(listOf(1L), SmartPlaylistEvaluator.evaluate(guest, songs, emptyMap()).map { it.id })
        val albumArtist = jazz.copy(genrePattern = "", artistPattern = "various")
        assertEquals(listOf(1L), SmartPlaylistEvaluator.evaluate(albumArtist, songs, emptyMap()).map { it.id })
    }

    @Test
    fun `rating values clamp to zero through five and keys are lowercased`() {
        assertEquals(0, RatingPaths.clamp(-3))
        assertEquals(0, RatingPaths.clamp(0))
        assertEquals(5, RatingPaths.clamp(5))
        assertEquals(5, RatingPaths.clamp(99))
        assertEquals("/music/a.mp3", RatingPaths.key("/Music/A.mp3/"))
        assertEquals("/music/a.mp3", RatingPaths.key("//Music//A.mp3"))
    }

    @Test
    fun `contract - rating UI and backup wiring is present`() {
        val trackInfo = read("app/src/main/java/com/music/myusiq/ui/components/TrackInfoBottomSheet.kt")
        assertTrue(trackInfo.contains("R.id.ratingSection"))
        assertTrue(trackInfo.contains("setTrackRating"))
        assertTrue(trackInfo.contains("getTrackRating"))
        assertTrue(trackInfo.contains("if (currentRating == tapped) 0 else tapped"))
        val layout = read("app/src/main/res/layout/dialog_track_info.xml")
        (1..5).forEach { assertTrue(layout.contains("@+id/btnRate$it")) }
        val rulesLayout = read("app/src/main/res/layout/dialog_smart_playlist_rules.xml")
        assertTrue(rulesLayout.contains("@+id/etSmartRating"))
        val playlists = read("app/src/main/java/com/music/myusiq/ui/PlaylistsFragment.kt")
        assertTrue(playlists.contains("minRating = "))
        val service = read("app/src/main/java/com/music/myusiq/service/PlaybackService.kt")
        assertTrue(service.contains("trackRatingDao()"))
        val backup = read("app/src/main/java/com/music/myusiq/utils/BackupManager.kt")
        assertTrue(backup.contains("trackRatingDao().getAllSync()"))
        assertTrue(backup.contains("ratingDao.insertAll"))
        val vm = read("app/src/main/java/com/music/myusiq/ui/viewmodels/PlaybackViewModel.kt")
        assertTrue(vm.contains("SmartPlaylistEvaluator.evaluate(rules, library, plays, ratings)"))
    }

    private fun read(path: String) =
        (if (File(path).exists()) File(path) else File("../$path")).readText()
}
