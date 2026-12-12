package com.music.myusiq.ui.janitor

import com.music.myusiq.domain.models.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Janitor folder scope: chosen folders only, no folder chosen, remembered choice. */
class JanitorScopeTest {

    private fun song(id: Long, path: String) = Song(
        id = id,
        title = "Track $id",
        artist = "Artist",
        path = path,
        duration = 200_000,
        albumId = 1,
        album = "Album",
    )

    private val library = listOf(
        song(1, "/storage/emulated/0/Music/Filmi/one.mp3"),
        song(2, "/storage/emulated/0/Music/Filmi/two.mp3"),
        song(3, "/storage/emulated/0/Music/Filmi/three.mp3"),
        song(4, "/storage/emulated/0/Music/Live/four.mp3"),
        song(5, "/storage/emulated/0/Music/Live/five.mp3"),
        song(6, "/storage/emulated/0/Download/six.mp3"),
    )

    private val filmi = "/storage/emulated/0/Music/Filmi"
    private val live = "/storage/emulated/0/Music/Live"

    @Test
    fun `the folders of the library are listed with their track counts`() {
        val folders = JanitorScope.folders(library)

        assertEquals(3, folders.size)
        assertEquals(listOf("Download", "Filmi", "Live"), folders.map { it.name })
        assertEquals(3, folders.first { it.path == filmi }.trackCount)
        assertEquals(2, folders.first { it.path == live }.trackCount)
    }

    @Test
    fun `only the chosen folders are scanned`() {
        val scoped = JanitorScope.filter(library, setOf(filmi))

        assertEquals(listOf(1L, 2L, 3L), scoped.map { it.id })
        assertTrue(scoped.all { JanitorScope.folderOf(it.path) == filmi })
    }

    @Test
    fun `two chosen folders keep both`() {
        val scoped = JanitorScope.filter(library, setOf(filmi, live))

        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), scoped.map { it.id })
    }

    @Test
    fun `no folder chosen keeps the whole library`() {
        val scoped = JanitorScope.filter(library, emptySet())

        assertEquals(library, scoped)
        val summary = JanitorScope.summary(library, emptySet())
        assertTrue(summary.isAll)
        assertEquals(6, summary.trackCount)
        assertEquals(3, summary.folderCount)
    }

    @Test
    fun `the count of the chosen scope is shown before the pass`() {
        val summary = JanitorScope.summary(library, setOf(live))

        assertFalse(summary.isAll)
        assertEquals(1, summary.folderCount)
        assertEquals(2, summary.trackCount)
    }

    @Test
    fun `a chosen folder with no tracks counts as empty`() {
        val summary = JanitorScope.summary(library, setOf("/storage/emulated/0/Music/Gone"))

        assertEquals(0, summary.trackCount)
        assertEquals(0, summary.folderCount)
        assertFalse(summary.isAll)
    }

    @Test
    fun `the last choice is remembered`() {
        val store = InMemoryScopeStore()

        JanitorScope.save(store, setOf(filmi, live))

        assertEquals(setOf(filmi, live), JanitorScope.load(store))
    }

    @Test
    fun `clearing the choice is remembered too`() {
        val store = InMemoryScopeStore()
        JanitorScope.save(store, setOf(filmi))

        JanitorScope.save(store, emptySet())

        assertTrue(JanitorScope.load(store).isEmpty())
    }

    private class InMemoryScopeStore : JanitorScopeStore {
        private var folders: Set<String> = emptySet()
        override fun read(): Set<String> = folders
        override fun write(folders: Set<String>) {
            this.folders = folders
        }
    }
}
