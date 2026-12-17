package com.music.myusiq.service

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Throttling rules for phone-to-watch sync (R16, I7). */
class WearSyncPolicyTest {

    @Test
    fun `a long queue is cut to the cap with one artist per title`() {
        val titles = (0 until 120).map { "Track $it" }
        val artists = (0 until 120).map { "Artist $it" }
        val slice = WearSyncPolicy.capQueue(titles, artists)
        assertEquals(WearSyncPolicy.MAX_QUEUE_ITEMS, slice.titles.size)
        assertEquals(WearSyncPolicy.MAX_QUEUE_ITEMS, slice.artists.size)
        assertEquals("Track 0", slice.titles.first())
        assertEquals("Artist 49", slice.artists.last())
        assertEquals("Track 50", titles[50])
    }

    @Test
    fun `a short queue is not padded and a missing artist stays blank`() {
        val slice = WearSyncPolicy.capQueue(listOf("One", "Two"), listOf("A"))
        assertEquals(listOf("One", "Two"), slice.titles)
        assertEquals(listOf("A", ""), slice.artists)
    }

    @Test
    fun `the signature changes with every visible field and not with the position`() {
        val queue = WearSyncPolicy.QueueSlice(listOf("One", "Two"), listOf("A", "B"))
        val base = WearSyncPolicy.stateSignature(true, "One", "A", 0, 100_000L, queue)
        assertEquals(base, WearSyncPolicy.stateSignature(true, "One", "A", 0, 100_000L, queue))
        assertNotEquals(base, WearSyncPolicy.stateSignature(false, "One", "A", 0, 100_000L, queue))
        assertNotEquals(base, WearSyncPolicy.stateSignature(true, "Two", "A", 0, 100_000L, queue))
        assertNotEquals(base, WearSyncPolicy.stateSignature(true, "One", "A", 1, 100_000L, queue))
        assertNotEquals(base, WearSyncPolicy.stateSignature(true, "One", "A", 0, 90_000L, queue))
        val otherQueue = WearSyncPolicy.QueueSlice(listOf("One", "Three"), listOf("A", "B"))
        assertNotEquals(base, WearSyncPolicy.stateSignature(true, "One", "A", 0, 100_000L, otherQueue))
    }

    @Test
    fun `an unchanged state is not sent until the resync interval passes`() {
        val signature = "same"
        assertTrue(WearSyncPolicy.shouldSend(null, 0L, 1_000L, signature))
        assertFalse(WearSyncPolicy.shouldSend(signature, 1_000L, 2_000L, signature))
        assertFalse(WearSyncPolicy.shouldSend(signature, 1_000L, 15_999L, signature))
        assertTrue(WearSyncPolicy.shouldSend(signature, 1_000L, 16_000L, signature))
    }

    @Test
    fun `a changed state is sent at once and a command reply is forced`() {
        assertTrue(WearSyncPolicy.shouldSend("old", 1_000L, 2_000L, "new"))
        assertTrue(WearSyncPolicy.shouldSend("same", 1_000L, 2_000L, "same", force = true))
    }

    @Test
    fun `only artwork inside the DataItem budget is sent`() {
        assertFalse(WearSyncPolicy.artworkAllowed(0))
        assertTrue(WearSyncPolicy.artworkAllowed(1))
        assertTrue(WearSyncPolicy.artworkAllowed(WearSyncPolicy.MAX_ARTWORK_BYTES))
        assertFalse(WearSyncPolicy.artworkAllowed(WearSyncPolicy.MAX_ARTWORK_BYTES + 1))
    }

    @Test
    fun `routine updates are not urgent and only changed queue fields are sent`() {
        val delegate = file("app/src/main/java/com/music/myusiq/service/WearSyncDelegate.kt").readText()
        assertFalse("routine sync must not mark every write urgent", delegate.contains("asPutDataRequest().setUrgent()"))
        assertTrue(delegate.contains("if (urgent) request.setUrgent()"))
        assertTrue(delegate.contains("if (sendQueue)"))
        assertTrue(delegate.contains("if (sendArtwork && artBytes != null)"))
        assertTrue(delegate.contains("WearSyncPolicy.shouldSend"))
        assertTrue(delegate.contains("WearSyncPolicy.capQueue") || delegate.contains("MAX_QUEUE_ITEMS"))

        val watch = file("wear/src/main/java/com/music/myusiq/wear/controller/WearMediaController.kt").readText()
        assertTrue("the watch must keep its queue when the phone omits it", watch.contains("containsKey(\"queueTitles\")"))
    }

    @Test
    fun `the watch update needs a verified size and digest and never starts the prompt from background`() {
        val service = file("wear/src/main/java/com/music/myusiq/wear/service/WearableDataListenerService.kt").readText()
        assertTrue(service.contains("apkSize"))
        assertTrue(service.contains("apkSha256"))
        assertTrue(service.contains("WearApkVerifier.verify"))
        assertFalse("background activity start came back", service.contains("startActivity(intent)"))

        val activity = file("wear/src/main/java/com/music/myusiq/wear/ui/WearUpdatePromptActivity.kt").readText()
        assertTrue(activity.contains("WearApkVerifier.verify"))
        assertTrue(activity.contains("update_verify_failed"))
    }

    private fun file(path: String): File =
        listOf(File(path), File("../$path")).firstOrNull { it.exists() } ?: File(path)
}
