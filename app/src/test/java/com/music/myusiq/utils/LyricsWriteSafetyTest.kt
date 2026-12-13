package com.music.myusiq.utils

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Saving lyrics must never touch a file the user owns.
 *
 * A save used to delete `.txt` sidecars and truncate the old `.lrc` before it
 * wrote, so a blocked delete left an empty file. These checks read the real
 * source of the write path and fail if that comes back.
 */
class LyricsWriteSafetyTest {

    private val source = file("app/src/main/java/com/music/myusiq/ui/viewmodels/LyricsUseCase.kt")

    @Test
    fun `a lyrics save deletes no txt file`() {
        val save = functionBody("fun saveLyrics(")
        assertFalse("saveLyrics must not mention .txt", save.contains("\".txt\""))
        assertFalse("saveLyrics must not delete before it writes", save.contains("deleteFileSafely"))
    }

    @Test
    fun `a lyric file is not emptied before the delete`() {
        val delete = functionBody("private fun deleteFileSafely(")
        assertFalse("deleteFileSafely must not truncate the file", delete.contains("writeText(\"\")"))
        assertFalse("deleteFileSafely must not open the file for writing", delete.contains("FileOutputStream"))
    }

    /** The body of one function, from its signature to the next `fun` at the same indent. */
    private fun functionBody(signature: String): String {
        val text = source.readText()
        val start = text.indexOf(signature)
        assertTrue("$signature is missing", start >= 0)
        val next = text.indexOf("\n    fun ", start + signature.length)
        val nextPrivate = text.indexOf("\n    private fun ", start + signature.length)
        val ends = listOf(next, nextPrivate).filter { it > 0 }
        val end = ends.minOrNull() ?: text.length
        return text.substring(start, end)
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
}
