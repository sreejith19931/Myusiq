package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class AtomicTagWriteTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** Real files, with one step that can be told to fail. */
    private class Ops(
        private val replaceResult: Boolean = true,
        private val throwOnCopy: Boolean = false,
        private val throwOnWrite: Boolean = false,
    ) : AtomicTagWrite.FileOps {
        private val real = LocalTagFileOps()

        override fun exists(path: String) = real.exists(path)
        override fun size(path: String) = real.size(path)

        override fun copyBeside(path: String): String? {
            if (throwOnCopy) throw IOException("disk full")
            return real.copyBeside(path)
        }

        override fun replace(source: String, target: String): Boolean =
            if (throwOnWrite) throw IOException("input/output error")
            else if (replaceResult) real.replace(source, target)
            else false

        override fun delete(path: String) = real.delete(path)
    }

    private fun song(bytes: String = "ORIGINAL"): File =
        folder.newFile("song.mp3").apply { writeText(bytes) }

    private fun tempLeftovers(): List<String> =
        folder.root.listFiles().orEmpty()
            .map { it.name }
            .filter { it.endsWith(LocalTagFileOps.TEMP_SUFFIX) || it.endsWith(LocalTagFileOps.BACKUP_SUFFIX) }

    @Test
    fun `a good write saves the tags and leaves no temp file`() {
        val file = song()

        val result = AtomicTagWrite.write(
            originalPath = file.absolutePath,
            ops = Ops(),
            writeTags = { path ->
                File(path).writeText("TAGGED")
                true
            },
            readBack = { path -> File(path).readText() == "TAGGED" },
        )

        assertTrue(result.saved)
        assertEquals("TAGGED", file.readText())
        assertTrue(tempLeftovers().isEmpty())
    }

    @Test
    fun `a failed read-back leaves the original exactly as it was`() {
        val file = song()

        val result = AtomicTagWrite.write(
            originalPath = file.absolutePath,
            ops = Ops(),
            writeTags = { path ->
                File(path).writeText("HALF WRITTEN")
                true
            },
            readBack = { false },
        )

        assertFalse(result.saved)
        assertEquals(TagWriteFailure.READ_BACK, result.failure)
        assertEquals("ORIGINAL", file.readText())
        assertTrue(tempLeftovers().isEmpty())
    }

    @Test
    fun `a failed swap leaves the original and reports it`() {
        val file = song()

        val result = AtomicTagWrite.write(
            originalPath = file.absolutePath,
            ops = Ops(replaceResult = false),
            writeTags = { path ->
                File(path).writeText("TAGGED")
                true
            },
            readBack = { path -> File(path).readText() == "TAGGED" },
        )

        assertFalse(result.saved)
        assertEquals(TagWriteFailure.SWAP, result.failure)
        assertEquals(file.absolutePath, result.filePath)
        assertEquals("ORIGINAL", file.readText())
        assertTrue(tempLeftovers().isEmpty())
    }

    @Test
    fun `a disk error while copying the file is reported and the original is kept`() {
        val file = song()

        val result = AtomicTagWrite.write(
            originalPath = file.absolutePath,
            ops = Ops(throwOnCopy = true),
            writeTags = { true },
            readBack = { true },
        )

        assertFalse(result.saved)
        assertEquals(TagWriteFailure.DISK, result.failure)
        assertEquals("ORIGINAL", file.readText())
    }

    @Test
    fun `a disk error during the swap is reported and the original is kept`() {
        val file = song()

        val result = AtomicTagWrite.write(
            originalPath = file.absolutePath,
            ops = Ops(throwOnWrite = true),
            writeTags = { path ->
                File(path).writeText("TAGGED")
                true
            },
            readBack = { path -> File(path).readText() == "TAGGED" },
        )

        assertFalse(result.saved)
        assertEquals(TagWriteFailure.DISK, result.failure)
        assertEquals("ORIGINAL", file.readText())
    }

    @Test
    fun `a tag write that returns false does not touch the original`() {
        val file = song()

        val result = AtomicTagWrite.write(
            originalPath = file.absolutePath,
            ops = Ops(),
            writeTags = { false },
            readBack = { true },
        )

        assertFalse(result.saved)
        assertEquals(TagWriteFailure.TAG_WRITE, result.failure)
        assertEquals("ORIGINAL", file.readText())
        assertTrue(tempLeftovers().isEmpty())
    }

    @Test
    fun `a missing file is reported before anything is copied`() {
        val missing = File(folder.root, "not-here.mp3")

        val result = AtomicTagWrite.write(
            originalPath = missing.absolutePath,
            ops = Ops(),
            writeTags = { true },
            readBack = { true },
        )

        assertFalse(result.saved)
        assertEquals(TagWriteFailure.FILE_MISSING, result.failure)
    }

    @Test
    fun `the local swap replaces the bytes and leaves no copy behind`() {
        val target = folder.newFile("song.mp3").apply { writeText("OLD") }
        val source = folder.newFile("song.mp3.tmp").apply { writeText("NEW AND LONGER") }

        val swapped = LocalTagFileOps().replace(source.absolutePath, target.absolutePath)

        assertTrue(swapped)
        assertEquals("NEW AND LONGER", target.readText())
        assertFalse(source.exists())
        assertTrue(tempLeftovers().isEmpty())
    }

    @Test
    fun `only a saved outcome reports success`() {
        val saved = TagWriteOutcome.saved("/music/a.mp3")
        val failed = TagWriteOutcome.failed("/music/b.mp3", TagWriteFailure.SWAP)

        assertTrue(saved.saved)
        assertEquals(null, saved.failure)
        assertFalse(failed.saved)
        assertEquals("/music/b.mp3", failed.filePath)
        assertEquals(TagWriteFailure.SWAP, failed.failure)
    }
}
