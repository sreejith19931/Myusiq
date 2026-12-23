package com.music.myusiq.ui

import com.music.myusiq.ui.components.TrimmerMath
import com.music.myusiq.utils.TrimmerSafety
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure tests for the trimmer fixes (AT-FIX and AT-IMP) that do not need a device. */
class TrimmerSafetyTest {

    // AT-FIX-01: only a matching MediaStore id AND path may be replaced.
    @Test
    fun `replace row must match both id and path`() {
        assertTrue(TrimmerSafety.isTrustedReplaceRow(42L, "/storage/emulated/0/Music/a.mp3", 42L, "/storage/emulated/0/Music/a.mp3"))
        assertFalse("path hash id must never match", TrimmerSafety.isTrustedReplaceRow(123456789L, "/storage/emulated/0/Music/a.mp3", 42L, "/storage/emulated/0/Music/a.mp3"))
        assertFalse("another song path must never match", TrimmerSafety.isTrustedReplaceRow(42L, "/storage/emulated/0/Music/a.mp3", 42L, "/storage/emulated/0/Music/b.mp3"))
        assertFalse("content path cannot be replaced by path", TrimmerSafety.isTrustedReplaceRow(42L, "content://media/external/audio/42", 42L, "/storage/emulated/0/Music/a.mp3"))
        assertFalse(TrimmerSafety.isTrustedReplaceRow(0L, "/x.mp3", 0L, "/x.mp3"))
        assertTrue(TrimmerSafety.isTrustedReplaceRow(7L, "/storage//emulated/0/Music/a.mp3/", 7L, "/storage/emulated/0/Music/a.mp3"))
    }

    // AT-FIX-05: safe names.
    @Test
    fun `file names are sanitised and never double the extension`() {
        assertEquals("song.mp3", TrimmerSafety.displayName("song", "mp3", "fallback"))
        assertEquals("song.mp3", TrimmerSafety.displayName("song.mp3", "mp3", "fallback"))
        assertEquals("song.mp3", TrimmerSafety.displayName("song.MP3", "MP3", "fallback"))
        assertEquals("_a_b_c.mp3", TrimmerSafety.displayName("../a/b:c", "mp3", "fallback"))
        assertEquals("a_b_c.mp3", TrimmerSafety.displayName("a/b:c", "mp3", "fallback"))
        assertEquals("trimmed_x.mp3", TrimmerSafety.displayName("   ", "mp3", "trimmed_x"))
        assertEquals("Trimmed.mp3", TrimmerSafety.displayName("...", "mp3", ""))
        assertFalse(TrimmerSafety.displayName("x".repeat(300), "mp3", "f").length > 124)
        assertEquals("Trimmed", TrimmerSafety.displayName("?", "", "Trimmed"))
    }

    @Test
    fun `duplicate names get a suffix instead of overwriting`() {
        val existing = setOf("song.mp3", "song (1).mp3")
        assertEquals("song (2).mp3", TrimmerSafety.uniqueDisplayName("song.mp3", "mp3") { it in existing })
        assertEquals("song.mp3", TrimmerSafety.uniqueDisplayName("song.mp3", "mp3") { false })
    }

    // AT-FIX-04 / FIX-06 / FIX-11: format planning.
    @Test
    fun `fades and unsupported formats go to the WAV path`() {
        assertTrue(TrimmerSafety.shouldReencode("audio/mpeg", fadeIn = true, fadeOut = false))
        assertTrue(TrimmerSafety.shouldReencode("audio/mp4", fadeIn = false, fadeOut = true))
        assertTrue(TrimmerSafety.shouldReencode("audio/flac", fadeIn = false, fadeOut = false))
        assertFalse(TrimmerSafety.shouldReencode("audio/mpeg", fadeIn = false, fadeOut = false))
        assertFalse(TrimmerSafety.shouldReencode("audio/mp4", fadeIn = false, fadeOut = false))
        assertEquals("wav", TrimmerSafety.outputExtension("mp3", true))
        assertEquals("mp3", TrimmerSafety.outputExtension("mp3", false))
        assertEquals("m4a", TrimmerSafety.outputExtension("m4a", false))
        assertEquals("mp3", TrimmerSafety.outputExtension("", false))
        assertEquals("audio/wav", TrimmerSafety.outputMime("flac", true))
        assertEquals("audio/mpeg", TrimmerSafety.outputMime("mp3", false))
        assertEquals("audio/mp4", TrimmerSafety.mimeForExtension("m4a"))
        assertEquals("audio/*", TrimmerSafety.mimeForExtension("xyz"))
    }

