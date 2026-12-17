package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two progress bars. The export moves from the first playlist, and the
 * restore separates reading the file from writing the database.
 */
class BackupProgressTest {

    @Test
    fun `export progress starts at zero and ends at one`() {
        assertEquals(0f, ExportProgress.collect(0f), 0.0001f)
        assertEquals(0.6f, ExportProgress.collect(1f), 0.0001f)
        assertEquals(0.6f, ExportProgress.copy(0f), 0.0001f)
        assertEquals(1f, ExportProgress.copy(1f), 0.0001f)
    }

    @Test
    fun `export progress never goes backwards at the phase change`() {
        val lastCollect = ExportProgress.collect(1f)
        val firstCopy = ExportProgress.copy(0f)
        assertTrue(firstCopy >= lastCollect)
    }

    @Test
    fun `export progress is clamped`() {
        assertEquals(0f, ExportProgress.collect(-2f), 0.0001f)
        assertEquals(1f, ExportProgress.copy(2f), 0.0001f)
    }

    @Test
    fun `restore reading fills the first phase only`() {
        assertEquals(0f, RestoreProgress.read(0f), 0.0001f)
        assertEquals(0.35f, RestoreProgress.read(1f), 0.0001f)
    }

    @Test
    fun `restore writing fills the rest of the bar`() {
        assertEquals(0.35f, RestoreProgress.write(0, 4), 0.0001f)
        assertEquals(0.675f, RestoreProgress.write(2, 4), 0.0001f)
        assertEquals(1f, RestoreProgress.write(4, 4), 0.0001f)
    }

    @Test
    fun `an empty restore stays at the start of the write phase`() {
        assertEquals(0.35f, RestoreProgress.write(0, 0), 0.0001f)
    }
}
