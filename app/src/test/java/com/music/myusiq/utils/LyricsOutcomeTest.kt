package com.music.myusiq.utils

import com.music.myusiq.ui.viewmodels.LyricsDeleteOutcome
import com.music.myusiq.ui.viewmodels.LyricsSaveOutcome
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression checks for R7 / R12 / R14 / R23 / I9.
 *
 * The Android storage and MediaStore paths cannot run on a plain JVM, so these
 * tests cover the pure outcome logic and read the real source to make sure the
 * silent-failure and old-Android bugs do not come back.
 */
class LyricsOutcomeTest {

    private fun file(path: String): File = if (File(path).exists()) File(path) else File("../$path")

    private fun source(path: String): String = file(path).readText()

    @Test
    fun `a save outcome says what really reached the disk`() {
        val full = LyricsSaveOutcome(dbSaved = true, sidecarSaved = true, appCopySaved = true, tagSaved = true)
        assertTrue(full.fullySaved)
        assertTrue(full.anySaved)
        assertTrue(full.savedForPlayback)

        // Android 11+ blocks the sidecar and tag; the app copy still plays.
        val libraryOnly = LyricsSaveOutcome(dbSaved = true, sidecarSaved = false, appCopySaved = true, tagSaved = false)
        assertFalse(libraryOnly.fullySaved)
        assertTrue(libraryOnly.savedForPlayback)
        assertTrue(libraryOnly.anySaved)

        val nothing = LyricsSaveOutcome(dbSaved = false, sidecarSaved = false, appCopySaved = false, tagSaved = false)
        assertFalse(nothing.anySaved)
        assertFalse(nothing.savedForPlayback)
    }

    @Test
    fun `a delete outcome is complete only when all three parts cleared`() {
        assertTrue(LyricsDeleteOutcome(dbSaved = true, filesRemoved = true, tagCleared = true).complete)
        assertFalse(LyricsDeleteOutcome(dbSaved = true, filesRemoved = true, tagCleared = false).complete)
        assertFalse(LyricsDeleteOutcome(dbSaved = false, filesRemoved = true, tagCleared = true).complete)
    }

    @Test
    fun `clearing lyrics checks the tag on read-back`() {
        val editor = source("app/src/main/java/com/music/myusiq/utils/FileTagEditor.kt")
        assertFalse("clearing lyrics must not return true without checking", editor.contains("else true"))
        assertTrue("ExpectedTags must carry a lyricsEmpty expectation", editor.contains("val lyricsEmpty: Boolean = false"))
        assertTrue("tagsMatch must check the empty LYRICS field", editor.contains("lyricsCleared"))
        assertTrue("clearing sets lyricsEmpty", editor.contains("lyricsEmpty = lyrics.isBlank()"))
    }

    @Test
    fun `embedLyrics has a MediaStore fallback for Android 11 plus`() {
        val editor = source("app/src/main/java/com/music/myusiq/utils/FileTagEditor.kt")
        assertTrue(editor.contains("fun embedLyrics(context: Context, file: File, lyrics: String)"))
        assertTrue(editor.contains("findAudioUri("))
        assertTrue(editor.contains("embedLyricsThroughUri("))
    }

    @Test
    fun `saveLyrics returns an outcome and verifies each write`() {
        val useCase = source("app/src/main/java/com/music/myusiq/ui/viewmodels/LyricsUseCase.kt")
        assertTrue(useCase.contains("suspend fun saveLyrics(path: String, lyrics: String): LyricsSaveOutcome"))
        assertTrue("sidecar write must be verified", useCase.contains("sidecarSaved = writeLyricFile("))
        assertTrue("tag result must be recorded", useCase.contains("embedLyrics(application, musicFile, lyrics).saved"))
        assertTrue("app copy must be verified", useCase.contains("appCopySaved = fileHasText("))
        assertTrue("app copy is written even when shared storage blocks", useCase.contains("getExternalFilesDir(null)"))
    }

    @Test
    fun `deleteLyrics returns an outcome and verifies the tag`() {
        val useCase = source("app/src/main/java/com/music/myusiq/ui/viewmodels/LyricsUseCase.kt")
        assertTrue(useCase.contains("suspend fun deleteLyrics(path: String): LyricsDeleteOutcome"))
        assertTrue(useCase.contains("tagCleared = com.music.myusiq.utils.FileTagEditor.embedLyrics(application, musicFile, \"\").saved"))
        assertTrue("file delete reports success only when gone", useCase.contains("return !file.exists()"))
    }