    // AT-FIX-14: free-space check and temp sizing.
    @Test
    fun `free space is checked with a reserve and replace needs two copies`() {
        assertEquals(200L, TrimmerSafety.requiredTemporaryBytes(100L, replace = true))
        assertEquals(100L, TrimmerSafety.requiredTemporaryBytes(100L, replace = false))
        assertTrue(TrimmerSafety.hasEnoughSpace(100L, 100L + TrimmerSafety.SPACE_RESERVE_BYTES))
        assertFalse(TrimmerSafety.hasEnoughSpace(100L, 100L + TrimmerSafety.SPACE_RESERVE_BYTES - 1L))
        assertFalse(TrimmerSafety.hasEnoughSpace(100L, -1L))
        assertTrue(TrimmerSafety.hasEnoughSpace(0L, 0L))
        assertFalse(TrimmerSafety.hasEnoughSpace(Long.MAX_VALUE, 100L))
    }

    // AT-FIX-09 / FIX-07: selection and zero-length guards.
    @Test
    fun `empty or tiny selections are rejected`() {
        assertTrue(TrimmerSafety.validSelection(0f, 1000f, 1000f))
        assertFalse(TrimmerSafety.validSelection(0f, 0f, 1000f))
        assertFalse(TrimmerSafety.validSelection(100f, 120f, 1000f))
        assertFalse(TrimmerSafety.validSelection(-1f, 100f, 1000f))
        assertFalse(TrimmerSafety.validSelection(0f, 1002f, 1000f))
        assertFalse(TrimmerSafety.validSelection(Float.NaN, 100f, 1000f))
        assertFalse(TrimmerSafety.validSelection(0f, 100f, 0f))
    }

    // AT-FIX-06 / FIX-08: fade gain curve.
    @Test
    fun `fade gain rises from zero and falls back to zero`() {
        assertEquals(0f, TrimmerSafety.fadeGainMs(0f, 10000f, 1000f, 1000f), 0.0001f)
        assertEquals(0.5f, TrimmerSafety.fadeGainMs(500f, 10000f, 1000f, 1000f), 0.0001f)
        assertEquals(1f, TrimmerSafety.fadeGainMs(5000f, 10000f, 1000f, 1000f), 0.0001f)
        assertEquals(0.5f, TrimmerSafety.fadeGainMs(9500f, 10000f, 1000f, 1000f), 0.0001f)
        assertEquals(0f, TrimmerSafety.fadeGainMs(10000f, 10000f, 1000f, 1000f), 0.0001f)
        assertEquals(1f, TrimmerSafety.fadeGainMs(1000f, 10000f, 0f, 0f), 0.0001f)
        // Fade never exceeds half of the clip (clamped to 50 frames here).
        assertEquals(50, TrimmerSafety.fadeFrames(100, 44100, 3000))
        assertEquals(50, TrimmerSafety.fadeFrames(100, 44100, 99999))
        assertEquals(20, TrimmerSafety.fadeFrames(1000, 1000, 20))
        assertEquals(0, TrimmerSafety.fadeFrames(100, 44100, 0))
    }

    // AT-IMP-06: snapping to the quietest window.
    @Test
    fun `snap moves a handle to the quietest nearby window`() {
        val amps = listOf(0.9f, 0.9f, 0.05f, 0.9f, 0.9f, 0.2f)
        // Window 2 covers 200..300 ms of a 600 ms song.
        val snapped = TrimmerSafety.snapToQuietest(amps, 240f, 600f, 120f)
        assertEquals(250f, snapped, 0.01f)
        // A 10 ms radius around 500 ms reaches only window 5, the quietest one.
        assertEquals(550f, TrimmerSafety.snapToQuietest(amps, 500f, 600f, 10f), 0.01f)
        // Zero radius means no snapping.
        assertEquals(400f, TrimmerSafety.snapToQuietest(amps, 400f, 600f, 0f), 0.01f)
        assertEquals(123f, TrimmerSafety.snapToQuietest(emptyList(), 123f, 600f, 100f), 0.01f)
    }

