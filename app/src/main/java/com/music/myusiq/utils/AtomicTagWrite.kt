package com.music.myusiq.utils

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Why a tag write did not reach the disk. */
enum class TagWriteFailure {
    FILE_MISSING,
    TEMP_COPY,
    TEMP_EMPTY,
    TAG_WRITE,
    READ_BACK,
    SWAP,
    DISK,
}

/** What happened to one audio file during a tag edit. */
data class TagWriteOutcome(
    val saved: Boolean,
    val filePath: String,
    val failure: TagWriteFailure? = null,
) {
    companion object {
        fun saved(path: String) = TagWriteOutcome(saved = true, filePath = path)

        fun failed(path: String, failure: TagWriteFailure) =
            TagWriteOutcome(saved = false, filePath = path, failure = failure)
    }
}

/**
 * Writes tags without ever putting the original file at risk.
 *
 * The steps are fixed:
 *  1. copy the file to a temp file in the same folder,
 *  2. write the tags into the temp file,
 *  3. read the tags back from the temp file,
 *  4. swap the temp file into place,
 *  5. delete the temp file (in every case).
 *
 * The original is not touched before the read-back passes, and a failed swap
 * leaves it exactly as it was. Every failure comes back as a named reason, so
 * the caller can tell the user which file did not save.
 */
object AtomicTagWrite {

    /** The file operations the writer needs. Tests replace this. */
    interface FileOps {
        fun exists(path: String): Boolean
        fun size(path: String): Long

        /** A temp file next to [path] with a copy of its bytes, or null. */
        fun copyBeside(path: String): String?

        /** True only when [target] holds the bytes of [source] afterwards. */
        fun replace(source: String, target: String): Boolean
        fun delete(path: String)
    }

    fun write(
        originalPath: String,
        ops: FileOps,
        writeTags: (String) -> Boolean,
        readBack: (String) -> Boolean,
    ): TagWriteOutcome {
        var temp: String? = null
        return try {
            if (!ops.exists(originalPath)) {
                return TagWriteOutcome.failed(originalPath, TagWriteFailure.FILE_MISSING)
            }
            temp = ops.copyBeside(originalPath)
                ?: return TagWriteOutcome.failed(originalPath, TagWriteFailure.TEMP_COPY)
            if (ops.size(temp) <= 0L) {
                return TagWriteOutcome.failed(originalPath, TagWriteFailure.TEMP_EMPTY)
            }
            if (!writeTags(temp)) {
                return TagWriteOutcome.failed(originalPath, TagWriteFailure.TAG_WRITE)
            }
            if (!readBack(temp)) {
                return TagWriteOutcome.failed(originalPath, TagWriteFailure.READ_BACK)
            }
            if (!ops.replace(temp, originalPath)) {
                return TagWriteOutcome.failed(originalPath, TagWriteFailure.SWAP)
            }
            TagWriteOutcome.saved(originalPath)
        } catch (e: Exception) {
            TagWriteOutcome.failed(originalPath, TagWriteFailure.DISK)
        } finally {
            // Only the scratch copy is removed here; the original was never replaced.
            temp?.let { path -> runCatching { ops.delete(path) } }
        }
    }
}

/** [AtomicTagWrite.FileOps] on the real file system. */
class LocalTagFileOps : AtomicTagWrite.FileOps {

    override fun exists(path: String): Boolean = File(path).exists()

    override fun size(path: String): Long = File(path).length()

    override fun copyBeside(path: String): String? {
        val source = File(path)
        val dir = source.parentFile ?: return null
        val temp = File(dir, source.name + TEMP_SUFFIX)
        return try {
            if (temp.exists()) temp.delete()
            source.copyTo(temp, overwrite = true)
            if (temp.length() != source.length()) {
                temp.delete()
                null
            } else {
                temp.absolutePath
            }
        } catch (e: Exception) {
            runCatching { temp.delete() }
            null
        }
    }

    override fun replace(source: String, target: String): Boolean {
        val sourceFile = File(source)
        val targetFile = File(target)
        val expected = sourceFile.length()
        if (expected <= 0L) return false

        // 1. An atomic rename changes the name and the bytes in one step.
        try {
            Files.move(
                sourceFile.toPath(),
                targetFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            if (targetFile.length() == expected && !sourceFile.exists()) return true
        } catch (_: Exception) {
            // Different file system, or the OS refused the atomic move.
        }

        if (!sourceFile.exists()) return targetFile.length() == expected

        // 2. Copy, with the old bytes kept until the new bytes are proven.
        val backup = File(targetFile.parentFile, targetFile.name + BACKUP_SUFFIX)
        try {
            targetFile.copyTo(backup, overwrite = true)
        } catch (e: Exception) {
            // Without a backup the original must not be written to.
            runCatching { backup.delete() }
            return false
        }
        return try {
            sourceFile.copyTo(targetFile, overwrite = true)
            if (targetFile.length() != expected) throw IOException("short copy")
            backup.delete()
            sourceFile.delete()
            true
        } catch (e: Exception) {
            runCatching { backup.copyTo(targetFile, overwrite = true) }
            // Keep the backup when the restore did not put the bytes back.
            if (targetFile.length() == backup.length()) runCatching { backup.delete() }
            false
        }
    }

    override fun delete(path: String) {
        File(path).delete()
    }

    companion object {
        const val TEMP_SUFFIX = ".myusiq-tag.tmp"
        const val BACKUP_SUFFIX = ".myusiq-orig"
    }
}
