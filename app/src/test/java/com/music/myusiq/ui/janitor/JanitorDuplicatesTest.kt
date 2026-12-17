package com.music.myusiq.ui.janitor

import com.music.myusiq.domain.models.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Duplicate cleanup must stay inside the Janitor folder scope. */
class JanitorDuplicatesTest {

    private fun song(id: Long, title: String, artist: String, path: String, duration: Int = 200_000, size: Long = 100) = Song(
        id = id,
        title = title,
        artist = artist,
        path = path,
        duration = duration,
        albumId = 1,
        album = "Album",
        size = size,
    )

    private val score: (Song) -> Long = { it.size }

    @Test
    fun `same title and duration in another folder is not a duplicate`() {
        val scoped = listOf(song(1, "Song", "Artist", "/Music/A/one.mp3"))
        val all = scoped + song(2, "Song", "Artist", "/Music/B/two.mp3")

        val groups = JanitorDuplicates.findGroups(scoped, score)

        assertTrue("tracks across the scope boundary must not group", groups.isEmpty())
        assertTrue(JanitorDuplicates.findGroups(all, score).isNotEmpty())
    }

    @Test
    fun `same path duplicates are grouped and best quality comes first`() {
        val low = song(1, "Song", "Artist", "/Music/A//song.mp3", size = 100)
        val high = song(2, "Song", "Artist", "/Music/A/song.mp3", size = 900)
        val groups = JanitorDuplicates.findGroups(listOf(low, high), score)
        assertEquals(1, groups.size)
        assertEquals(listOf(2L, 1L), groups[0].map { it.id })
    }

    @Test
    fun `title duplicates need close durations and stay scoped`() {
        val a = song(1, "Song", "Artist", "/Music/A/one.mp3", duration = 200_000)
        val b = song(2, "Song", "Artist", "/Music/A/two.mp3", duration = 201_000)
        val far = song(3, "Song", "Artist", "/Music/A/three.mp3", duration = 260_000)
        val groups = JanitorDuplicates.findGroups(listOf(a, b, far), score)
        assertEquals(1, groups.size)
        assertEquals(setOf(1L, 2L), groups[0].map { it.id }.toSet())
    }

    @Test
    fun `janitor scan uses the scoped duplicate finder`() {
        val path = "app/src/main/java/com/music/myusiq/ui/LibraryJanitorFragment.kt"
        val f = if (java.io.File(path).exists()) java.io.File(path) else java.io.File(path.removePrefix("app/"))
        val source = f.readText()
        assertTrue(source.contains("JanitorDuplicates.findGroups(scopedLibrary)"))
        assertTrue(!source.contains("allSongs.groupBy"))
    }
}