    // AT-IMP-05: precise readouts and typed times.
    @Test
    fun `time readout has milliseconds and time input parses`() {
        assertEquals("00:00.000", TrimmerSafety.formatTimeMs(0f))
        assertEquals("01:02.345", TrimmerSafety.formatTimeMs(62345f))
        assertEquals("60:00.000", TrimmerSafety.formatTimeMs(3_600_000f))
        assertEquals(83_500f, TrimmerSafety.parseTimeInput("01:23.5", 600_000f)!!, 0.01f)
        assertEquals(83_500f, TrimmerSafety.parseTimeInput("83.5", 600_000f)!!, 0.01f)
        assertEquals(600_000f, TrimmerSafety.parseTimeInput("99:00", 600_000f)!!, 0.01f)
        assertNull(TrimmerSafety.parseTimeInput("abc", 600_000f))
        assertNull(TrimmerSafety.parseTimeInput("01:99", 600_000f))
        assertNull(TrimmerSafety.parseTimeInput("-5", 600_000f))
        assertNull(TrimmerSafety.parseTimeInput("", 600_000f))
    }

    // FIX-08 pure WAV header.
    @Test
    fun `wav header round trips`() {
        val header = TrimmerSafety.wavHeader(2_000_000L, 2, 44100)
        val info = TrimmerSafety.readWavInfo(header)
        assertNotNull(info)
        assertEquals(2, info!!.channels)
        assertEquals(44100, info.sampleRate)
        assertEquals(16, info.bits)
        assertEquals(2_000_000, info.dataBytes)
        assertNull(TrimmerSafety.readWavInfo(ByteArray(10)))
        assertNull(TrimmerSafety.readWavInfo(ByteArray(44)))
    }

