package com.music.myusiq.ui.viewmodels

import android.content.Context
import com.music.myusiq.domain.models.Song
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

/** The library search itself: which fields it looks at, and the year shortcut. */
class SearchUseCaseTest {

    // The constructor only keeps the application context; the database is
    // opened per call, so filterSongs runs with no database at all.
    private val useCase = SearchUseCase(mockk<Context>(relaxed = true))

    private fun song(
        id: Long,
        title: String,
        artist: String = "Artist",
        album: String = "Album",
        genre: String = "",
        year: String? = null,
    ) = Song(
        id = id,
        title = title,
        artist = artist,
        path = "/music/$id.mp3",
        duration = 180_000,
        albumId = 1L,
        album = album,
        genre = genre,
        year = year,
    )

    private val library = listOf(
        song(1, "Kesariya", artist = "Arijit Singh", album = "Brahmastra", genre = "Bollywood", year = "2022"),
        song(2, "Bohemian Rhapsody", artist = "Queen", album = "A Night at the Opera", genre = "Rock", year = "1975"),
        song(3, "Tum Hi Ho", artist = "Arijit Singh", album = "Aashiqui 2", genre = "Bollywood", year = "2013"),
    )

    @Test
    fun `title, artist, album and genre are all searched`() {
        assertEquals(listOf(1L), useCase.filterSongs(library, "kesariya").map { it.id })
        assertEquals(listOf(1L, 3L), useCase.filterSongs(library, "arijit").map { it.id })
        assertEquals(listOf(2L), useCase.filterSongs(library, "night at the").map { it.id })
        assertEquals(listOf(1L, 3L), useCase.filterSongs(library, "bollywood").map { it.id })
    }

    @Test
    fun `a typed number finds a year by prefix`() {
        assertEquals(listOf(2L), useCase.filterSongs(library, "197").map { it.id })
        assertEquals(listOf(3L), useCase.filterSongs(library, "2013").map { it.id })
        // Four or more digits that match no year fall back to a text search.
        assertEquals(emptyList<Long>(), useCase.filterSongs(library, "12345").map { it.id })
    }

    @Test
    fun `an empty query keeps the whole library`() {
        assertEquals(library, useCase.filterSongs(library, ""))
        assertEquals(library, useCase.filterSongs(library, "   "))
    }

    @Test
    fun `the query is trimmed before the search`() {
        assertEquals(listOf(2L), useCase.filterSongs(library, "  queen  ").map { it.id })
    }

    @Test
    fun `nothing matches a word the library does not hold`() {
        assertEquals(emptyList<Long>(), useCase.filterSongs(library, "zzzz").map { it.id })
    }

    @Test
    fun `richer tag fields are searched too`() {
        val rich = song(
            9, "Deep Cut", artist = "Main Artist", album = "Album", genre = "Rock",
        ).copy(
            albumArtist = "The Collective",
            extraArtists = "Guest Singer",
            extraGenres = "Jazz; Soul",
            composer = "A Composer",
        )
        val list = library + rich
        assertEquals(listOf(9L), useCase.filterSongs(list, "collective").map { it.id })
        assertEquals(listOf(9L), useCase.filterSongs(list, "guest").map { it.id })
        assertEquals(listOf(9L), useCase.filterSongs(list, "soul").map { it.id })
        assertEquals(listOf(9L), useCase.filterSongs(list, "composer").map { it.id })
        // Searches on the old fields still find the track and never pick it twice.
        assertEquals(listOf(9L), useCase.filterSongs(list, "deep cut").map { it.id })
    }
}