    @Test
    fun `lyric editor shows the real save result instead of a blanket toast`() {
        val editor = source("app/src/main/java/com/music/myusiq/ui/components/LyricEditorBottomSheet.kt")
        assertFalse(editor.contains("Synced LRC saved!"))
        assertFalse(editor.contains("Song path or lyrics empty"))
        assertTrue(editor.contains("saveLyricsWithOutcome("))
        assertTrue(editor.contains("R.string.lyric_editor_saved_library_only"))
        val strings = source("app/src/main/res/values/strings_lyrics.xml")
        listOf(
            "lyric_editor_saved_full",
            "lyric_editor_saved_library_only",
            "lyric_editor_saved_partial",
            "lyric_editor_save_failed",
            "lyric_editor_empty",
        ).forEach { key ->
            assertTrue("$key must exist", strings.contains("name=\"$key\""))
        }
    }

    @Test
    fun `plain http ChartLyrics provider is gone`() {
        val useCase = source("app/src/main/java/com/music/myusiq/ui/viewmodels/LyricsUseCase.kt")
        assertFalse(useCase.contains("chartlyrics.com"))
        assertFalse(useCase.contains("http://api.chartlyrics"))
        assertTrue("LRCLIB stays", useCase.contains("https://lrclib.net/api/search"))
    }

    @Test
    fun `duplicate cleanup reports failed files and does not drop mood data before confirm`() {
        val janitor = source("app/src/main/java/com/music/myusiq/ui/LibraryJanitorFragment.kt")
        val start = janitor.indexOf("private fun deleteDuplicates()")
        assertTrue(start >= 0)
        val end = janitor.indexOf("private data class DuplicateDeleteResult", start)
        val body = janitor.substring(start, end)
        assertFalse(
            "mood profiles must not be invalidated before the delete dialog",
            body.contains("invalidateMoodProfilesFor(songsToDelete"),
        )
        assertTrue(body.contains("R.string.janitor_deleted_files_failed"))
        assertTrue(body.contains("deleteDuplicateFiles("))
        assertTrue(body.contains("result.failedNames"))
        val viewModel = source("app/src/main/java/com/music/myusiq/ui/viewmodels/PlaybackViewModel.kt")
        val deletion = viewModel.indexOf("fun processTrackDeletion()")
        val invalidateAt = viewModel.indexOf("invalidateMoodProfilesFor(idsToDelete.toList())", deletion)
        val consumeAt = viewModel.indexOf("consumePendingDeleteIntent()", deletion)
        assertTrue("mood profiles invalidated after the deletion", invalidateAt > deletion)
        assertTrue("mood invalidation happens before cleanup ends", consumeAt > invalidateAt)
    }

    @Test
    fun `old Android asks for the legacy write permission`() {
        val manager = source("app/src/main/java/com/music/myusiq/ui/PermissionManager.kt")
        assertTrue(manager.contains("Manifest.permission.WRITE_EXTERNAL_STORAGE"))
        assertTrue(manager.contains("Build.VERSION_CODES.Q"))
        assertTrue(manager.contains("storageWriteLauncher"))
    }

    @Test
    fun `metadata update embeds lyrics through the MediaStore aware overload`() {
        val useCase = source("app/src/main/java/com/music/myusiq/ui/viewmodels/MetadataUpdateUseCase.kt")
        assertTrue(useCase.contains("FileTagEditor.embedLyrics(context, File(newFilePath), lyricsText)"))
        assertFalse(useCase.contains("FileTagEditor.embedLyrics(File(newFilePath), lyricsText)"))
    }

    @Test
    fun `saveLyrics still passes the write safety invariants`() {
        val useCase = source("app/src/main/java/com/music/myusiq/ui/viewmodels/LyricsUseCase.kt")
        val start = useCase.indexOf("fun saveLyrics(")
        assertTrue(start >= 0)
        val nextFun = listOf(
            useCase.indexOf("\n    fun ", start + 10),
            useCase.indexOf("\n    private fun ", start + 10),
        ).filter { it > 0 }.minOrNull() ?: useCase.length
        val body = useCase.substring(start, nextFun)
        assertFalse(body.contains("\".txt\""))
        assertFalse(body.contains("deleteFileSafely"))
        assertEquals(true, !body.contains("writeText(\"\")"))
    }
}
