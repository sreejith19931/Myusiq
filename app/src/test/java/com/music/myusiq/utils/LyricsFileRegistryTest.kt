package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsFileRegistryTest {

    private class MemoryStore(initial: Set<String> = emptySet()) : LyricsFileRegistry.Store {
        var paths: Set<String> = initial
        override fun read(): Set<String> = paths
        override fun write(paths: Set<String>) {
            this.paths = paths
        }
    }

    @Test
    fun `only lrc files are recorded`() {
        val store = MemoryStore()
        val registry = LyricsFileRegistry(store)

        registry.record("/music/lyrics/song.lrc")
        registry.record("/music/lyrics/song.txt")
        registry.record("/music/song.lrc")

        assertEquals(setOf("/music/lyrics/song.lrc", "/music/song.lrc"), registry.recorded())
    }

    @Test
    fun `a txt file is never offered for deletion`() {
        val registry = LyricsFileRegistry(
            MemoryStore(setOf("/music/lyrics/song.txt", "/music/lyrics/song.lrc"))
        )

        val removable = registry.removableFiles { true }

        assertEquals(listOf("/music/lyrics/song.lrc"), removable)
    }

    @Test
    fun `a lyric file the app did not write is left alone`() {
        val registry = LyricsFileRegistry(MemoryStore(setOf("/music/lyrics/mine.lrc")))

        val removable = registry.removableFiles { true }

        assertEquals(1, removable.size)
        assertFalse(registry.recorded().contains("/music/lyrics/other.lrc"))
    }

    @Test
    fun `a recorded file that is gone is not offered`() {
        val registry = LyricsFileRegistry(
            MemoryStore(setOf("/music/lyrics/gone.lrc", "/music/lyrics/here.lrc"))
        )

        val removable = registry.removableFiles { it.endsWith("here.lrc") }

        assertEquals(listOf("/music/lyrics/here.lrc"), removable)
    }

    @Test
    fun `forget removes one file and forgetAll removes several`() {
        val registry = LyricsFileRegistry(
            MemoryStore(setOf("/a.lrc", "/b.lrc", "/c.lrc"))
        )

        registry.forget("/a.lrc")
        registry.forgetAll(listOf("/b.lrc"))

        assertEquals(setOf("/c.lrc"), registry.recorded())
        assertTrue(LyricsFileRegistry.isLyricFile("/c.lrc"))
        assertFalse(LyricsFileRegistry.isLyricFile("/c.txt"))
    }

    @Test
    fun `the plan carries the count and the folder names`() {
        val plan = LyricsCleanupPlan.fromFiles(
            listOf("/music/lyrics/a.lrc", "/music/lyrics/b.lrc", "/downloads/other/c.lrc")
        )

        assertEquals(3, plan.count)
        assertEquals("lyrics, other", plan.folderLabel())
    }

    @Test
    fun `an empty plan has a zero count`() {
        val plan = LyricsCleanupPlan.fromFiles(emptyList())

        assertEquals(0, plan.count)
        assertEquals("", plan.folderLabel())
    }
}
