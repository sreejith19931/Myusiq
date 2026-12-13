package com.music.myusiq

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pre-migration copies, without a device: plain files in a temp folder. */
class DatabaseCopyTest {

    private fun folder(): File = Files.createTempDirectory("myusiq-db-copies").toFile()

    private fun copy(folder: File, version: Int): File =
        File(folder, "${DatabaseProvider.DATABASE_NAME}.pre-migration-$version").apply { writeText("v$version") }

    @Test
    fun `only the newest two copies are kept`() {
        val dir = folder()
        copy(dir, 15)
        copy(dir, 16)
        copy(dir, 17)
        copy(dir, 18)

        assertEquals(listOf(18, 17, 16, 15), DatabaseProvider.preMigrationVersions(dir))

        val deleted = DatabaseProvider.prunePreMigrationCopies(dir)

        assertEquals(2, deleted)
        assertEquals(listOf(18, 17), DatabaseProvider.preMigrationVersions(dir))
        assertTrue(File(dir, "${DatabaseProvider.DATABASE_NAME}.pre-migration-17").exists())
    }

    @Test
    fun `a folder with two copies is left alone`() {
        val dir = folder()
        copy(dir, 17)
        copy(dir, 18)

        assertEquals(0, DatabaseProvider.prunePreMigrationCopies(dir))
        assertEquals(2, DatabaseProvider.preMigrationVersions(dir).size)
    }

    @Test
    fun `other files in the folder are not counted or deleted`() {
        val dir = folder()
        copy(dir, 17)
        copy(dir, 18)
        copy(dir, 19)
        File(dir, DatabaseProvider.DATABASE_NAME).writeText("live")
        File(dir, "${DatabaseProvider.DATABASE_NAME}.recovery-123").writeText("moved aside")

        DatabaseProvider.prunePreMigrationCopies(dir)

        assertTrue(File(dir, DatabaseProvider.DATABASE_NAME).exists())
        assertTrue(File(dir, "${DatabaseProvider.DATABASE_NAME}.recovery-123").exists())
        assertEquals(listOf(19, 18), DatabaseProvider.preMigrationVersions(dir))
    }
}
