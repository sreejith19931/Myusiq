package com.music.myusiq.service

import com.music.myusiq.domain.models.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** F6: bookmark storage and resume-series planning. */
class BookmarkCodecTest {

    private fun song(id: Long, path: String, duration: Int = 1_800_000) = Song(
        id = id,
        title = "Chapter $id",
        artist = "Author",
        path = path,
        duration = duration,
        albumId = 7L,
        album = "Audiobook",
    )

    @Test
    fun `bookmarks round trip through the text format`() {
        val map = mapOf(
            "/music/talk\t1.mp3" to listOf(TrackBookmark(120_000L, 10L), TrackBookmark(60_000L, 20L)),
            "/music/simple.mp3" to listOf(TrackBookmark(5_000L, 30L)),
        )
        val decoded = BookmarkCodec.decode(BookmarkCodec.encode(map))
        assertEquals(listOf(60_000L, 120_000L), decoded["/music/talk\t1.mp3"]?.map { it.positionMs })
        assertEquals(listOf(5_000L), decoded["/music/simple.mp3"]?.map { it.positionMs })
    }

    @Test
    fun `empty or malformed input decodes to nothing`() {
        assertTrue(BookmarkCodec.decode("").isEmpty())
        assertTrue(BookmarkCodec.decode("not-a-line").isEmpty())
        assertTrue(BookmarkCodec.decode("abc\tdef\tpath").isEmpty())
        assertTrue(BookmarkCodec.decode("0\t1\tpath").isEmpty())
    }

    @Test
    fun `near duplicate bookmarks merge and per-track cap holds`() {
        var list = BookmarkCodec.add(emptyList(), 60_000L, 1L)
        list = BookmarkCodec.add(list, 61_000L, 2L)
        assertEquals(1, list.size)
        assertEquals(61_000L, list.single().positionMs)

        var many = emptyList<TrackBookmark>()
        for (i in 1..30) many = BookmarkCodec.add(many, i * 10_000L, i.toLong())
        assertEquals(BookmarkCodec.MAX_PER_TRACK, many.size)
    }

    @Test
    fun `remove drops only the near position`() {
        val list = listOf(TrackBookmark(30_000L), TrackBookmark(90_000L))
        val left = BookmarkCodec.remove(list, 31_000L)
        assertEquals(listOf(90_000L), left.map { it.positionMs })
    }

    @Test
    fun `series resume picks the last chapter with a saved spot`() {
        val series = listOf(
            song(1, "/books/ch1.mp3"),
            song(2, "/books/ch2.mp3"),
            song(3, "/books/ch3.mp3"),
        )
        val positions = mapOf(
            "/books/ch1.mp3" to 100_000L,
            "/books/ch2.mp3" to 250_000L,
        )
        val resume = SeriesResumePlanner.next(series, positions)
        assertEquals(1, resume?.songIndex)
        assertEquals(250_000L, resume?.positionMs)
        assertNull(SeriesResumePlanner.next(series, emptyMap()))
        assertNull(SeriesResumePlanner.next(listOf(series[0]), mapOf("/books/ch1.mp3" to 100_000L)))
    }

    @Test
    fun `a spot near the end of a chapter is not resumed`() {
        val series = listOf(
            song(1, "/books/ch1.mp3", duration = 100_000),
            song(2, "/books/ch2.mp3", duration = 100_000),
        )
        assertNull(SeriesResumePlanner.next(series, mapOf("/books/ch1.mp3" to 98_000L)))
    }
}
