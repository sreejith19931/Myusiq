package com.music.myusiq.utils

import com.music.myusiq.testutil.FakePrefsContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Folder restrictions and the reset row in Library settings. */
class FolderPreferencesTest {

    @Test
    fun `reset removes whitelist, blacklist, scan mode and exclusions`() {
        val fake = FakePrefsContext()
        val prefs = FolderPreferences(fake.context)

        prefs.setScanMode(FolderPreferences.SCAN_MODE_WHITELIST)
        prefs.addAllowedFolderUri("content://tree/music")
        prefs.setBlacklistedFolderPaths(setOf("/storage/emulated/0/Download"))
        prefs.setScanAllCommitted()
        prefs.setExcludeVoiceNotesEnabled(true)
        prefs.setExcludeMessagingEnabled(true)
        prefs.setExcludeRingtonesEnabled(true)
        assertTrue(prefs.hasAnyFolderConfiguration())
        assertEquals(FolderPreferences.SCAN_MODE_WHITELIST, prefs.getScanMode())

        prefs.resetFolderRestrictions()

        assertTrue(prefs.getAllowedFolderUris().isEmpty())
        assertTrue(prefs.getBlacklistedFolderPaths().isEmpty())
        assertEquals(FolderPreferences.SCAN_MODE_ALL, prefs.getScanMode())
        assertFalse(prefs.isScanAllCommitted())
        assertFalse(prefs.isExcludeVoiceNotesEnabled())
        assertFalse(prefs.isExcludeMessagingEnabled())
        assertFalse(prefs.isExcludeRingtonesEnabled())
        assertFalse(prefs.hasAnyFolderConfiguration())
    }

    @Test
    fun `other folder flags survive the restriction reset`() {
        val fake = FakePrefsContext()
        val prefs = FolderPreferences(fake.context)
        prefs.setSetupFoldersInitialized(true)
        prefs.addAllowedFolderUri("content://tree/music")

        prefs.resetFolderRestrictions()

        assertTrue(prefs.isSetupFoldersInitialized())
    }

    @Test
    fun `library reset row calls the full reset helper`() {
        val path = "app/src/main/java/com/music/myusiq/ui/LibrarySettingsFragment.kt"
        val f = if (java.io.File(path).exists()) java.io.File(path) else java.io.File(path.removePrefix("app/"))
        val source = f.readText()
        assertTrue(source.contains("resetFolderRestrictions()"))
        assertFalse(source.contains("clearAllowedFolderUris()"))
    }
}