    // AT-FIX-15: ID3v2 TLEN removal and ID3v1 tail preservation.
    @Test
    fun `id3v2 T Len frame is stripped while other frames stay`() {
        fun frame(id: String, body: ByteArray, v4: Boolean): ByteArray {
            val size = body.size
            val h = if (v4) byteArrayOf(
                ((size shr 21) and 0x7F).toByte(), ((size shr 14) and 0x7F).toByte(),
                ((size shr 7) and 0x7F).toByte(), (size and 0x7F).toByte(),
            ) else byteArrayOf((size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte())
            return id.toByteArray() + h + byteArrayOf(0, 0) + body
        }
        for (v4 in listOf(false, true)) {
            val tit2 = frame("TIT2", byteArrayOf(0, 'S'.code.toByte()), v4)
            val tlen = frame("TLEN", byteArrayOf(0, '9'.code.toByte(), '9'.code.toByte()), v4)
            val body = tit2 + tlen
            val header = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), (if (v4) 4 else 3).toByte(), 0, 0, 0, 0, 0, 0)
            val tag = header + body
            val size = body.size
            tag[6] = ((size shr 21) and 0x7F).toByte()
            tag[7] = ((size shr 14) and 0x7F).toByte()
            tag[8] = ((size shr 7) and 0x7F).toByte()
            tag[9] = (size and 0x7F).toByte()
            val out = TrimmerSafety.stripId3v2Frame(tag, "TLEN")
            val text = String(out, Charsets.ISO_8859_1)
            assertTrue("TIT2 must stay (v4=$v4)", text.contains("TIT2"))
            assertFalse("TLEN must be gone (v4=$v4)", text.contains("TLEN"))
        }
        val notTag = "TIT2".toByteArray()
        assertEquals(notTag, TrimmerSafety.stripId3v2Frame(notTag, "TLEN"))
    }

    @Test
    fun `id3v1 tail is copied when the output lacks one`() {
        val dir = Files.createTempDirectory("id3v1").toFile()
        try {
            val src = File(dir, "src.mp3").apply { writeBytes(ByteArray(200) { 1 }) }
            val v1 = ByteArray(128).also { it[0] = 'T'.code.toByte(); it[1] = 'A'.code.toByte(); it[2] = 'G'.code.toByte(); it[3] = 'X'.code.toByte() }
            src.appendBytes(v1)
            val out = File(dir, "out.mp3").apply { writeBytes(ByteArray(300) { 2 }) }
            assertTrue(TrimmerSafety.appendId3v1IfMissing(src, out))
            assertEquals(428L, out.length())
            assertEquals('T', out.readBytes()[(out.length() - 128).toInt()].toInt().toChar())
            // Second run does nothing (already has one).
            assertFalse(TrimmerSafety.appendId3v1IfMissing(src, out))
            assertEquals(428L, out.length())
        } finally {
            dir.deleteRecursively()
        }
    }

    // AT-FIX-02: persistent rollback store survives a new instance (process kill).
    @Test
    fun `backup store keeps the original until committed and is visible to a new instance`() {
        val dir = Files.createTempDirectory("trimbackup").toFile()
        try {
            val original = File(dir, "song.mp3").apply { writeBytes(byteArrayOf(1, 2, 3, 4, 5)) }
            val backupDir = File(dir, "backups")
            val store = TrimmerSafety.TrimmerBackupStore(backupDir)
            store.stage("id-1", "content://media/external/audio/42", "/music/song.mp3", original)
            // The original can now be truncated; the backup holds the bytes.
            original.writeBytes(byteArrayOf(9))

            val afterKill = TrimmerSafety.TrimmerBackupStore(backupDir)
            val pending = afterKill.listPending()
            assertEquals(1, pending.size)
            val rec = pending.single()
            assertEquals("content://media/external/audio/42", rec.mediaUri)
            assertEquals("/music/song.mp3", rec.originalPath)
            assertEquals(listOf<Byte>(1, 2, 3, 4, 5), rec.backupFile.readBytes().toList())

            afterKill.markCommitted(rec.id)
            assertTrue(afterKill.listPending().isEmpty())
            assertFalse(rec.backupFile.exists())
            assertFalse(rec.metaFile.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    // AT-IMP-08: persistent waveform cache.
    @Test
    fun `waveform cache key changes with path size and time and cache prunes`() {
        val k1 = TrimmerSafety.waveformCacheKey("/a.mp3", 10L, 100L)
        val k2 = TrimmerSafety.waveformCacheKey("/a.mp3", 11L, 100L)
        val k3 = TrimmerSafety.waveformCacheKey("/a.mp3", 10L, 101L)
        assertTrue(k1 != k2 && k1 != k3 && k1.length == 32)
        val dir = Files.createTempDirectory("wfcache").toFile()
        try {
            val cache = TrimmerSafety.TrimmerWaveformCache(dir, maxFiles = 2)
            cache.write(k1, "0.1,0.2")
            cache.write(k2, "0.3,0.4")
            cache.write(k3, "0.5,0.6")
            assertEquals("0.5,0.6", cache.read(k3))
            assertTrue(dir.listFiles()!!.size <= 2)
            cache.write("x", "")
            assertEquals("0.5,0.6", cache.read(k3))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `session state clamps selection zoom and playhead`() {
        val raw = TrimmerMath.SessionState(500f, 200f, 900f, 950f, 32f, 99999f)
        val c = raw.clamped(1000f)
        assertEquals(500f, c.selectionStartMs, 0.01f)
        assertEquals(500f, c.selectionEndMs, 0.01f)
        assertEquals(16f, c.zoomLevel, 0.01f)
        assertEquals(1000f, c.playheadMs, 0.01f)
        assertEquals(1000f, c.zoomToMs, 0.01f)
        assertTrue(c.zoomFromMs >= 0f)
        assertEquals(TrimmerMath.Handle.START, TrimmerMath.nearestHandle(100f, 105f, 400f, 50f))
        assertEquals(TrimmerMath.Handle.END, TrimmerMath.nearestHandle(405f, 105f, 400f, 50f))
        assertEquals(TrimmerMath.Handle.NONE, TrimmerMath.nearestHandle(250f, 105f, 400f, 50f))
    }
}
