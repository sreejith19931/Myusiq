package com.music.myusiq.wear

import com.music.myusiq.wear.controller.WearFallbackStrings
import com.music.myusiq.wear.controller.WearStateParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The watch screen must stay readable when the phone sends nothing. */
class WearStateParserTest {

    @Test
    fun `empty state keeps the empty screen`() {
        val state = WearStateParser.parse(false, null, null, null, null)
        assertEquals("No Track Playing", state.title)
        assertEquals("Myusiq", state.artist)
        assertFalse(state.isPlaying)
        assertTrue(state.queueTitles.isEmpty())
        assertTrue(state.queueArtists.isEmpty())
    }

    @Test
    fun `blank strings fall back to the empty screen`() {
        val state = WearStateParser.parse(false, "   ", "", emptyList(), emptyList())
        assertEquals(WearStateParser.NO_TRACK, state.title)
        assertEquals(WearStateParser.DEFAULT_ARTIST, state.artist)
        assertTrue(state.queueTitles.isEmpty())
    }

    @Test
    fun `a queue without artists still shows every title`() {
        val state = WearStateParser.parse(true, "Song", "Artist", listOf("One", "Two"), listOf("X"))
        assertTrue(state.isPlaying)
        assertEquals(listOf("One", "Two"), state.queueTitles)
        assertEquals(listOf("X", WearStateParser.UNKNOWN_ARTIST), state.queueArtists)
    }

    @Test
    fun `more artists than titles keeps one artist per title`() {
        val state = WearStateParser.parse(false, "Song", "Artist", listOf("One"), listOf("X", "Y"))
        assertEquals(1, state.queueTitles.size)
        assertEquals(1, state.queueArtists.size)
    }

    @Test
    fun `the fallbacks come from the phone's language`() {
        val hindi = WearFallbackStrings(
            noTrack = "कोई ट्रैक नहीं चल रहा",
            defaultArtist = "Myusiq",
            unknownArtist = "अज्ञात",
        )
        val state = WearStateParser.parse(
            isPlaying = false,
            title = null,
            artist = null,
            queueTitles = listOf("One"),
            queueArtists = listOf(""),
            strings = hindi,
        )
        assertEquals("कोई ट्रैक नहीं चल रहा", state.title)
        assertEquals("Myusiq", state.artist)
        assertEquals("अज्ञात", state.queueArtists.single())
    }
}
