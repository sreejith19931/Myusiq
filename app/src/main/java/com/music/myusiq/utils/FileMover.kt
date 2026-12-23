package com.music.myusiq.utils

import java.io.File

/** Why a move did not happen. */
enum class MoveFailure {
    SOURCE_MISSING,
    TARGET_EXISTS,
    RENAME_FAILED,
    COPY_FAILED,
    VERIFY_FAILED,
    /** The copy verified, but the old file could not be removed. */
    SOURCE_DELETE_FAILED,
}

/**
 * The result of a move. [from] is still the file's path when [ok] is false, so
 * the caller can put the old name in a message and offer to undo a move that
 * did happen.
 */
data class MoveOutcome(
    val ok: Boolean,
    val from: String,
    val to: String,
    val failure: MoveFailure? = null,
) {
    companion object {
        fun moved(from: String, to: String) = MoveOutcome(true, from, to)
        fun failed(from: String, to: String, failure: MoveFailure) =
            MoveOutcome(false, from, to, failure)
    }
}

/**
 * Moves a user's audio file only when the move is proven.
 *
 * A plain `renameTo` is not trusted: the target must exist with the same size
 * and the source must be gone. A rename that fails (for example across two
 * volumes) is done as copy + verify + delete of the source. A failed move
 * leaves the file at its old path, and a partial target is removed.
 */
object FileMover {

    /** The file operations a move needs. Tests replace this. */
    interface Ops {
        fun exists(path: String): Boolean
        fun size(path: String): Long
        fun rename(from: String, to: String): Boolean
        fun copy(from: String, to: String): Boolean
        fun delete(path: String): Boolean
        fun makeParents(path: String): Boolean = true
    }

    fun move(from: String, to: String, ops: Ops = LocalFileMoveOps): MoveOutcome {
        if (from == to) return MoveOutcome.moved(from, to)
        return try {
            if (!ops.exists(from)) return MoveOutcome.failed(from, to, MoveFailure.SOURCE_MISSING)
            if (ops.exists(to)) return MoveOutcome.failed(from, to, MoveFailure.TARGET_EXISTS)

            val expected = ops.size(from)
            ops.makeParents(to)

            if (ops.rename(from, to) && renamed(from, to, expected, ops)) {
                return MoveOutcome.moved(from, to)
            }

            // The rename did not work: copy, prove the copy, then remove the source.
            if (ops.exists(to)) ops.delete(to)
            if (!ops.copy(from, to)) {
                removePartial(to, ops)
                return MoveOutcome.failed(from, to, MoveFailure.COPY_FAILED)
            }
            if (!copied(to, expected, ops)) {
                removePartial(to, ops)
                return MoveOutcome.failed(from, to, MoveFailure.VERIFY_FAILED)
            }
            // Remove the old file, retrying once, and never report a completed
            // move while both copies exist: the caller would switch its path
            // while the old file stayed behind.
            var sourceRemoved = ops.delete(from)
            if (!sourceRemoved && ops.exists(from)) {
                sourceRemoved = ops.delete(from)
            }
            if (!sourceRemoved && ops.exists(from)) {
                removePartial(to, ops)
                return MoveOutcome.failed(from, to, MoveFailure.SOURCE_DELETE_FAILED)
            }
            MoveOutcome.moved(from, to)
        } catch (e: Exception) {
            MoveOutcome.failed(from, to, MoveFailure.RENAME_FAILED)
        }
    }

    /** Moves a file back after a move that [move] reported as done. */
    fun undo(move: MoveOutcome, ops: Ops = LocalFileMoveOps): MoveOutcome =
        if (move.ok && move.from != move.to) move(move.to, move.from, ops) else move

    /** A rename counts only when the new path holds the bytes and the old path is gone. */
    private fun renamed(from: String, to: String, expected: Long, ops: Ops): Boolean =
        copied(to, expected, ops) && !ops.exists(from)

    /** A copy counts when the new path holds the same number of bytes. */
    private fun copied(to: String, expected: Long, ops: Ops): Boolean =
        ops.exists(to) && ops.size(to) == expected

    private fun removePartial(path: String, ops: Ops) {
        runCatching { if (ops.exists(path)) ops.delete(path) }
    }
}

/** [FileMover.Ops] on the real file system. */
object LocalFileMoveOps : FileMover.Ops {

    override fun exists(path: String): Boolean = File(path).exists()

    override fun size(path: String): Long = File(path).length()

    override fun rename(from: String, to: String): Boolean = try {
        File(from).renameTo(File(to))
    } catch (e: Exception) {
        false
    }

    override fun copy(from: String, to: String): Boolean = try {
        File(from).copyTo(File(to), overwrite = true)
        File(to).length() == File(from).length()
    } catch (e: Exception) {
        false
    }

    override fun delete(path: String): Boolean = try {
        File(path).delete()
    } catch (e: Exception) {
        false
    }

    override fun makeParents(path: String): Boolean {
        val parent = File(path).parentFile ?: return true
        return parent.exists() || parent.mkdirs()
    }
}
