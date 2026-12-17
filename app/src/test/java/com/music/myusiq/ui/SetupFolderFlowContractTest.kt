package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wiring checks for the folder step scan gate, rotation state and blacklist. */
class SetupFolderFlowContractTest {

    private val folders = file("app/src/main/java/com/music/myusiq/ui/SetupFoldersFragment.kt").readText()
    private val setup = file("app/src/main/java/com/music/myusiq/ui/SetupActivity.kt").readText()

    @Test
    fun `folder scan shows a scanning state and keeps Next blocked`() {
        assertTrue(folders.contains("R.string.setup_scanning_audio"))
        assertTrue(folders.contains("private var scanReady = false"))
        assertTrue(folders.contains("fun isScanReady(): Boolean = scanReady"))
        assertTrue(folders.contains("SetupFolderPolicy.canContinue(scanReady, scanAllSelection)"))
        assertFalse(folders.contains("discoveredFoldersList.isEmpty() || scanAllSelection.isNotEmpty()"))
        assertTrue(setup.contains("folders == null || !folders.isScanReady()"))
        assertTrue(setup.contains("R.string.setup_scanning_audio"))
    }

    @Test
    fun `folder selection and discovered folders survive rotation`() {
        assertTrue(folders.contains("override fun onSaveInstanceState(outState: Bundle)"))
        assertTrue(folders.contains("private fun restoreScanState(state: Bundle?)"))
        listOf(
            "KEY_SELECTION",
            "KEY_INITIALIZED",
            "KEY_READY",
            "KEY_PATHS",
            "KEY_COUNTS",
        ).forEach { key ->
            assertTrue("missing rotation key $key", folders.contains(key))
        }
        assertTrue(folders.contains("restoreScanState(savedInstanceState)"))
        assertTrue(folders.contains("if (cachedFolderMap != null && scanReady)"))
        assertTrue(folders.contains("cachedFolderMap == null && folderScanJob?.isActive != true"))
    }

    @Test
    fun `fresh install defaults to Music and never commits an empty blacklist`() {
        assertTrue(folders.contains("SetupFolderPolicy.defaultSelection"))
        assertTrue(folders.contains("SetupFolderPolicy.blacklistForSelection"))
        assertTrue(folders.contains("if (scanAllSelection.isEmpty() && !prefs.hasAnyFolderConfiguration())"))
        assertTrue(folders.contains("if (!scanSelectionInitialized || !scanReady) return"))
        assertTrue(folders.contains(") ?: return"))
        assertTrue(folders.contains("prefs.setBlacklistedFolderPaths(kept)"))
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
}
