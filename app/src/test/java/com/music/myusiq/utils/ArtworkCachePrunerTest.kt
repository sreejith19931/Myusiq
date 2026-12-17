package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The artwork cache keeps its 64 MB limit and drops the oldest files first. */
class ArtworkCachePrunerTest {

    private fun entry(name: String, mb: Long, age: Long) =
        ArtworkCacheEntry(name, mb * 1024 * 1024, age)

    @Test
    fun `a cache under the limit keeps every file`() {
        val files = listOf(entry("a.jpg", 10, 1), entry("b.jpg", 10, 2))
        assertTrue(ArtworkCachePruner.filesToDelete(files).isEmpty())
    }

    @Test
    fun `the oldest file goes first`() {
        val files = listOf(
            entry("new.jpg", 20, 300),
            entry("old.jpg", 30, 100),
            entry("middle.jpg", 30, 200),
        )
        // 80 MB with a 64 MB limit: removing the oldest 30 MB file leaves
        // 50 MB, which fits, so the newer files stay.
        assertEquals(listOf("old.jpg"), ArtworkCachePruner.filesToDelete(files))
    }

    @Test
    fun `a cache far over the limit drops more than one file`() {
        val files = (1..5).map { index -> entry("file$index.jpg", 25, index.toLong()) }
        // 125 MB: the three oldest files must go to reach 50 MB.
        assertEquals(
            listOf("file1.jpg", "file2.jpg", "file3.jpg"),
            ArtworkCachePruner.filesToDelete(files),
        )
    }

    @Test
    fun `one large file is removed when it is over the limit on its own`() {
        val files = listOf(entry("big.jpg", 70, 1), entry("small.jpg", 1, 2))
        assertEquals(listOf("big.jpg"), ArtworkCachePruner.filesToDelete(files))
    }

    @Test
    fun `the default limit is 64 MB`() {
        assertEquals(64L * 1024 * 1024, ArtworkCachePruner.LIMIT_BYTES)
    }

    @Test
    fun `an empty cache asks for nothing`() {
        assertTrue(ArtworkCachePruner.filesToDelete(emptyList()).isEmpty())
    }
}
