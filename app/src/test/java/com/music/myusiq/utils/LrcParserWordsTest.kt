package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Enhanced LRC word stamps, and the plain shapes that must not change. */
class LrcParserWordsTest {

    @Test
    fun `a line with word stamps keeps a plain text and the word times`() {
        val line = LrcParser.parse("[00:12.00]<00:12.00>Hello <00:12.60>brave <00:13.20>world").single()

        assertEquals(12_000L, line.timeMs)
        // The stamps are gone from the text the player draws.
        assertEquals("Hello brave world", line.text)
        assertEquals(3, line.words.size)
        assertEquals(listOf(12_000L, 12_600L, 13_200L), line.words.map { it.timeMs })
        assertEquals(listOf("Hello", "brave", "world"), line.words.map { line.text.substring(it.start, it.end) })
    }

    @Test
    fun `an offset tag moves the words with the line`() {
        val line = LrcParser.parse("[offset:+500]\n[00:10.00]<00:10.00>one <00:10.50>two").single()

        assertEquals(10_500L, line.timeMs)
        assertEquals(10_500L, line.words.first().timeMs)
        assertEquals(11_000L, line.words.last().timeMs)
    }

    @Test
    fun `a line without word stamps is exactly what it was`() {
        val line = LrcParser.parse("[00:05.25]Just a line").single()

        assertEquals(5_250L, line.timeMs)
        assertEquals("Just a line", line.text)
        assertTrue(line.words.isEmpty())
    }

    @Test
    fun `plain text and the other stamp shapes still parse`() {
        val lines = LrcParser.parse(
            """
            [ti:Title]
            [00:01]first
            [00:02.5]second
            [00:03.250]<00:03.250>third <00:03.900>line
            """.trimIndent(),
        )

        assertEquals(listOf("first", "second", "third line"), lines.map { it.text })
        assertEquals(listOf(1_000L, 2_500L, 3_250L), lines.map { it.timeMs })
        assertTrue(lines[0].words.isEmpty())
        assertTrue(lines[1].words.isEmpty())
        assertEquals(2, lines[2].words.size)
    }

    @Test
    fun `a repeated chorus keeps line timing and no words`() {
        val lines = LrcParser.parse("[00:10.00][00:40.00]<00:10.00>la <00:10.50>la")

        assertEquals(2, lines.size)
        assertEquals(listOf(10_000L, 40_000L), lines.map { it.timeMs })
        // The word stamps belong to the first copy; the second would be wrong.
        assertTrue(lines.all { it.words.isEmpty() })
        assertEquals(listOf("la la", "la la"), lines.map { it.text })
    }

    @Test
    fun `a word stamp without a fraction still gets a time`() {
        val line = LrcParser.parse("[00:00.00]<00:07>late <00:09>word").single()

        assertEquals(7_000L, line.words.first().timeMs)
        assertEquals(9_000L, line.words.last().timeMs)
    }
}
