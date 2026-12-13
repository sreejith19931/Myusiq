package com.music.myusiq.utils

import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTextTest {

    @Test
    fun `plain utf8 is read as it is`() {
        assertEquals("[00:01]Morning", LyricsText.decode("[00:01]Morning".toByteArray()))
    }

    @Test
    fun `a utf8 byte order mark is dropped`() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "Café".toByteArray()
        assertEquals("Café", LyricsText.decode(bytes))
    }

    @Test
    fun `a utf16 file with a mark is read`() {
        val body = "Naïve".toByteArray(Charsets.UTF_16LE)
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + body
        assertEquals("Naïve", LyricsText.decode(bytes))
    }

    @Test
    fun `a windows-1252 file falls back to the system set`() {
        val charset = Charset.forName("windows-1252")
        val text = "Björk – Jóga"
        val bytes = text.toByteArray(charset)
        assertTrue("the bytes are not valid UTF-8, so the fallback must be used", bytes.any { it < 0 })
        val decoded = LyricsText.decode(bytes, charset)
        assertEquals(text, decoded)
    }

    @Test
    fun `valid utf8 is not sent to the fallback`() {
        val text = "東京の夜"
        assertEquals(text, LyricsText.decode(text.toByteArray(), Charset.forName("windows-1252")))
    }
}
