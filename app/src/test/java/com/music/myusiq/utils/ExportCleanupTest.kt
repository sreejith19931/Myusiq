package com.music.myusiq.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A document the export did not finish is junk: it must be deleted, whether the
 * user cancelled or the write failed.
 */
class ExportCleanupTest {

    @Test
    fun `a finished backup is kept`() {
        assertFalse(ExportCleanup.shouldDelete(BackupManager.ExportResult.Success))
    }

    @Test
    fun `a cancelled export is deleted`() {
        assertTrue(ExportCleanup.shouldDelete(BackupManager.ExportResult.Cancelled))
    }

    @Test
    fun `a failed export is deleted`() {
        assertTrue(ExportCleanup.shouldDelete(BackupManager.ExportResult.Failed("disk full")))
    }
}
