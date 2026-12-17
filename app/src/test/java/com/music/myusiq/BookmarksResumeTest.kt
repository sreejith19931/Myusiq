package com.music.myusiq

import com.music.myusiq.service.ResumeCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BookmarksResumeTest {

    @Test
    fun `resume codec round trips special characters and keeps the newest 200`() {
        val positions = linkedMapOf("/Music/a\tb.mp3" to 12345L, "/Music/c\nd.mp3" to 999L)
        assertEquals(positions, ResumeCodec.decode(ResumeCodec.encode(positions)))

        val many = (1..250).associate { "/m/$it.mp3" to it.toLong() }
        val decoded = ResumeCodec.decode(ResumeCodec.encode(many))
        assertEquals(200, decoded.size)
        assertEquals(250L, decoded["/m/250.mp3"])
        assertNull(decoded["/m/1.mp3"])
        assertTrue(ResumeCodec.decode("").isEmpty())
    }

    @Test
    fun `merge keeps the further spot and adds new tracks`() {
        val existing = linkedMapOf("/m/a.mp3" to 10_000L, "/m/b.mp3" to 20_000L)
        val incoming = mapOf("/m/a.mp3" to 5_000L, "/m/b.mp3" to 30_000L, "/m/c.mp3" to 7_000L)
        val merged = ResumeCodec.merge(existing, incoming)
        assertEquals(10_000L, merged["/m/a.mp3"])
        assertEquals(30_000L, merged["/m/b.mp3"])
        assertEquals(7_000L, merged["/m/c.mp3"])
        assertEquals(3, merged.size)
    }

    @Test
    fun `contract - bookmark UI, migration, persistence and backup wiring is present`() {
        val layout = read("app/src/main/res/layout/dialog_track_info.xml")
        listOf(
            "@+id/bookmarksSection",
            "@+id/btnAddBookmark",
            "@+id/bookmarksContainer",
            "@+id/tvNoBookmarks",
        ).forEach { assertTrue("missing $it", layout.contains(it)) }

        val sheet = read("app/src/main/java/com/music/myusiq/ui/components/TrackInfoBottomSheet.kt")
        assertTrue(sheet.contains("viewModel.addBookmark"))
        assertTrue(sheet.contains("viewModel.deleteBookmark"))
        assertTrue(sheet.contains("viewModel.jumpToBookmark"))
        assertTrue(sheet.contains("currentPlayingSong.value"))

        val vm = read("app/src/main/java/com/music/myusiq/ui/viewmodels/PlaybackViewModel.kt")
        assertTrue(vm.contains("suspend fun getBookmarks"))
        assertTrue(vm.contains("suspend fun addBookmark"))
        assertTrue(vm.contains("suspend fun deleteBookmark"))
        assertTrue(vm.contains("fun jumpToBookmark"))

        val schema = read("app/src/main/java/com/music/myusiq/data/LibrarySchema.kt")
        assertTrue(schema.contains("fun migrate20to21"))
        assertTrue(schema.contains("index_track_bookmarks_path"))

        val backup = read("app/src/main/java/com/music/myusiq/utils/BackupManager.kt")
        assertTrue(backup.contains("trackBookmarkDao().getAllSync()"))
        assertTrue(backup.contains("replaceResumePositions"))
        assertTrue(backup.contains("mergeResumePositions"))

        val persistence = read("app/src/main/java/com/music/myusiq/service/PlaybackPersistence.kt")
        assertTrue(persistence.contains("suspend fun replaceResumePositions"))
        assertTrue(persistence.contains("suspend fun mergeResumePositions"))
    }

    private fun read(path: String) =
        (if (File(path).exists()) File(path) else File("../$path")).readText()
}
