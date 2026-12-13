package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {

    @Test
    fun `a plain minute and second stamp is read`() {
        val lines = LrcParser.parse("[00:12]Hello")
        assertEquals(1, lines.size)
        assertEquals(12000L, lines[0].timeMs)
        assertEquals("Hello", lines[0].text)
    }

    @Test
    fun `hundredths and thousandths are read`() {
        assertEquals(62500L, LrcParser.parse("[01:02.50]x")[0].timeMs)
        assertEquals(1123L, LrcParser.parse("[00:01.123]x")[0].timeMs)
        assertEquals(1900L, LrcParser.parse("[00:01.9]x")[0].timeMs)
    }

    @Test
    fun `two stamps on one line give two lyric lines`() {
        val lines = LrcParser.parse("[00:10][00:20]Chorus")
        assertEquals(2, lines.size)
        assertEquals(listOf(10000L, 20000L), lines.map { it.timeMs })
        assertEquals(listOf("Chorus", "Chorus"), lines.map { it.text })
    }

    @Test
    fun `the offset tag moves every line`() {
        val lines = LrcParser.parse("[offset:-500]\n[00:10]Late")
        assertEquals(9500L, lines[0].timeMs)
        val ahead = LrcParser.parse("[offset:250]\n[00:10]Early")
        assertEquals(10250L, ahead[0].timeMs)
    }

    @Test
    fun `metadata tags are not lyric lines`() {
        val lines = LrcParser.parse("[ar:Someone]\n[ti:Song]\n[00:01]Real line")
        assertEquals(1, lines.size)
        assertEquals("Real line", lines[0].text)
    }

    @Test
    fun `plain text keeps its place with no time`() {
        val lines = LrcParser.parse("Just words\n[00:05]Timed")
        assertEquals(-1L, lines[0].timeMs)
        assertEquals("Just words", lines[0].text)
        assertEquals(5000L, lines[1].timeMs)
    }

    @Test
    fun `lines come back in time order`() {
        val lines = LrcParser.parse("[00:30]b\n[00:10]a")
        assertEquals(listOf("a", "b"), lines.map { it.text })
    }

    @Test
    fun `blank text gives no lines`() {
        assertTrue(LrcParser.parse("   ").isEmpty())
    }
}
