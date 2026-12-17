package com.music.myusiq.utils

import com.music.myusiq.data.RawSong
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * One file must become one row. The key is the normalised path plus the size,
 * so the same file found twice keeps only its first row.
 */
class SongIdentityTest {

    @After
    fun tearDown() {
        unmockkAll()
    }

    private fun mockPaths() {
        mockkObject(PlatformUtils)
        every { PlatformUtils.normalizePath(any()) } answers {
            firstArg<String>().replace("//", "/").trimEnd('/')
        }
    }

    private fun song(id: Long, path: String, size: Long) = RawSong(
        id = id,
        title = "Track $id",
        artist = "Artist",
        path = path,
        duration = 200_000,
        albumId = 0L,
        album = "Album",
        genre = "Rock",
        dateAdded = 0L,
        size = size,
    )

    @Test
    fun `the key ignores case and a repeated slash`() {
        mockPaths()
        assertEquals(
            SongIdentity.key("/storage/emulated/0/Music/a.mp3", 1000L),
            SongIdentity.key("/storage/emulated/0//Music/A.MP3", 1000L),
        )
    }

    @Test
    fun `a changed size is a different key`() {
        mockPaths()
        assertNotEquals(
            SongIdentity.key("/Music/a.mp3", 1000L),
            SongIdentity.key("/Music/a.mp3", 2000L),
        )
    }

    @Test
    fun `the first row of a file is kept`() {
        mockPaths()
        val kept = song(1, "/Music/a.mp3", 1000L)
        val copy = song(2, "/music/A.mp3", 1000L)
        assertEquals(listOf(kept), SongIdentity.dedupe(listOf(kept, copy)))
    }

    @Test
    fun `different files are all kept`() {
        mockPaths()
        val songs = listOf(
            song(1, "/Music/a.mp3", 1000L),
            song(2, "/Music/b.mp3", 1000L),
            song(3, "/Music/a.mp3", 2000L),
        )
        assertEquals(3, SongIdentity.dedupe(songs).size)
    }
}
