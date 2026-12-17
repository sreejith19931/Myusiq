package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Removing one history row must keep the others unchanged. */
class MetadataHistoryTest {

    private fun item(songId: Long, timestamp: Long, oldTitle: String = "Old $songId", newTitle: String = "New $songId") =
        TrackEditHistoryItem(
            songId = songId,
            path = "/Music/$songId.mp3",
            timestamp = timestamp,
            oldTitle = oldTitle,
            oldArtist = "Artist",
            oldAlbum = "Album",
            oldYear = "2020",
            oldGenre = "Pop",
            newTitle = newTitle,
            newArtist = "Artist",
            newAlbum = "Album",
            newYear = "2021",
            newGenre = "Rock",
        )

    @Test
    fun `removing one entry keeps order, timestamps and fields`() {
        val history = listOf(item(1, 300L), item(2, 200L), item(3, 100L))
        val remaining = MetadataBackupUtils.withoutHistoryEntry(history, history[1])
        assertEquals(listOf(1L, 3L), remaining.map { it.songId })
        assertEquals(listOf(300L, 100L), remaining.map { it.timestamp })
        assertEquals("New 1", remaining[0].newTitle)
        assertEquals("Old 3", remaining[1].oldTitle)
    }

    @Test
    fun `same song edited twice removes only the chosen edit`() {
        val first = item(7, 100L, newTitle = "Edit one")
        val second = item(7, 200L, newTitle = "Edit two")
        val remaining = MetadataBackupUtils.withoutHistoryEntry(listOf(second, first), first)
        assertEquals(1, remaining.size)
        assertEquals(second, remaining.single())
    }

    @Test
    fun `history screen saves the filtered list instead of rewriting entries`() {
        val source = source("app/src/main/java/com/music/myusiq/ui/MetadataHistoryFragment.kt")
        assertTrue(source.contains("MetadataBackupUtils.withoutHistoryEntry(current, item)"))
        assertTrue(source.contains("MetadataBackupUtils.saveTrackEditHistory(ctx, remaining)"))
        assertFalse(source.contains("logTrackEdit(ctx, fakeSong, fakeEdit)"))
        assertFalse(source.contains("clearTrackEditHistory(ctx)"))
        val utils = source("app/src/main/java/com/music/myusiq/utils/MetadataBackupUtils.kt")
        assertTrue(utils.contains("fun saveTrackEditHistory(context: Context, history: List<TrackEditHistoryItem>)"))
        assertTrue(utils.contains("fun withoutHistoryEntry("))
    }

    private fun source(path: String): String {
        val f = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
        return f.readText()
    }
}
