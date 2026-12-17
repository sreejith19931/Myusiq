package com.music.myusiq.utils

import com.music.myusiq.domain.models.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The M3U writer and reader, on both a file the app wrote and a foreign one. */
class M3UUtilsTest {

    private fun song(id: Long, title: String, artist: String, path: String, durationMs: Int) =
        Song(
            id = id,
            title = title,
            artist = artist,
            path = path,
            duration = durationMs,
            albumId = 1L,
            album = "Album",
        )

    private val songs = listOf(
        song(1, "First", "Artist A", "/music/one.mp3", 212_000),
        song(2, "Second", "Artist B", "/music/two.flac", 181_500),
    )

    @Test
    fun `an exported playlist has the header, the name and one block per song`() {
        val text = M3UUtils.serialize("Road trip", songs)
        val lines = text.lines()

        assertEquals("#EXTM3U", lines[0])
        assertEquals("#PLAYLIST:Road trip", lines[1])
        assertEquals("#EXTINF:212,Artist A - First", lines[2])
        assertEquals("/music/one.mp3", lines[3])
        assertEquals("#EXTINF:181,Artist B - Second", lines[4])
        assertEquals("/music/two.flac", lines[5])
    }

    @Test
    fun `a song without tags still gets a readable line`() {
        val text = M3UUtils.serialize("", listOf(song(3, "", "", "/music/valse.mp3", 0)))

        assertTrue(text, text.contains("#EXTINF:0,Unknown Artist - valse"))
        assertTrue(text, !text.contains("#PLAYLIST:"))
    }

    @Test
    fun `what the app writes, the app reads back in order`() {
        val parsed = M3UUtils.parse(M3UUtils.serialize("Road trip", songs))

        assertEquals("Road trip", parsed.name)
        assertEquals(listOf("/music/one.mp3", "/music/two.flac"), parsed.paths)
    }

    @Test
    fun `a playlist from another app is read`() {
        val text = """
            #EXTM3U
            #EXTINF:201,Some Artist - Some Song
            /storage/emulated/0/Music/some song.mp3
            #EXTINF:-1,Other Artist - Other Song
            file:///storage/emulated/0/Music/other.mp3

            /storage/emulated/0/Music/plain.mp3
        """.trimIndent()

        val parsed = M3UUtils.parse(text)

        assertNull(parsed.name)
        assertEquals(
            listOf(
                "/storage/emulated/0/Music/some song.mp3",
                "/storage/emulated/0/Music/other.mp3",
                "/storage/emulated/0/Music/plain.mp3",
            ),
            parsed.paths,
        )
    }

    @Test
    fun `windows line endings and a spaces-only line are tolerated`() {
        val parsed = M3UUtils.parse("#EXTM3U\r\n/music/a.mp3\r\n   \r\n/music/b.mp3\r\n")

        assertEquals(listOf("/music/a.mp3", "/music/b.mp3"), parsed.paths)
    }

    @Test
    fun `an m3u8 file with a UTF-8 BOM is read`() {
        val text = "\uFEFF#EXTM3U\n#PLAYLIST:From M3U8\n#EXTINF:120,Artist - Song\n/music/one.mp3\n"

        val parsed = M3UUtils.parse(text)

        assertEquals("From M3U8", parsed.name)
        assertEquals(listOf("/music/one.mp3"), parsed.paths)
    }

    @Test
    fun `a utf8 file path with non ascii characters round-trips`() {
        val list = listOf(song(9, "Sång", "Ártist", "/music/café - sång.mp3", 60_000))
        val parsed = M3UUtils.parse(M3UUtils.serialize("Ünïcode", list))

        assertEquals("Ünïcode", parsed.name)
        assertEquals(listOf("/music/café - sång.mp3"), parsed.paths)
    }
}
