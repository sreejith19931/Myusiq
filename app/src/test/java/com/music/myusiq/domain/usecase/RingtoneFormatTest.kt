package com.music.myusiq.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Setting a track as the ringtone must keep its real container/extension
 * (FLAC is not labelled MP3) and never double the extension in MediaStore.
 */
class RingtoneFormatTest {

    @Test
    fun `mime type matches the source container`() {
        assertEquals("audio/mpeg", RingtoneFormat.mimeType("mp3"))
        assertEquals("audio/flac", RingtoneFormat.mimeType("flac"))
        assertEquals("audio/mp4", RingtoneFormat.mimeType("m4a"))
        assertEquals("audio/mp4", RingtoneFormat.mimeType("mp4"))
        assertEquals("audio/mp4", RingtoneFormat.mimeType("aac"))
        assertEquals("audio/ogg", RingtoneFormat.mimeType("ogg"))
        assertEquals("audio/ogg", RingtoneFormat.mimeType("opus"))
        assertEquals("audio/wav", RingtoneFormat.mimeType("wav"))
        assertEquals("audio/x-ms-wma", RingtoneFormat.mimeType("wma"))
        assertEquals("audio/mpeg", RingtoneFormat.mimeType("unknown"))
    }

    @Test
    fun `extension is normalised with an mp3 fallback`() {
        assertEquals("flac", RingtoneFormat.normalizeExtension("FLAC"))
        assertEquals("m4a", RingtoneFormat.normalizeExtension(" .M4A "))
        assertEquals("mp3", RingtoneFormat.normalizeExtension(""))
        assertEquals("mp3", RingtoneFormat.normalizeExtension("   "))
        assertEquals("audio/flac", RingtoneFormat.mimeType(".FLAC"))
    }

    @Test
    fun `display name appends the extension once`() {
        assertEquals("My Song.flac", RingtoneFormat.displayName("My Song", "fallback", "flac"))
        assertEquals("My Song.flac", RingtoneFormat.displayName("My Song.FLAC", "fallback", "flac"))
        assertEquals("My Song.mp3", RingtoneFormat.displayName("My Song.mp3", "fallback", "mp3"))
        assertEquals(
            "My_Song_.m4a",
            RingtoneFormat.displayName("My/Song?", "fallback", "m4a"),
        )
        assertEquals("fallback.wav", RingtoneFormat.displayName("   ", "fallback", "wav"))
        assertEquals("ringtone.mp3", RingtoneFormat.displayName("", "", ""))
    }
}
