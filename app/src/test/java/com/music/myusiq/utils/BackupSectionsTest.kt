package com.music.myusiq.utils

import com.music.myusiq.utils.backup.BackupPrefPolicy
import com.music.myusiq.utils.backup.BackupSections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Selective backup and the Offline only switch. */
class BackupSectionsTest {

    @Test
    fun `all sections are on by default and a missing extra restores all`() {
        assertEquals(BackupSections(playlists = true, favorites = true, history = true, edits = true, lyrics = true, settings = true), BackupSections.ALL)
        assertEquals(BackupSections.ALL, BackupSections.decode(null))
        assertFalse(BackupSections.ALL.isEmpty)
    }

    @Test
    fun `encode and decode keep only the ticked sections`() {
        val picked = BackupSections(
            playlists = true, favorites = false, history = false,
            edits = true, lyrics = false, settings = false,
        )
        assertEquals("pe", picked.encode())
        assertEquals(picked, BackupSections.decode(picked.encode()))
    }

    @Test
    fun `an empty selection is reported as empty`() {
        val none = BackupSections.decode("")
        assertTrue(none.isEmpty)
        assertTrue(BackupSections(false, false, false, false, false, false).isEmpty)
    }

    @Test
    fun `offline switches are allowed in a backup and never look like secrets`() {
        assertTrue(BackupPrefPolicy.allowsAppPref(MyusiqPrefs.KEY_OFFLINE_ONLY))
        assertTrue(BackupPrefPolicy.allowsAppPref(MyusiqPrefs.KEY_MOOD_ONLINE_LOOKUP))
        // The last backup time is device state, not something to restore.
        assertFalse(BackupPrefPolicy.allowsAppPref(MyusiqPrefs.KEY_LAST_BACKUP_AT))
        // The dead autoplay song radio key was removed from the code entirely.
        assertFalse(BackupPrefPolicy.allowsAppPref("autoplay_song_radio"))
        assertTrue(BackupPrefPolicy.allowsAppPref(MyusiqPrefs.KEY_SKIP_TIPS))
    }

    @Test
    fun `offline gate blocks network and allows it again`() {
        try {
            OfflineGate.setOfflineOnlyForTest(true)
            assertTrue(OfflineGate.isOfflineOnly())
            assertFalse(OfflineGate.networkAllowed())
        } finally {
            OfflineGate.setOfflineOnlyForTest(false)
        }
        assertTrue(OfflineGate.networkAllowed())
    }
}
