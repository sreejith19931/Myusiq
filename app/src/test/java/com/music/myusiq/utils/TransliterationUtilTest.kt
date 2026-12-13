package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The transliteration contract on a JVM.
 *
 * ICU transliteration is an Android API 29 class, so on a plain JVM (and on an
 * Android 8/9 phone) the utility must do one thing only: hand the text back
 * unchanged, never blank it and never throw. The line-by-line LRC pass runs
 * behind that same guard, so its regex path needs a device to exercise; that is
 * stated here instead of being faked.
 */
class TransliterationUtilTest {

    @Test
    fun `transliteration reports itself unavailable without ICU`() {
        assertFalse(TransliterationUtil.isAvailable())
    }

    @Test
    fun `text is never blanked when transliteration is unavailable`() {
        assertEquals("", TransliterationUtil.transliterate(""))
        assertEquals("Hello", TransliterationUtil.transliterate("Hello"))
        assertEquals("नमस्ते", TransliterationUtil.transliterate("नमस्ते"))
        assertEquals("東京", TransliterationUtil.transliterate("東京"))
    }

    @Test
    fun `a whole lyric file comes back unchanged`() {
        val lyrics = "[00:12.00]नमस्ते दुनिया\n[00:16.00]second line\n\n"

        assertEquals(lyrics, TransliterationUtil.transliterateLyrics(lyrics))
    }

    @Test
    fun `a custom script id falls back to the input`() {
        assertEquals("Привет", TransliterationUtil.transliterateWithCustomId("Привет", "Cyrillic-Latin"))
    }
}
