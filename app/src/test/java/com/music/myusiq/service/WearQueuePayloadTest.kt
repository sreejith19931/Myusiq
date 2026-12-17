package com.music.myusiq.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The watch payload holds the current track and its neighbours, stays under
 * the 100 KB Data Layer limit, and sends a cover only when it changes.
 */
class WearQueuePayloadTest {

    private fun titles(count: Int, prefix: String = "Song") =
        (0 until count).map { "$prefix $it" }

    @Test
    fun `the window is the current track and 25 each way`() {
        val artists = titles(200, "Artist")
        val window = WearQueuePayload.window(200, 100, titles(200), artists)
        assertEquals(51, window.size)
        assertEquals(75, window.startIndex)
        assertEquals("Song 75", window.titles.first())
        assertEquals("Song 125", window.titles.last())
    }

    @Test
    fun `the window stops at the start of the queue`() {
        val window = WearQueuePayload.window(200, 0, titles(200), titles(200, "Artist"))
        assertEquals(0, window.startIndex)
        assertEquals(26, window.size)
    }

    @Test
    fun `the window stops at the end of the queue`() {
        val window = WearQueuePayload.window(200, 199, titles(200), titles(200, "Artist"))
        // 25 neighbours before the last track, plus the last track itself.
        assertEquals(174, window.startIndex)
        assertEquals(26, window.size)
        assertEquals(200, window.startIndex + window.size)
    }

    @Test
    fun `an empty queue sends nothing`() {
        val window = WearQueuePayload.window(0, -1, emptyList(), emptyList())
        assertTrue(window.titles.isEmpty())
        assertEquals(0, window.startIndex)
    }

    @Test
    fun `a short queue sends every track`() {
        val window = WearQueuePayload.window(7, 3, titles(7), titles(7, "Artist"))
        assertEquals(7, window.size)
        assertEquals(0, window.startIndex)
    }

    @Test
    fun `a 50 track queue with long titles stays under 100 KB`() {
        val longTitles = (0 until 200).map { "A very long track title that goes on and on number $it" }
        val longArtists = (0 until 200).map { "An artist with a long name, featured artist, number $it" }
        val window = WearQueuePayload.window(200, 100, longTitles, longArtists)
        assertTrue(
            "payload was ${WearQueuePayload.sizeBytes(window)} bytes",
            WearQueuePayload.sizeBytes(window) < WearQueuePayload.QUEUE_TEXT_LIMIT,
        )
    }

    @Test
    fun `an oversized window is trimmed until it fits`() {
        val hugeTitles = (0 until 300).map { "T".repeat(300) + it }
        val hugeArtists = (0 until 300).map { "A".repeat(300) + it }
        val window = WearQueuePayload.window(300, 150, hugeTitles, hugeArtists)
        val fitted = WearQueuePayload.fitToLimit(window, WearQueuePayload.QUEUE_TEXT_LIMIT)
        assertTrue(WearQueuePayload.sizeBytes(fitted) <= WearQueuePayload.QUEUE_TEXT_LIMIT)
        assertTrue(fitted.size >= 1)
        assertTrue(fitted.currentIndex in fitted.titles.indices)
        assertEquals(150, fitted.startIndex + fitted.currentIndex)
        assertEquals(hugeTitles[150], fitted.titles[fitted.currentIndex])
    }

    @Test
    fun `the queue text and the largest cover fit under 100 KB`() {
        assertTrue(
            WearQueuePayload.QUEUE_TEXT_LIMIT + WearQueuePayload.MAX_ART_BYTES <
                WearQueuePayload.MAX_BYTES,
        )
    }

    @Test
    fun `the cover is sent when the track changes`() {
        val first = WearQueuePayload.artworkKey(1L, 10L, "content://cover/10")
        val second = WearQueuePayload.artworkKey(2L, 10L, "content://cover/10")
        assertTrue(WearQueuePayload.shouldSendArtwork(first, null))
        assertFalse(WearQueuePayload.shouldSendArtwork(first, first))
        assertTrue(WearQueuePayload.shouldSendArtwork(second, first))
    }

    @Test
    fun `no cover means nothing to send`() {
        assertFalse(WearQueuePayload.shouldSendArtwork(null, null))
    }

    @Test
    fun `a new cover for the same track counts as a change`() {
        val before = WearQueuePayload.artworkKey(1L, 10L, "content://cover/10")
        val after = WearQueuePayload.artworkKey(1L, 10L, "content://cover/11")
        assertTrue(WearQueuePayload.shouldSendArtwork(after, before))
    }

    @Test
    fun `a refreshed album id counts as a change`() {
        val before = WearQueuePayload.artworkKey(1L, 10L)
        val after = WearQueuePayload.artworkKey(1L, 11L)
        assertTrue(WearQueuePayload.shouldSendArtwork(after, before))
    }
}
