package com.music.myusiq.utils

import com.music.myusiq.utils.BatchRenamePlanner.Candidate
import com.music.myusiq.utils.BatchRenamePlanner.Template
import com.music.myusiq.utils.BatchRenamePlanner.UndoEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F2 scheduled local backup and F3 batch rename pure rules. */
class FeaturesF2F3Test {

    // -------------------------------------------------------------- F2 policy

    @Test
    fun `scheduled backup names sort by time and are recognised by prefix and suffix`() {
        val first = ScheduledBackupPolicy.fileName(1_700_000_000_000L)
        val second = ScheduledBackupPolicy.fileName(1_700_000_000_000L + 3_600_000L)

        assertTrue(first.startsWith(ScheduledBackupPolicy.FILE_PREFIX))
        assertTrue(first.endsWith(ScheduledBackupPolicy.FILE_SUFFIX))
        assertTrue(second > first)
        assertTrue(ScheduledBackupPolicy.isBackupName(first))
        assertFalse(ScheduledBackupPolicy.isBackupName("notes.txt"))
    }

    @Test
    fun `retention keeps the newest backups and deletes older ones`() {
        val names = (1..6).map { ScheduledBackupPolicy.fileName(1_700_000_000_000L + it * 60_000L) }
        val newName = ScheduledBackupPolicy.fileName(1_700_000_000_000L + 7 * 60_000L)

        val deleted = ScheduledBackupPolicy.planRetention(names.take(5), newName, keep = 3)

        // The new backup counts toward the retention limit, so the three oldest go.
        assertEquals(names.take(3).reversed(), deleted)
    }

    @Test
    fun `retention ignores foreign files and clamps bad settings`() {
        val a = ScheduledBackupPolicy.fileName(1_000L)
        val b = ScheduledBackupPolicy.fileName(2_000L)

        val deleted = ScheduledBackupPolicy.planRetention(listOf("keep-me.txt", a), b, keep = 1)
        assertEquals(listOf(a), deleted)
        assertEquals(1, ScheduledBackupPolicy.planRetention(listOf(a, b), b, keep = 0).size)
        assertEquals(ScheduledBackupPolicy.MIN_INTERVAL_DAYS, ScheduledBackupPolicy.sanitizeIntervalDays(-4))
        assertEquals(ScheduledBackupPolicy.MAX_INTERVAL_DAYS, ScheduledBackupPolicy.sanitizeIntervalDays(999))
        assertEquals(ScheduledBackupPolicy.MAX_RETENTION, ScheduledBackupPolicy.sanitizeRetention(500))
    }

    @Test
    fun `the AES backup round trip still opens with the right password only`() {
        val plain = "{\"hello\":\"world\"}".toByteArray(Charsets.UTF_8)
        val encrypted = com.music.myusiq.utils.backup.BackupCrypto.encrypt(plain, "correct horse")

        assertTrue(com.music.myusiq.utils.backup.BackupCrypto.isEncrypted(encrypted))
        assertEquals(String(plain), String(com.music.myusiq.utils.backup.BackupCrypto.decrypt(encrypted, "correct horse")))
        var wrong = false
        try {
            com.music.myusiq.utils.backup.BackupCrypto.decrypt(encrypted, "wrong")
        } catch (_: com.music.myusiq.utils.backup.WrongPasswordException) {
            wrong = true
        }
        assertTrue(wrong)
    }

    // -------------------------------------------------------------- F3 naming

    @Test
    fun `illegal characters are replaced and long names trimmed`() {
        val cleaned = BatchRenamePlanner.safeComponent("AC/DC: Back? \"in\" <Black>|*  ")
        val illegal = listOf('\\', '/', ':', '*', '?', '"', '<', '>', '|')
        assertTrue(illegal.none { it in cleaned })
        assertTrue(cleaned.startsWith("AC_DC"))
        assertTrue(cleaned.contains("Back"))
        assertEquals(cleaned.trim(), cleaned)
        assertTrue(BatchRenamePlanner.safeComponent("x".repeat(200), maxLength = 100).length <= 100)
        assertEquals("Unknown", BatchRenamePlanner.safeComponent("   "))
    }

    @Test
    fun `proposed names use title and track number while keeping the extension`() {
        val c = Candidate(
            songId = 1,
            title = "Song/One",
            artist = "Artist",
            album = "Album",
            path = "/storage/emulated/0/Music/03 - old name.FLAC",
        )

        assertEquals("03 - Song_One.flac", BatchRenamePlanner.proposedName(c, Template.TRACK_TITLE))
        assertEquals("03 - Song_One - Artist.flac", BatchRenamePlanner.proposedName(c, Template.TRACK_TITLE_ARTIST))
        assertEquals("Song_One - Artist.flac", BatchRenamePlanner.proposedName(c, Template.TITLE_ARTIST))
        assertEquals("Song_One.flac", BatchRenamePlanner.proposedName(c, Template.TITLE))
    }

    @Test
    fun `a track number is read from the start of the file name`() {
        assertEquals(7, BatchRenamePlanner.trackNumberFromFileName("07 - Song.mp3"))
        assertEquals(3, BatchRenamePlanner.trackNumberFromFileName("3. Song.mp3"))
        assertEquals(12, BatchRenamePlanner.trackNumberFromFileName("12 Song.flac"))
        assertEquals(0, BatchRenamePlanner.trackNumberFromFileName("Song 12.mp3"))
        assertEquals(0, BatchRenamePlanner.trackNumberFromFileName("0000.mp3"))
    }

    @Test
    fun `plan skips unchanged and URI files and avoids name clashes`() {
        val candidates = listOf(
            Candidate(1, "Same", "A", "", "/music/Same.mp3"),
            Candidate(2, "New", "B", "", "/music/01 - Old.mp3"),
            Candidate(3, "New", "C", "", "/music/01 - Old2.mp3"),
            Candidate(4, "Uri", "D", "", "content://media/external/audio/media/9"),
        )

        val plan = BatchRenamePlanner.plan(candidates, Template.TRACK_TITLE)

        assertEquals(2, plan.size)
        assertEquals("/music/01 - New.mp3", plan[0].newPath)
        assertEquals("/music/01 - New (2).mp3", plan[1].newPath)
    }

    @Test
    fun `plan avoids colliding with an existing file that is not being renamed`() {
        val candidates = listOf(
            Candidate(1, "Target", "A", "", "/music/01 - old.mp3"),
            Candidate(2, "Target", "B", "", "/music/Target.mp3"),
        )

        val plan = BatchRenamePlanner.plan(candidates, Template.TITLE)

        assertEquals(1, plan.size)
        assertEquals("/music/Target (2).mp3", plan.first().newPath)
        assertEquals("/music/Target (2).mp3", plan.first().newPath)
    }

    @Test
    fun `undo entries round-trip through the line codec`() {
        val entries = listOf(
            UndoEntry(5, "/music/a\tb.mp3", "/music/05 - A.mp3", "03 old.mp3", "05 - A.mp3", 123L),
            UndoEntry(6, "/music/c d.mp3", "/music/06 - C.mp3", "old.mp3", "06 - C.mp3", 456L),
        )

        val decoded = BatchRenamePlanner.decodeUndo(BatchRenamePlanner.encodeUndo(entries))

        assertEquals(entries, decoded)
        assertTrue(BatchRenamePlanner.decodeUndo("bad line").isEmpty())
    }
}
