package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BugReportTest {

    @Test
    fun `removes absolute paths and content uris`() {
        val log = "scan /storage/emulated/0/Music/Album/track.mp3 failed\n" +
            "open content://media/external/audio/media/42"

        val redaction = BugRedactor.redact(log)

        assertFalse(redaction.text.contains("/storage/emulated"))
        assertFalse(redaction.text.contains("content://"))
        assertTrue(redaction.text.contains("<path>"))
        assertEquals(2, redaction.paths)
    }

    @Test
    fun `keeps only the extension of a music file name`() {
        val redaction = BugRedactor.redact("Could not open Track_01_Unknown.flac")

        assertEquals("Could not open <music file>.flac", redaction.text)
        assertEquals(1, redaction.musicNames)
    }

    @Test
    fun `keeps only the extension of a quoted music file name`() {
        val redaction = BugRedactor.redact("Failed on \"Song Name (Live).flac\" today")

        assertEquals("Failed on \"<music file>.flac\" today", redaction.text)
        assertEquals(1, redaction.musicNames)
    }

    @Test
    fun `removes email addresses`() {
        val redaction = BugRedactor.redact("account punartham1993@gmail.com was not found")

        assertEquals("account <email> was not found", redaction.text)
        assertEquals(1, redaction.emails)
    }

    @Test
    fun `removes serial numbers`() {
        val redaction = BugRedactor.redact(
            "ro.serialno=R58M12ABCDE android_id=abc123 imei 356938035643809",
        )

        assertFalse(redaction.text.contains("R58M12ABCDE"))
        assertFalse(redaction.text.contains("abc123"))
        assertFalse(redaction.text.contains("356938035643809"))
        assertEquals(3, redaction.serials)
    }

    @Test
    fun `a clean log reports nothing removed`() {
        val redaction = BugRedactor.redact("Playback started, 2 tracks queued")

        assertEquals(0, redaction.total)
        assertEquals("Removed before sharing: nothing private was found in the log.", redaction.summaryLine())
    }

    @Test
    fun `the summary line counts what was removed`() {
        val redaction = BugRedactor.redact("Email a@b.com opened /sdcard/Music/x.mp3")

        assertTrue(redaction.summaryLine().startsWith("Removed before sharing:"))
        assertTrue(redaction.summaryLine().contains("1 file path"))
        assertTrue(redaction.summaryLine().contains("1 email address"))
    }

    @Test
    fun `the report text has the sections, the facts and the log`() {
        val redaction = BugRedactor.redact("Playback failed at /sdcard/Music/a.mp3")

        val text = BugReportText.build(
            appVersion = "1.9.1",
            versionCode = 10901,
            androidVersion = "14 (API 34)",
            deviceModel = "Google Pixel 7",
            log = redaction.text,
            logSource = "the app log buffer",
            redaction = redaction,
        )

        assertTrue(text.contains("What happened:"))
        assertTrue(text.contains("What you expected:"))
        assertTrue(text.contains("Steps to reproduce:"))
        assertTrue(text.contains("App: Myusiq 1.9.1 (version code 10901)"))
        assertTrue(text.contains("Android: 14 (API 34)"))
        assertTrue(text.contains("Device: Google Pixel 7"))
        assertTrue(text.contains("Removed before sharing: 1 file path."))
        assertTrue(text.contains("--- log from the app log buffer (1 line) ---"))
        assertTrue(text.contains("Playback failed at <path>"))
        assertFalse(text.contains("/sdcard"))
    }

    @Test
    fun `an empty log says so`() {
        val redaction = BugRedactor.redact("")

        val text = BugReportText.build(
            appVersion = "1.9.1",
            versionCode = 10901,
            androidVersion = "14 (API 34)",
            deviceModel = "Pixel 7",
            log = "",
            logSource = "the crash file",
            redaction = redaction,
        )

        assertTrue(text.contains("(no log lines)"))
        assertTrue(text.contains("--- log from the crash file (0 lines) ---"))
    }

    @Test
    fun `the log buffer keeps only the newest lines`() {
        AppLog.clear()
        repeat(AppLog.MAX_ENTRIES + 25) { AppLog.d("Test", "line $it") }

        assertEquals(AppLog.MAX_ENTRIES, AppLog.lineCount())
        val text = AppLog.snapshot()
        assertTrue(text.contains("line ${AppLog.MAX_ENTRIES + 24}"))
        assertFalse(text.contains("line 0\n"))
        AppLog.clear()
    }
}
