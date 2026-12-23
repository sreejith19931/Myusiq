package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileMoverTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** A small file table, so a cross-volume or broken move can be simulated. */
    private class FakeOps(
        private val files: MutableMap<String, ByteArray>,
        private val renameWorks: Boolean = true,
        private val copyWorks: Boolean = true,
        private val copyTruncates: Boolean = false,
        private val undeletable: Set<String> = emptySet(),
    ) : FileMover.Ops {
        override fun exists(path: String) = files.containsKey(path)
        override fun size(path: String) = files[path]?.size?.toLong() ?: 0L

        override fun rename(from: String, to: String): Boolean {
            if (!renameWorks) return false
            val bytes = files.remove(from) ?: return false
            files[to] = bytes
            return true
        }

        override fun copy(from: String, to: String): Boolean {
            if (!copyWorks) return false
            val bytes = files[from] ?: return false
            files[to] = if (copyTruncates) bytes.copyOf(bytes.size / 2) else bytes
            return true
        }

        override fun delete(path: String): Boolean =
            if (path in undeletable) false else files.remove(path) != null
    }

    private val bytes = byteArrayOf(1, 2, 3, 4, 5)

    @Test
    fun `a rename that is proven moves the file`() {
        val ops = FakeOps(mutableMapOf("/a/song.mp3" to bytes))

        val move = FileMover.move("/a/song.mp3", "/b/song.mp3", ops)

        assertTrue(move.ok)
        assertEquals("/b/song.mp3", move.to)
        assertFalse(ops.exists("/a/song.mp3"))
        assertTrue(ops.exists("/b/song.mp3"))
    }

    @Test
    fun `a refused rename copies, verifies and removes the old file`() {
        val ops = FakeOps(mutableMapOf("/a/song.mp3" to bytes), renameWorks = false)

        val move = FileMover.move("/a/song.mp3", "/b/song.mp3", ops)

        assertTrue(move.ok)
        assertTrue(ops.exists("/b/song.mp3"))
        assertFalse(ops.exists("/a/song.mp3"))
    }

    @Test
    fun `a short copy keeps the old file and removes the partial one`() {
        val ops = FakeOps(
            mutableMapOf("/a/song.mp3" to bytes),
            renameWorks = false,
            copyTruncates = true,
        )

        val move = FileMover.move("/a/song.mp3", "/b/song.mp3", ops)

        assertFalse(move.ok)
        assertEquals(MoveFailure.VERIFY_FAILED, move.failure)
        assertEquals("/a/song.mp3", move.from)
        assertTrue(ops.exists("/a/song.mp3"))
        assertFalse(ops.exists("/b/song.mp3"))
    }

    @Test
    fun `a failed copy keeps the old file`() {
        val ops = FakeOps(mutableMapOf("/a/song.mp3" to bytes), renameWorks = false, copyWorks = false)

        val move = FileMover.move("/a/song.mp3", "/b/song.mp3", ops)

        assertFalse(move.ok)
        assertEquals(MoveFailure.COPY_FAILED, move.failure)
        assertTrue(ops.exists("/a/song.mp3"))
    }

    @Test
    fun `an existing target is never overwritten`() {
        val ops = FakeOps(
            mutableMapOf(
                "/a/song.mp3" to bytes,
                "/b/song.mp3" to byteArrayOf(9, 9),
            )
        )

        val move = FileMover.move("/a/song.mp3", "/b/song.mp3", ops)

        assertFalse(move.ok)
        assertEquals(MoveFailure.TARGET_EXISTS, move.failure)
        assertEquals(5, ops.size("/a/song.mp3"))
    }

    @Test
    fun `a missing source is reported`() {
        val ops = FakeOps(mutableMapOf())

        val move = FileMover.move("/a/song.mp3", "/b/song.mp3", ops)

        assertFalse(move.ok)
        assertEquals(MoveFailure.SOURCE_MISSING, move.failure)
    }

    @Test
    fun `undo puts a moved file back`() {
        val ops = FakeOps(mutableMapOf("/a/song.mp3" to bytes))

        val move = FileMover.move("/a/song.mp3", "/b/song.mp3", ops)
        val undone = FileMover.undo(move, ops)

        assertTrue(undone.ok)
        assertTrue(ops.exists("/a/song.mp3"))
        assertFalse(ops.exists("/b/song.mp3"))
    }

    @Test
    fun `a copy whose source cannot be deleted is a failed move with no duplicate target`() {
        val ops = FakeOps(
            mutableMapOf("/a/song.mp3" to bytes),
            renameWorks = false,
            undeletable = setOf("/a/song.mp3"),
        )

        val move = FileMover.move("/a/song.mp3", "/b/song.mp3", ops)

        assertFalse(move.ok)
        assertEquals(MoveFailure.SOURCE_DELETE_FAILED, move.failure)
        assertEquals("/a/song.mp3", move.from)
        assertTrue(ops.exists("/a/song.mp3"))
        assertFalse(ops.exists("/b/song.mp3"))
    }

    @Test
    fun `a real move on one disk is checked and leaves one copy`() {
        val source = folder.newFile("song.mp3").apply { writeText("AUDIO BYTES") }
        val target = File(folder.root, "moved/song.mp3")

        val move = FileMover.move(source.absolutePath, target.absolutePath)

        assertTrue(move.ok)
        assertFalse(source.exists())
        assertEquals("AUDIO BYTES", target.readText())
    }
}
