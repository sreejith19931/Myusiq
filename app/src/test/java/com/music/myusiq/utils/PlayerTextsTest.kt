package com.music.myusiq.utils

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The small labels on the player page: the lyric offset and the badge. */
class PlayerTextsTest {

    @Test
    fun `the offset label carries its sign`() {
        assertEquals("+0.5s", LyricsOffset.label(500L))
        assertEquals("+1.0s", LyricsOffset.label(1000L))
        assertEquals("-0.5s", LyricsOffset.label(-500L))
        assertEquals("0.0s", LyricsOffset.label(0L))
    }

    @Test
    fun `the offset label never shows a double sign`() {
        assertTrue(LyricsOffset.label(2500L).startsWith("+"))
        assertTrue(!LyricsOffset.label(-2500L).contains("--"))
    }

    @Test
    fun `the offset label uses a dot in a German locale`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("0.0s", LyricsOffset.label(0L))
            assertEquals("+0.5s", LyricsOffset.label(500L))
            assertEquals("-1.5s", LyricsOffset.label(-1500L))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `the quality badge shrinks below 400 dp`() {
        assertEquals(11f, QualityBadge.textSizeSp(360))
        assertEquals(12f, QualityBadge.textSizeSp(432))
    }

    @Test
    fun `the quality badge leaves room for the page margins`() {
        assertEquals(296, QualityBadge.maxWidthDp(360))
        assertTrue(QualityBadge.maxWidthDp(320) > 0)
    }
}
