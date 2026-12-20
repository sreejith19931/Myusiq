package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** The manual backup time shows at once after a successful export. */
class BackupLastTimeRefreshTest {

    private fun read(path: String): String {
        val candidates = listOf(File(path), File("../$path"))
        val file = candidates.firstOrNull { it.exists() } ?: error("Missing file: $path")
        return file.readText().replace("\r\n", "\n")
    }

    @Test
    fun `successful export refreshes the last backup line on the maintenance screen`() {
        val maintenance = read("app/src/main/java/com/music/myusiq/ui/MaintenanceSettingsFragment.kt")
        val exportResult = maintenance.substringAfter("private fun showExportResult(")
            .substringBefore("/** Short inline panel")
        assertTrue(exportResult.contains("BackupManager.ExportResult.Success"))
        assertTrue(
            "a successful export must refresh the summary at once",
            exportResult.contains("if (result == BackupManager.ExportResult.Success) updateScheduledSummary()"),
        )
        assertTrue(
            "the refresh must run before the result panel is shown",
            exportResult.indexOf("updateScheduledSummary()") <
                exportResult.indexOf("showBackupPanel(message, percent = null)"),
        )

        val summary = maintenance.substringAfter("private fun updateScheduledSummary()")
            .substringBefore("// ----------------------------------------------------------------- export")
        assertTrue(summary.contains("MyusiqPrefs.lastBackupAt(appCtx)"))
        assertTrue(summary.contains("R.string.backup_last_manual"))

        val manager = read("app/src/main/java/com/music/myusiq/utils/BackupManager.kt")
        val afterSave = manager.substringAfter(
            "MyusiqPrefs.setLastBackupAt(context.applicationContext, System.currentTimeMillis())",
        )
        assertTrue(
            "the export time must be saved before Success is returned",
            afterSave.contains("ExportResult.Success"),
        )
    }
}
