package com.music.myusiq

import com.music.myusiq.domain.models.Song
import com.music.myusiq.utils.LibraryGrouping
import com.music.myusiq.utils.TrackGroup
import com.music.myusiq.utils.TrackGrouping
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
    fun `year newest first puts unknown last`() {
        val groups = LibraryGrouping.group(songs, TrackGrouping.YEAR_NEWEST)
        assertEquals(listOf("2004", "1999", "1994", "?"), labels(groups))
        // "Empty Year" sorts before "No Year" inside the unknown section.
        assertEquals(listOf(5L, 3L), groups.last().songs.map { it.id })
    }

    @Test
    fun `year oldest first keeps unknown last`() {
        val groups = LibraryGrouping.group(songs, TrackGrouping.YEAR_OLDEST)
        assertEquals(listOf("1994", "1999", "2004", "?"), labels(groups))
        assertTrue(groups.last().isUnknown)
        assertFalse(groups.first().isUnknown)
    }

    @Test
    fun `a year section shows the four stored digits and keeps one group per year`() {
        val groups = LibraryGrouping.group(songs, TrackGrouping.YEAR_NEWEST)
        assertEquals("1999", groups[1].label)
        assertEquals(1, groups.count { it.label == "1999" })
    }

    @Test
    fun `genre grouping merges the case variants and puts the rest last`() {
        val groups = LibraryGrouping.group(songs, TrackGrouping.GENRE)
        assertEquals(listOf("Hip-Hop", "Rock", "?"), labels(groups))
        assertEquals(listOf(2L, 1L), groups[1].songs.map { it.id })
        assertEquals(listOf(5L, 3L), groups.last().songs.map { it.id })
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
    fun `counts add up to the list and match each section`() {
        val groups = LibraryGrouping.group(songs, TrackGrouping.YEAR_NEWEST)
        assertEquals(songs.size, groups.sumOf { it.count })
        assertEquals(2, groups.last().count)
        assertEquals(1, groups.first().count)
        assertEquals(groups.sumOf { it.count }, groups.sumOf { it.songs.size })
    }

    @Test
    fun `tracks inside a section read in title order`() {
        val groups = LibraryGrouping.group(songs, TrackGrouping.ARTIST)
        assertEquals(listOf("Ninety Four", "No Year"), groups.first().songs.map { it.title })
    }

    @Test
    fun `a filtered list hides empty sections`() {
        // What the search does before it groups: only the matches survive.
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
}
