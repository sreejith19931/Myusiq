package com.music.myusiq.domain.usecase

import com.music.myusiq.domain.models.JanitorItemType
import com.music.myusiq.domain.models.JanitorUpdateItem
import com.music.myusiq.domain.models.PendingTrackEdit
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.SuggestedMetadataItem
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One shared policy decides what counts as a messy/unknown track and how a
 * dismissed match is keyed, so the scan, sheet, settings and workers cannot
 * disagree about a track.
 */
class JanitorTrackPolicyTest {

    private val source: String = file(
        "app/src/main/java/com/music/myusiq/domain/usecase/JanitorTrackPolicy.kt"
    ).readText()

    private fun song(
        title: String = "Midnight City",
        artist: String = "M83",
        album: String = "Hurry Up, We're Dreaming",
    ) = Song(
        id = 1,
        title = title,
        artist = artist,
        path = "/storage/emulated/0/Music/track.mp3",
        duration = 240_000,
        albumId = 2,
        album = album,
    )

    private fun itemFor(title: String, artist: String) = JanitorUpdateItem(
        songId = "7",
        song = song(),
        currentArtworkUri = null,
        itemType = JanitorItemType.SUGGESTION,
        rawMetadata = emptyMap(),
        proposedEdit = PendingTrackEdit(songId = 7, title = title, artist = artist, album = "Album"),
    )

    @Test
    fun `clean metadata is not messy`() {
        assertFalse(JanitorTrackPolicy.isMessyOrUnknownTrack(song()))
        assertFalse(JanitorTrackPolicy.isMessyOrUnknownTrack(song(title = "Alaakaa Loova")))
    }

    @Test
    fun `unknown values and placeholders are recognized`() {
        assertTrue(JanitorTrackPolicy.isUnknown(""))
        assertTrue(JanitorTrackPolicy.isUnknown("  "))
        assertTrue(JanitorTrackPolicy.isUnknown("<unknown>"))
        assertTrue(JanitorTrackPolicy.isUnknown("Unknown Artist"))
        assertTrue(JanitorTrackPolicy.isUnknown(null))
        assertFalse(JanitorTrackPolicy.isUnknown("M83"))
    }

    @Test
    fun `messy titles are recognized`() {
        assertTrue("unknown artist", JanitorTrackPolicy.isMessyOrUnknownTrack(song(artist = "<unknown>")))
        assertTrue("unknown album", JanitorTrackPolicy.isMessyOrUnknownTrack(song(album = "Unknown Album")))
        assertTrue("file extension", JanitorTrackPolicy.isMessyOrUnknownTrack(song(title = "song.mp3")))
        assertTrue("generic title", JanitorTrackPolicy.isMessyOrUnknownTrack(song(title = "track_01")))
        assertTrue("generic title with space", JanitorTrackPolicy.isMessyOrUnknownTrack(song(title = "Track 12")))
        assertTrue("underscore", JanitorTrackPolicy.isMessyOrUnknownTrack(song(title = "my_song_name")))
        assertTrue("url clutter", JanitorTrackPolicy.isMessyOrUnknownTrack(song(title = "Song www.example.com")))
        assertTrue(
            "video clutter",
            JanitorTrackPolicy.isMessyOrUnknownTrack(song(title = "Song (Official Video)")),
        )
    }

    @Test
    fun `dismissal key is stable and case insensitive`() {
        val a = JanitorTrackPolicy.dismissalKey("42", "  Alaakaa Loova ", "Sai Abhyankkar & Rokesh")
        val b = JanitorTrackPolicy.dismissalKey("42", "alaakaa loova", "sai abhyankkar & rokesh")
        assertEquals("42|alaakaa loova|sai abhyankkar & rokesh", a)
        assertEquals(a, b)

        val match = SuggestedMetadataItem(
            matchId = "m",
            originalSong = song(),
            suggestedTitle = "Alaakaa Loova",
            suggestedArtist = "Sai Abhyankkar & Rokesh",
            suggestedAlbum = "",
            suggestedYear = null,
            suggestedGenre = null,
            suggestedArtUri = null,
            confidenceScore = 0.9f,
        )
        assertEquals("42|alaakaa loova|sai abhyankkar & rokesh", JanitorTrackPolicy.dismissalKey("42", match))
    }

    @Test
    fun `item dismissal key uses the stored key or falls back to the edit`() {
        val fallback = itemFor("  Title ", " Artist ")
        assertEquals("7|title|artist", JanitorTrackPolicy.dismissalKey(fallback))
        val stored = fallback.copy(dismissKey = "7|stored|key")
        assertEquals("7|stored|key", JanitorTrackPolicy.dismissalKey(stored))
    }

    @Test
    fun `dismissed matches are stored in order with a cap`() {
        assertTrue(source.contains("PREFS_NAME = \"app_prefs\""))
        assertTrue(source.contains("KEY_DISMISSED_MATCHES = \"janitor_dismissed_matches\""))
        assertTrue(source.contains("KEY_DISMISSED_ORDER = \"janitor_dismissed_matches_order\""))
        assertTrue(source.contains("MAX_DISMISSED = 500"))
        assertTrue(source.contains("LinkedHashSet<String>()"))
        assertTrue(Regex("ordered\\.remove\\(it\\)\\s+ordered\\.add\\(it\\)").containsMatchIn(source))
        assertTrue(source.contains("while (ordered.size > MAX_DISMISSED)"))
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File("../$path")
}
