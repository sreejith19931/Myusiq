package com.music.myusiq

import com.music.myusiq.domain.models.Song
import com.music.myusiq.utils.LibraryGrouping
import com.music.myusiq.utils.TrackGroup
import com.music.myusiq.utils.TrackGrouping
import com.music.myusiq.utils.YearParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryGroupingTest {

    private fun song(
        id: Long,
        title: String,
        year: String? = null,
        genre: String = "",
        artist: String = "A Band",
        album: String = "An Album",
    ) = Song(
        id = id,
        title = title,
        artist = artist,
        path = "/music/$id.mp3",
        duration = 200,
        albumId = 1L,
        album = album,
        genre = genre,
        year = year,
    )

    private val songs = listOf(
        song(1, "Ninety Nine", year = "1999", genre = "Rock", artist = "Beta", album = "First"),
        song(2, "Ninety Four", year = "1994", genre = "rock", artist = "Alpha", album = "First"),
        song(3, "No Year", year = null, genre = "", artist = "Alpha", album = "Second"),
        song(4, "Two Thousand", year = "2004", genre = "Hip-Hop", artist = "Gamma", album = "Third"),
        song(5, "Empty Year", year = "", genre = "Unknown", artist = "", album = ""),
    )

    private fun labels(groups: List<TrackGroup>) = groups.map { if (it.isUnknown) "?" else it.label }

    @Test
    fun `no grouping keeps one flat list`() {
        assertTrue(LibraryGrouping.group(songs, TrackGrouping.NONE).isEmpty())
    }

    @Test
    fun `year arrow down puts the newest year first and unknown last`() {
        val groups = LibraryGrouping.group(songs, TrackGrouping.YEAR, descending = true)
        assertEquals(listOf("2004", "1999", "1994", "?"), labels(groups))
        assertTrue(groups.last().isUnknown)
    }

    @Test
    fun `year arrow up puts the oldest year first and keeps unknown last`() {
        val groups = LibraryGrouping.group(songs, TrackGrouping.YEAR, descending = false)
        assertEquals(listOf("1994", "1999", "2004", "?"), labels(groups))
    }

    @Test
    fun `the year section shows the four stored digits`() {
        val groups = LibraryGrouping.group(songs, TrackGrouping.YEAR, descending = true)
        assertEquals("1999", groups[1].label)
        assertEquals(1, groups.count { it.label == "1999" })
    }

    @Test
    fun `the arrow flips the tracks inside a year section`() {
        val both = songs + song(6, "Also 1999", year = "1999", genre = "Rock")
        val down = LibraryGrouping.group(both, TrackGrouping.YEAR, descending = true)
            .first { it.label == "1999" }
        val up = LibraryGrouping.group(both, TrackGrouping.YEAR, descending = false)
            .first { it.label == "1999" }
        assertEquals(listOf("Ninety Nine", "Also 1999"), down.songs.map { it.title })
        assertEquals(listOf("Also 1999", "Ninety Nine"), up.songs.map { it.title })
    }

    @Test
    fun `genre grouping merges the case variants and puts the rest last`() {
        val groups = LibraryGrouping.group(songs, TrackGrouping.GENRE)
        assertEquals(listOf("Hip-Hop", "Rock", "?"), labels(groups))
        assertEquals(listOf(2L, 1L), groups[1].songs.map { it.id })
        assertEquals(listOf(5L, 3L), groups.last().songs.map { it.id })
    }

    @Test
    fun `genre arrow down reads Z to A and unknown stays last`() {
        val groups = LibraryGrouping.group(songs, TrackGrouping.GENRE, descending = true)
        assertEquals(listOf("Rock", "Hip-Hop", "?"), labels(groups))
        assertEquals(listOf(1L, 2L), groups.first().songs.map { it.id })
        assertTrue(groups.last().isUnknown)
    }

    @Test
    fun `artist grouping is alphabetical and collects blank artists last`() {
        val groups = LibraryGrouping.group(songs, TrackGrouping.ARTIST)
        assertEquals(listOf("Alpha", "Beta", "Gamma", "?"), labels(groups))
        assertEquals(listOf(2L, 3L), groups.first().songs.map { it.id })
        assertEquals(listOf(5L), groups.last().songs.map { it.id })
    }

    @Test
    fun `album grouping is alphabetical and collects blank albums last`() {
        val groups = LibraryGrouping.group(songs, TrackGrouping.ALBUM)
        assertEquals(listOf("First", "Second", "Third", "?"), labels(groups))
        assertEquals(listOf(5L), groups.last().songs.map { it.id })
    }

    @Test
    fun `album track order is deterministic when titles repeat`() {
        // I5: inside one album, order is title, then artist, then path, then id.
        val sameTitle = listOf(
            song(30, "Interlude", artist = "Zed", album = "Same").copy(path = "/music/c.mp3"),
            song(10, "Interlude", artist = "Alpha", album = "Same").copy(path = "/music/a.mp3"),
            song(20, "Interlude", artist = "Alpha", album = "Same").copy(path = "/music/b.mp3"),
        )
        val first = LibraryGrouping.group(sameTitle, TrackGrouping.ALBUM).single().songs.map { it.id }
        val shuffled = LibraryGrouping.group(sameTitle.reversed(), TrackGrouping.ALBUM).single().songs.map { it.id }
        assertEquals(listOf(10L, 20L, 30L), first)
        assertEquals(first, shuffled)
    }

    @Test
    fun `counts add up to the list and match each section`() {
        val groups = LibraryGrouping.group(songs, TrackGrouping.YEAR, descending = true)
        assertEquals(songs.size, groups.sumOf { it.count })
        assertEquals(2, groups.last().count)
    }

    @Test
    fun `a filtered list hides empty sections`() {
        val matches = songs.filter { it.title.contains("Ninety", ignoreCase = true) }
        val groups = LibraryGrouping.group(matches, TrackGrouping.ARTIST)
        assertEquals(listOf("Alpha", "Beta"), labels(groups))
        assertEquals(2, groups.sumOf { it.count })
        assertFalse(groups.any { it.isUnknown })
    }

    @Test
    fun `an empty list makes no sections`() {
        assertTrue(LibraryGrouping.group(emptyList(), TrackGrouping.GENRE).isEmpty())
    }

    // ---- Real tag shapes: what a tag library hands to the scan ----

    private val tagSongs = listOf(
        // ID3v2.3 TYER
        song(11, "Id3 Tyer", year = YearParser.parse("1999")?.toString()),
        // ID3v2.4 TDRC only, a full timestamp
        song(12, "Id3 Tdrc", year = YearParser.parse("1999-05-01T10:20:00")?.toString()),
        // Vorbis DATE
        song(13, "Vorbis Date", year = YearParser.parse("1999-05-01")?.toString()),
        // MP4 year, a timestamp with a zone
        song(14, "Mp4 Year", year = YearParser.parse("1999-05-01T07:00:00Z")?.toString()),
        // no year tag at all
        song(15, "No Tag", year = YearParser.parse(null)?.toString()),
        // what a broken writer stores instead of a year
        song(16, "Zero Tag", year = YearParser.parse("0")?.toString()),
    )

    @Test
    fun `every tag shape lands in its real year section`() {
        val groups = LibraryGrouping.group(tagSongs, TrackGrouping.YEAR, descending = true)
        assertEquals(listOf("1999", "?"), labels(groups))
        assertEquals(4, groups.first().count)
    }

    @Test
    fun `a missing or zero year tag is unknown, never year zero`() {
        val groups = LibraryGrouping.group(tagSongs, TrackGrouping.YEAR, descending = true)
        val unknown = groups.last()
        assertTrue(unknown.isUnknown)
        assertEquals(listOf(15L, 16L), unknown.songs.map { it.id })
        assertFalse(groups.any { it.label == "0" })
    }

    private fun richSong(
        id: Long,
        title: String,
        album: String,
        albumArtist: String = "",
        disc: Int = 0,
        track: Int = 0,
    ) = song(id, title, album = album).copy(
        albumArtist = albumArtist,
        discNumber = disc,
        trackNumber = track,
    )

    @Test
    fun `album grouping keeps two album artists apart and shows only the album name`() {
        val list = listOf(
            richSong(1, "One", "Shared"),
            richSong(2, "Two", "Shared", albumArtist = "Band A"),
            richSong(3, "Three", "Shared", albumArtist = "Band B"),
        )
        val groups = LibraryGrouping.group(list, TrackGrouping.ALBUM)
        assertEquals(listOf("Shared", "Shared", "Shared"), groups.map { it.label })
        assertEquals(3, groups.size)
        assertEquals(listOf(1L), groups.first { g -> g.songs.any { it.id == 1L } }.songs.map { it.id })
        assertEquals(listOf(2L), groups.first { g -> g.songs.any { it.id == 2L } }.songs.map { it.id })
        assertEquals(listOf(3L), groups.first { g -> g.songs.any { it.id == 3L } }.songs.map { it.id })
        assertEquals(listOf(2L, 3L), LibraryGrouping.group(list, TrackGrouping.ALBUM)
            .filter { it.songs.size == 1 && it.songs.first().id != 1L }
            .map { it.songs.first().id })
    }

    @Test
    fun `album tracks follow disc and track numbers then title`() {
        val list = listOf(
            richSong(1, "Zed", "Album", "AA", disc = 2, track = 1),
            richSong(2, "Alpha", "Album", "AA", disc = 1, track = 2),
            richSong(3, "Beta", "Album", "AA", disc = 1, track = 1),
            richSong(4, "No Number", "Album", "AA"),
        )
        val group = LibraryGrouping.group(list, TrackGrouping.ALBUM).single()
        assertEquals(listOf(3L, 2L, 1L, 4L), group.songs.map { it.id })
        val down = LibraryGrouping.group(list, TrackGrouping.ALBUM, descending = true).single()
        assertEquals(listOf(4L, 1L, 2L, 3L), down.songs.map { it.id })
    }
}
