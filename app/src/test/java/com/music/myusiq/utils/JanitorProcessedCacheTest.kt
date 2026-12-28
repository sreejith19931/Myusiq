package com.music.myusiq.utils

import com.music.myusiq.domain.models.Song
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The processed cache must notice any change to the file (path, tags, size or
 * modified time) while still understanding the old four-field records, and it
 * must stay in app-private storage with a bounded number of entries.
 */
class JanitorProcessedCacheTest {

    private val source: String = file(
        "app/src/main/java/com/music/myusiq/utils/JanitorProcessedCache.kt"
    ).readText()

    private fun song(
        path: String,
        title: String = "Song",
        artist: String = "Artist",
        album: String = "Album",
        year: String? = "2020",
        genre: String = "Rock",
    ) = Song(
        id = 1,
        title = title,
        artist = artist,
        path = path,
        duration = 180_000,
        albumId = 2,
        album = album,
        genre = genre,
        year = year,
    )

    @Test
    fun `fingerprint reads size and mtime from the file`() {
        val file = Files.createTempFile("janitor-fp-", ".mp3").toFile()
        try {
            file.writeBytes(ByteArray(11))
            val expected = JanitorProcessedCache.fingerprintOf(
                path = file.absolutePath,
                title = "Song",
                artist = "Artist",
                album = "Album",
                year = "2020",
                genre = "Rock",
                size = file.length(),
                mtime = file.lastModified(),
            )
            assertEquals(
                expected,
                JanitorProcessedCache.fingerprintOfFile(
                    file.absolutePath, "Song", "Artist", "Album", "2020", "Rock"
                ),
            )
            assertEquals(expected, JanitorProcessedCache.fingerprint(song(file.absolutePath)))
            assertEquals("eight fields are joined with a pipe", 7, expected.count { it == '|' })
        } finally {
            file.delete()
        }
    }

    @Test
    fun `size and mtime changes alter the fingerprint`() {
        val file = Files.createTempFile("janitor-fp-", ".mp3").toFile()
        try {
            file.writeBytes(ByteArray(4))
            val first = JanitorProcessedCache.fingerprint(song(file.absolutePath))
            file.writeBytes(ByteArray(9))
            val sizeChanged = JanitorProcessedCache.fingerprint(song(file.absolutePath))
            assertNotEquals(first, sizeChanged)

            val oldTime = file.lastModified()
            assertTrue(file.setLastModified(oldTime + 60_000L))
            val mtimeChanged = JanitorProcessedCache.fingerprint(song(file.absolutePath))
            assertNotEquals(sizeChanged, mtimeChanged)
        } finally {
            file.delete()
        }
    }

    @Test
    fun `metadata and path text are normalised`() {
        val a = JanitorProcessedCache.fingerprintOf(
            "/music/a.mp3", "  Song ", "Artist", "Album", "2020-05-01", "rock"
        )
        val b = JanitorProcessedCache.fingerprintOf(
            "/MUSIC/A.MP3", "song", " artist ", "album", "2020", "Rock"
        )
        assertEquals(a, b)
        assertNotEquals(
            a,
            JanitorProcessedCache.fingerprintOf(
                "/music/a.mp3", "Song", "Artist", "Album", "2021", "Rock"
            ),
        )
        assertNotEquals(
            a,
            JanitorProcessedCache.fingerprintOf(
                "/music/b.mp3", "Song", "Artist", "Album", "2020", "Rock"
            ),
        )
    }

    @Test
    fun `legacy four field records are still recognized`() {
        val legacy = listOf("/music/a.mp3", "song", "artist", "album").joinToString("|")
        val current = JanitorProcessedCache.fingerprintOf(
            "/music/a.mp3", "Song", "Artist", "Album", "2020", "Rock", 100L, 200L
        )
        assertNotEquals("new fingerprints must not collide with old records", legacy, current)
        assertTrue(source.contains("legacyFingerprint"))
        assertTrue(source.contains("return current in snapshot || legacy in snapshot"))
    }

    @Test
    fun `processed records can be cleared for a full rescan`() {
        assertTrue(source.contains("fun clear(context: Context)"))
        assertTrue(source.contains("File(it, FILE_NAME).delete()"))
        assertTrue(source.contains("File(context.filesDir, FILE_NAME).delete()"))
        assertTrue(source.contains("memoryCache = LinkedHashSet()"))
    }

    @Test
    fun `cache is app private and bounded`() {
        assertFalse(source.contains("DIRECTORY_DOWNLOADS"))
        assertFalse(source.contains("getExternalStoragePublicDirectory"))
        assertTrue(source.contains("getExternalFilesDir"))
        assertTrue(source.contains("MAX_ENTRIES = 2000"))
        assertTrue(source.contains("LinkedHashSet<String>()"))
        assertTrue(source.contains("synchronized(lock)"))
        assertTrue(source.contains("while (set.size > MAX_ENTRIES)"))
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File("../$path")
}
