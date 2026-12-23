package com.music.myusiq.ui.viewmodels

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.music.myusiq.utils.AppLog as Log
import com.music.myusiq.data.MusicRepository
import com.music.myusiq.domain.models.LyricsOverride
import com.music.myusiq.utils.LrcFetcher
import com.music.myusiq.utils.LyricsCleanupPlan
import com.music.myusiq.utils.LyricsCopyKey
import com.music.myusiq.utils.LyricsFileRegistry
import com.music.myusiq.utils.LyricsText
import com.music.myusiq.utils.PlatformUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * What one lyrics save really wrote. Each part is checked against the disk or
 * the database, so the editor never reports success for a write that failed.
 */
data class LyricsSaveOutcome(
    val dbSaved: Boolean,
    val sidecarSaved: Boolean,
    val appCopySaved: Boolean,
    val tagSaved: Boolean,
    /**
     * True when a `.lrc` sidecar next to the track already existed and was not
     * written by this app. It is left untouched; the keyed app-private copy
     * holds the new lyrics instead.
     */
    val userSidecarPreserved: Boolean = false,
) {
    /** True when at least one copy of the lyrics was stored. */
    val anySaved: Boolean get() = dbSaved || sidecarSaved || appCopySaved || tagSaved

    /** True when the app can show the lyrics later, even if no file was written. */
    val savedForPlayback: Boolean get() = dbSaved || appCopySaved

    /** Every part that can hold lyrics was written. */
    val fullySaved: Boolean get() =
        dbSaved && (sidecarSaved || appCopySaved) && tagSaved
}

/** What one lyrics delete really removed. */
data class LyricsDeleteOutcome(
    val dbSaved: Boolean,
    val filesRemoved: Boolean,
    val tagCleared: Boolean,
    /**
     * Lyric files that are still on disk after the delete because the app does
     * not own them (a user `.lrc`, any `.txt`) or because removal failed.
     */
    val remainingFiles: List<String> = emptyList(),
) {
    /** True only when nothing at all is left that could show lyrics again. */
    val complete: Boolean get() =
        dbSaved && filesRemoved && tagCleared && remainingFiles.isEmpty()

    /** True when a user-owned lyric sidecar (or another file) survived the delete. */
    val hasLeftoverFiles: Boolean get() = remainingFiles.isNotEmpty()
}

class LyricsUseCase(
    private val musicRepository: MusicRepository,
    private val application: Application,
    private val scope: CoroutineScope,
    private val lrcFetcher: LrcFetcher = LrcFetcher(),
) {
    private companion object {
        /** Last seen modification time of each song's sidecar lyric file. */
        const val STAMP_PREFS = "lyrics_file_stamps"

        /**
         * Prefix of a tombstone entry: the modification time of the sidecar
         * files that survived an explicit delete. While no lyric file is newer
         * than that stamp the song reads as having no lyrics, even if a user
         * owned `.lrc`/`.txt` is still on disk.
         */
        const val DELETED_PREFIX = "deleted:"
    }

    suspend fun getLyricsForSong(path: String): String? {
        val normalizedPath = PlatformUtils.normalizePath(path)
        val dbRecord = musicRepository.getLyricsForPath(normalizedPath)
        val cachedText = dbRecord?.rawLyrics?.takeIf { it.isNotBlank() }

        // The database row used to win for good, so a lyric the user fixed by
        // hand, or a `.lrc` downloaded next to the track, never showed again.
        // Compare the newest sidecar file against the file we cached last and
        // re-read when the file is newer.
        val fileStamp = withContext(Dispatchers.IO) { newestSidecarStamp(path, normalizedPath) }
        // An explicit delete hides lyric files that were left behind untouched
        // (a user owned sidecar, a `.txt`). A sidecar edited after the delete
        // is new input and is read again.
        if (isDeletedAt(normalizedPath, fileStamp)) return null
        clearDeletedIfStale(normalizedPath, fileStamp)
        val cachedStamp = stamps().getLong(normalizedPath, 0L)
        val fileIsNewer = fileStamp > 0L && fileStamp > cachedStamp
        if (cachedText != null && !fileIsNewer) return cachedText

        // Try local file loading and physical audio tag extraction as fallback
        val fileLyrics = withContext(Dispatchers.IO) {
            try {
                val musicFile = File(path)
                if (musicFile.exists()) {
                    val parentFolder = musicFile.parentFile
                    val lyricsDir = File(parentFolder, "lyrics")
                    val baseName = musicFile.nameWithoutExtension

                    // 1. Check 'lyrics' subfolder (Priority)
                    val lrcFile = File(lyricsDir, "$baseName.lrc")
                    if (lrcFile.exists() && lrcFile.length() > 0) return@withContext LyricsText.read(lrcFile)

                    val txtFile = File(lyricsDir, "$baseName.txt")
                    if (txtFile.exists() && txtFile.length() > 0) return@withContext LyricsText.read(txtFile)

                    // 2. Check same folder
                    val sameFolderLrc = File(parentFolder, "$baseName.lrc")
                    if (sameFolderLrc.exists() && sameFolderLrc.length() > 0) return@withContext LyricsText.read(sameFolderLrc)

                    val sameFolderTxt = File(parentFolder, "$baseName.txt")
                    if (sameFolderTxt.exists() && sameFolderTxt.length() > 0) return@withContext LyricsText.read(sameFolderTxt)

                    // 3. Check the per-track app copy (legacy basename copy only
                    //    as a migration fallback).
                    val backupLrc = findAppCopy(normalizedPath, baseName)
                    if (backupLrc != null && backupLrc.exists() && backupLrc.length() > 0) {
                        return@withContext LyricsText.read(backupLrc)
                    }

                    // 4. Try extracting embedded lyrics from ID3/FLAC tag directly
                    val embeddedLyrics = com.music.myusiq.utils.FileTagEditor.extractLyrics(musicFile)
                    if (!embeddedLyrics.isNullOrBlank()) return@withContext embeddedLyrics
                }
                null
            } catch (_: Exception) {
                null
            }
        }

        if (!fileLyrics.isNullOrBlank()) {
            val validLyrics: String = fileLyrics
            // Cache in DB for faster future access and to associate with this new path
            scope.launch(Dispatchers.IO) {
                musicRepository.upsertLyrics(LyricsOverride(normalizedPath, validLyrics))
                rememberStamp(normalizedPath, fileStamp)
            }
            return validLyrics
        }

        // The file went away or holds nothing: the old database text is still
        // the best copy, so keep showing it.
        return cachedText
    }

    // ------------------------------------------------------ lyric file stamps

    private fun appLyricsDir(): File? =
        application.getExternalFilesDir(null)?.let { File(it, "lyrics") }

    /** The keyed app copy of one track, or the legacy basename copy as fallback. */
    private fun findAppCopy(normalizedPath: String, baseName: String): File? {
        val dir = appLyricsDir() ?: return null
        val keyed = File(dir, LyricsCopyKey.fileName(normalizedPath, baseName))
        if (keyed.exists() && keyed.length() > 0) return keyed
        val legacy = File(dir, LyricsCopyKey.legacyFileName(baseName))
        if (!legacy.exists() || legacy.length() == 0L) return null
        migrateLegacyAppCopy(legacy, keyed)
        return if (keyed.exists() && keyed.length() > 0) keyed else legacy
    }

    /**
     * Moves a basename-only app copy (old versions) to its per-track name.
     * Only copies the app recorded as its own are moved; anything else is
     * left exactly where it is.
     */
    private fun migrateLegacyAppCopy(legacy: File, keyed: File) {
        if (keyed.exists()) return
        val registry = LyricsFileRegistry.forApp(application)
        if (legacy.absolutePath !in registry.recorded()) return
        try {
            keyed.parentFile?.let { if (!it.exists()) it.mkdirs() }
            val migrated = if (legacy.renameTo(keyed)) {
                true
            } else {
                legacy.copyTo(keyed, overwrite = false).let { it.exists() && it.length() == legacy.length() }
            }
            if (migrated && keyed.exists()) {
                registry.record(keyed.absolutePath)
                registry.forget(legacy.absolutePath)
                if (legacy.exists() && legacy.absolutePath != keyed.absolutePath) legacy.delete()
            }
        } catch (e: Exception) {
            Log.w("LyricsUseCase", "Could not migrate legacy lyric copy ${legacy.absolutePath}", e)
        }
    }

    /** Every place an app-created copy of this track's lyrics can live. */
    private fun appCopyCandidates(normalizedPath: String, baseName: String): List<File> {
        val dir = appLyricsDir() ?: return emptyList()
        return listOf(
            File(dir, LyricsCopyKey.fileName(normalizedPath, baseName)),
            File(dir, LyricsCopyKey.legacyFileName(baseName)),
        )
    }

    /**
     * Sidecar lyric files for a song, in the same order the reader tries them.
     * The stamp of these files is what tells a cached database row apart from
     * a lyric the user changed afterwards.
     */
    private fun sidecarFiles(path: String, normalizedPath: String): List<File> {
        val musicFile = File(path)
        val parent = musicFile.parentFile ?: return emptyList()
        val baseName = musicFile.nameWithoutExtension
        val lyricsDir = File(parent, "lyrics")
        return listOfNotNull(
            File(lyricsDir, "$baseName.lrc"),
            File(lyricsDir, "$baseName.txt"),
            File(parent, "$baseName.lrc"),
            File(parent, "$baseName.txt"),
        ) + appCopyCandidates(normalizedPath, baseName)
    }

    /** Sidecar/app files that really hold lyrics right now. */
    private fun existingLyricFiles(path: String, normalizedPath: String): List<File> =
        sidecarFiles(path, normalizedPath).filter { it.exists() && it.length() > 0 }

    /** Newest modification time of the sidecar files, or 0 when there are none. */
    private fun newestSidecarStamp(path: String, normalizedPath: String = PlatformUtils.normalizePath(path)): Long =
        existingLyricFiles(path, normalizedPath)
            .maxOfOrNull { it.lastModified() }
            ?: 0L

    private fun stamps(): SharedPreferences =
        application.getSharedPreferences(STAMP_PREFS, Context.MODE_PRIVATE)

    private fun rememberStamp(normalizedPath: String, stamp: Long) {
        if (stamp <= 0L) return
        stamps().edit().putLong(normalizedPath, stamp).apply()
    }

    private fun deletedKey(normalizedPath: String): String = DELETED_PREFIX + normalizedPath

    /** True when an explicit delete is still in force for the current lyric files. */
    private fun isDeletedAt(normalizedPath: String, currentFileStamp: Long): Boolean {
        val prefs = stamps()
        val key = deletedKey(normalizedPath)
        if (!prefs.contains(key)) return false
        return currentFileStamp <= prefs.getLong(key, 0L)
    }

    /** A lyric sidecar changed after the delete, so the tombstone is obsolete. */
    private fun clearDeletedIfStale(normalizedPath: String, currentFileStamp: Long) {
        val prefs = stamps()
        val key = deletedKey(normalizedPath)
        if (prefs.contains(key) && currentFileStamp > prefs.getLong(key, 0L)) {
            prefs.edit().remove(key).apply()
        }
    }

    private fun clearDeleted(normalizedPath: String) {
        val prefs = stamps()
        val key = deletedKey(normalizedPath)
        if (prefs.contains(key)) prefs.edit().remove(key).apply()
    }

    /**
     * Records that the user deleted this song's lyrics. [survivingStamp] is the
     * newest modification time among lyric files left on disk, so untouched
     * user files do not bring the lyrics back on the next read.
     */
    private fun markDeleted(normalizedPath: String, survivingStamp: Long) {
        stamps().edit()
            .putLong(deletedKey(normalizedPath), survivingStamp)
            .remove(normalizedPath)
            .apply()
    }

    /** Deletes one file and returns true only when it is really gone. */
    private fun deleteFileSafely(file: File): Boolean {
        if (!file.exists()) return true

        // Never truncate first: if the delete is blocked, an empty .lrc is
        // worse than the old lyric. Try the direct delete, then MediaStore.

        // 1. Try standard Java File.delete()
        try {
            file.delete()
        } catch (e: Exception) {
            Log.d("LyricsUseCase", "File.delete() failed for ${file.absolutePath}: ${e.message}")
        }

        // 2. Try the MediaStore Files entry for the file (works when the app
        //    owns the row or the user gave write consent on Android 11+).
        if (file.exists()) {
            try {
                val collection = MediaStore.Files.getContentUri("external")
                val cursor = application.contentResolver.query(
                    collection,
                    arrayOf(MediaStore.Files.FileColumns._ID),
                    "${MediaStore.Files.FileColumns.DATA} = ?",
                    arrayOf(file.absolutePath),
                    null,
                )
                val id = cursor?.use { if (it.moveToFirst()) it.getLong(0) else null }
                if (id != null) {
                    val uri = android.content.ContentUris.withAppendedId(collection, id)
                    application.contentResolver.delete(uri, null, null)
                }
            } catch (e: Exception) {
                Log.e("LyricsUseCase", "ContentResolver delete failed for ${file.absolutePath}", e)
            }
        }

        try {
            MediaScannerConnection.scanFile(application, arrayOf(file.absolutePath), null, null)
        } catch (_: Exception) {}
        return !file.exists()
    }

    private fun fileHasText(file: File, text: String): Boolean = try {
        file.exists() && file.readText() == text
    } catch (_: Exception) {
        false
    }

    /**
     * Writes one sidecar `.lrc` and says whether the bytes are on disk.
     *
     * Direct writing works on Android 10 and older with storage permission,
     * and for files the app owns. On Android 11+ a shared-storage folder the
     * app does not own rejects it (EACCES); the MediaStore route is tried next
     * and the result is reported truthfully.
     */
    private fun writeLyricFile(target: File, lyrics: String, parentFolder: File, relativeFolder: String): Boolean {
        // 1. Direct write, verified by reading the bytes back.
        try {
            val dir = target.parentFile
            if (dir != null && !dir.exists()) dir.mkdirs()
            if (dir != null && dir.isDirectory) {
                target.writeText(lyrics)
                if (fileHasText(target, lyrics)) return true
            }
        } catch (e: Exception) {
            Log.w("LyricsUseCase", "Could not write lyrics file ${target.absolutePath} directly", e)
        }

        // 2. Update an existing MediaStore file row the app may write.
        val collection = MediaStore.Files.getContentUri("external")
        try {
            val cursor = application.contentResolver.query(
                collection,
                arrayOf(MediaStore.Files.FileColumns._ID),
                "${MediaStore.Files.FileColumns.DATA} = ?",
                arrayOf(target.absolutePath),
                null,
            )
            val id = cursor?.use { if (it.moveToFirst()) it.getLong(0) else null }
            if (id != null) {
                val uri = android.content.ContentUris.withAppendedId(collection, id)
                application.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                    output.write(lyrics.toByteArray(Charsets.UTF_8))
                    output.flush()
                }
                if (fileHasText(target, lyrics)) return true
            }
        } catch (e: Exception) {
            Log.w("LyricsUseCase", "Could not update lyrics file ${target.absolutePath} through MediaStore", e)
        }

        // 3. Create a new non-media file through MediaStore (Android 10+).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val relative = relativePathFor(parentFolder, relativeFolder) ?: return false
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, target.name)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                }
                val uri = application.contentResolver.insert(collection, values) ?: return false
                application.contentResolver.openOutputStream(uri)?.use { output ->
                    output.write(lyrics.toByteArray(Charsets.UTF_8))
                    output.flush()
                }
                val actualPath = mediaStorePathFor(uri)
                    ?: target.absolutePath
                LyricsFileRegistry.forApp(application).record(actualPath)
                return true
            } catch (e: Exception) {
                Log.w("LyricsUseCase", "Could not create lyrics file ${target.absolutePath} through MediaStore", e)
            }
        }
        return false
    }

    private fun mediaStorePathFor(uri: Uri): String? = try {
        application.contentResolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.DATA),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Relative path for a new MediaStore file. Android 11+ lets an app create
     * non-media files only in Documents and Download, so any other folder
     * returns null and the caller reports the sidecar as not written.
     */
    private fun relativePathFor(parentFolder: File, relativeFolder: String): String? {
        val external = Environment.getExternalStorageDirectory().absolutePath
        val rel = parentFolder.absolutePath.removePrefix(external).trim('/')
        val allowed = listOf("Download", "Documents")
        val topAllowed = allowed.any { top -> rel.equals(top, ignoreCase = true) || rel.startsWith("$top/", ignoreCase = true) }
        if (!topAllowed) return null
        val full = when {
            rel.isBlank() -> relativeFolder
            relativeFolder.isBlank() -> rel
            else -> "$rel/$relativeFolder"
        }
        return full.trim('/') + "/"
    }

    /**
     * Saves the lyrics and says exactly what reached the disk. Suspends until
     * the attempts are finished, so the editor can show the real result.
     */
    suspend fun saveLyrics(path: String, lyrics: String): LyricsSaveOutcome = withContext(Dispatchers.IO) {
        val normalizedPath = PlatformUtils.normalizePath(path)
        var dbSaved = false
        try {
            musicRepository.upsertLyrics(LyricsOverride(normalizedPath, lyrics))
            dbSaved = true
        } catch (e: Exception) {
            Log.e("LyricsUseCase", "Could not store the lyrics row", e)
        }

        var sidecarSaved = false
        var appCopySaved = false
        var tagSaved = false
        var userSidecarPreserved = false
        val registry = LyricsFileRegistry.forApp(application)
        try {
            val musicFile = File(path)
            if (musicFile.exists()) {
                val parentFolder = musicFile.parentFile
                val appLyricsDir = appLyricsDir()
                val baseName = musicFile.nameWithoutExtension

                // The writes below overwrite the old lyric, so nothing is
                // deleted first. A `.txt` sidecar and an `.lrc` that this app
                // did not write belong to the user and must survive a save.

                // 1. App-private copy, keyed by the full track path so two
                //    tracks with the same file name never share lyrics.
                if (appLyricsDir != null) {
                    try {
                        if (!appLyricsDir.exists()) appLyricsDir.mkdirs()
                        val backupLrcFile = File(appLyricsDir, LyricsCopyKey.fileName(normalizedPath, baseName))
                        backupLrcFile.writeText(lyrics)
                        appCopySaved = fileHasText(backupLrcFile, lyrics)
                        if (appCopySaved) {
                            registry.record(backupLrcFile.absolutePath)
                        }
                    } catch (e: Exception) {
                        Log.w("LyricsUseCase", "Could not write lyrics backup ${appLyricsDir.absolutePath}", e)
                    }
                }

                // 2. Sidecar .lrc next to the track, when the OS allows it.
                //    An existing sidecar is only overwritten when this app
                //    wrote it (it is in the ownership registry). A user or
                //    third-party `.lrc` is preserved and the keyed app copy
                //    above carries the saved lyrics instead.
                if (parentFolder != null) {
                    val lrcFile = File(File(parentFolder, "lyrics"), "$baseName.lrc")
                    val ownedByApp = lrcFile.absolutePath in registry.recorded()
                    if (lrcFile.exists() && !ownedByApp) {
                        userSidecarPreserved = true
                        Log.d("LyricsUseCase", "Keeping a lyric file the app did not write: ${lrcFile.absolutePath}")
                    } else {
                        sidecarSaved = writeLyricFile(lrcFile, lyrics, parentFolder, "lyrics")
                        if (sidecarSaved) {
                            registry.record(lrcFile.absolutePath)
                            MediaScannerConnection.scanFile(application, arrayOf(lrcFile.absolutePath), null, null)
                        }
                    }
                }

                // 3. Embed lyrics into the audio file tag (atomic or MediaStore).
                try {
                    tagSaved = com.music.myusiq.utils.FileTagEditor.embedLyrics(application, musicFile, lyrics).saved
                } catch (e: Exception) {
                    Log.e("LyricsUseCase", "Error embedding lyrics in audio tag", e)
                }
            }
        } catch (e: Exception) {
            Log.e("LyricsUseCase", "Error saving lyrics to disk", e)
        }
        if (dbSaved || appCopySaved || sidecarSaved) {
            // A new save replaces an earlier delete.
            clearDeleted(normalizedPath)
        }
        if (dbSaved) {
            // The database row now holds what the user saved. Stamp it with
            // the sidecar files as they stand after the save so a preserved
            // user sidecar (or the file just written) does not look like an
            // outside change on the next read.
            rememberStamp(normalizedPath, newestSidecarStamp(path, normalizedPath))
        }
        LyricsSaveOutcome(
            dbSaved = dbSaved,
            sidecarSaved = sidecarSaved,
            appCopySaved = appCopySaved,
            tagSaved = tagSaved,
            userSidecarPreserved = userSidecarPreserved,
        )
    }

    /**
     * Removes the lyrics of one song. Only files the app wrote are deleted, and
     * `.txt` sidecar files are never touched. The database row and the embedded
     * lyric tag are cleared so the song shows no lyrics any more, and the
     * returned outcome says which of those really worked.
     */
    suspend fun deleteLyrics(path: String): LyricsDeleteOutcome = withContext(Dispatchers.IO) {
        val normalizedPath = PlatformUtils.normalizePath(path)
        var dbSaved = false
        try {
            musicRepository.upsertLyrics(LyricsOverride(normalizedPath, ""))
            dbSaved = true
        } catch (e: Exception) {
            Log.e("LyricsUseCase", "Could not clear the lyrics row", e)
        }
        var ownedAllRemoved = true
        var tagCleared = false
        var remainingFiles: List<String> = emptyList()
        try {
            val musicFile = File(path)
            if (musicFile.exists()) {
                val baseName = musicFile.nameWithoutExtension
                val parentFolder = musicFile.parentFile
                val candidates = listOfNotNull(
                    parentFolder?.let { File(File(it, "lyrics"), "$baseName.lrc") },
                    parentFolder?.let { File(it, "$baseName.lrc") },
                ) + appCopyCandidates(normalizedPath, baseName)
                val deleteResult = deleteOwnedLyricFiles(candidates)
                ownedAllRemoved = deleteResult.allRemoved
                deleteResult.keptUnowned.forEach { path ->
                    Log.d("LyricsUseCase", "Keeping a lyric file the app did not write: $path")
                }
                stamps().edit().remove(normalizedPath).apply()
                tagCleared = com.music.myusiq.utils.FileTagEditor.embedLyrics(application, musicFile, "").saved
                remainingFiles = existingLyricFiles(path, normalizedPath).map { it.absolutePath }
                // Remember the delete so a surviving user `.lrc`/`.txt` is not
                // shown again (or counted as lyrics) until it is edited.
                markDeleted(normalizedPath, existingLyricFiles(path, normalizedPath).maxOfOrNull { it.lastModified() } ?: 0L)
            } else {
                // Nothing on disk to clear, so the delete is complete there.
                tagCleared = true
                markDeleted(normalizedPath, 0L)
            }
        } catch (e: Exception) {
            Log.e("LyricsUseCase", "Error deleting lyrics from disk", e)
            ownedAllRemoved = false
        }
        // A surviving file the app does not own means not every lyric file was
        // removed: the outcome says so instead of reporting a complete delete.
        val filesRemoved = ownedAllRemoved && remainingFiles.isEmpty()
        LyricsDeleteOutcome(
            dbSaved = dbSaved,
            filesRemoved = filesRemoved,
            tagCleared = tagCleared,
            remainingFiles = remainingFiles,
        )
    }

    /** What removing the app-owned lyric files did. */
    private data class OwnedDeleteResult(
        val allRemoved: Boolean,
        val keptUnowned: List<String>,
    )

    /**
     * Deletes a lyric file only when this app wrote it. A sidecar `.lrc` from
     * another source, and every `.txt` file, is left alone and reported back in
     * [OwnedDeleteResult.keptUnowned].
     */
    private fun deleteOwnedLyricFiles(files: List<File>): OwnedDeleteResult {
        val registry = LyricsFileRegistry.forApp(application)
        val recorded = registry.recorded()
        var allRemoved = true
        val keptUnowned = mutableListOf<String>()
        files.forEach { file ->
            if (!file.exists() || !LyricsFileRegistry.isLyricFile(file.absolutePath)) return@forEach
            if (file.absolutePath !in recorded) {
                keptUnowned.add(file.absolutePath)
                return@forEach
            }
            val removed = deleteFileSafely(file)
            if (removed) registry.forget(file.absolutePath) else allRemoved = false
        }
        return OwnedDeleteResult(allRemoved = allRemoved, keptUnowned = keptUnowned)
    }

    suspend fun deleteLyricsForSongs(songs: List<com.music.myusiq.domain.models.Song>) = withContext(Dispatchers.IO) {
        songs.forEach { deleteLyrics(it.path) }
    }

    /** What "clear all lyrics" would delete, so the UI can show the count and folders first. */
    suspend fun cleanupPlan(): LyricsCleanupPlan = withContext(Dispatchers.IO) {
        LyricsCleanupPlan.fromFiles(LyricsFileRegistry.forApp(application).removableFiles())
    }

    /**
     * Clears every lyric the app holds: the database overrides, the `.lrc` files
     * this app wrote, and the embedded lyric tags. `.txt` files and lyric files
     * from other sources stay. Returns the number of files deleted.
     */
    suspend fun deleteAllLyrics(songs: List<com.music.myusiq.domain.models.Song>): Int = withContext(Dispatchers.IO) {
        musicRepository.deleteAllLyrics()
        val allSongs = if (songs.isNotEmpty()) songs else musicRepository.getSongs(false)
        val registry = LyricsFileRegistry.forApp(application)

        allSongs.forEach { song ->
            try {
                val normalizedPath = PlatformUtils.normalizePath(song.path)
                musicRepository.upsertLyrics(LyricsOverride(normalizedPath, ""))
                val musicFile = File(song.path)
                if (musicFile.exists()) {
                    com.music.myusiq.utils.FileTagEditor.embedLyrics(application, musicFile, "")
                }
                // Same explicit delete state as deleteLyrics: user-owned
                // `.txt`/`.lrc` sidecars stay on disk but do not show again.
                val survivingStamp = existingLyricFiles(song.path, normalizedPath)
                    .maxOfOrNull { it.lastModified() } ?: 0L
                markDeleted(normalizedPath, survivingStamp)
            } catch (e: Exception) {
                Log.e("LyricsUseCase", "Error clearing lyrics for ${song.title}", e)
            }
        }

        // Only the .lrc files this app wrote are removed. Never .txt, never another file.
        val owned = registry.removableFiles()
        var deleted = 0
        owned.forEach { ownedPath ->
            val file = File(ownedPath)
                            if (LyricsFileRegistry.isLyricFile(ownedPath) && file.exists()) {
                    if (deleteFileSafely(file)) {
                        registry.forget(ownedPath)
                        deleted++
                    }
                }
        }
        deleted
    }

    suspend fun getSongsWithLyrics(songs: List<com.music.myusiq.domain.models.Song>): List<com.music.myusiq.domain.models.Song> {
        return withContext(Dispatchers.IO) {
            val overridesMap = musicRepository.getAllLyricsOverridesSync().associateBy { it.songPath.lowercase() }
            songs.filter { song ->
                val normalizedPath = PlatformUtils.normalizePath(song.path)
                val normPath = normalizedPath.lowercase()
                val override = overridesMap[normPath]
                if (override != null) {
                    return@filter override.rawLyrics.isNotBlank()
                }

                try {
                    val fileStamp = newestSidecarStamp(song.path, normalizedPath)
                    // Lyric files left behind by an explicit delete do not count.
                    if (isDeletedAt(normalizedPath, fileStamp)) return@filter false

                    val musicFile = File(song.path)
                    if (musicFile.exists()) {
                        if (existingLyricFiles(song.path, normalizedPath).isNotEmpty()) {
                            return@filter true
                        }

                        val embedded = com.music.myusiq.utils.FileTagEditor.extractLyrics(musicFile)
                        if (!embedded.isNullOrBlank()) return@filter true
                    }
                } catch (_: Exception) {}
                false
            }
        }
    }

    suspend fun searchLyricsOnline(title: String, artist: String): List<LyricsResponse> {
        if (!com.music.myusiq.utils.OfflineGate.networkAllowed()) return emptyList()
        return coroutineScope {
            val results = mutableListOf<LyricsResponse>()
            
            // 1. LRCLIB Search
            val lrclibDeferred = async(Dispatchers.IO) {
                val lrclibResults = mutableListOf<LyricsResponse>()
                try {
                    val query = URLEncoder.encode("$artist $title", "UTF-8")
                    val url = URL("https://lrclib.net/api/search?q=$query")
                    val connection = url.openConnection() as HttpURLConnection
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 4000
                    connection.readTimeout = 4000

                    if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                        val response = connection.inputStream.bufferedReader().use { it.readText() }
                        val jsonArray = JSONArray(response)
                        for (i in 0 until jsonArray.length()) {
                            val obj = jsonArray.getJSONObject(i)
                            val synced = obj.optString("syncedLyrics")
                            val plain = obj.optString("plainLyrics")
                            val content = synced.ifBlank { plain }
                            if (content.isNotBlank()) {
                                lrclibResults.add(
                                    LyricsResponse(
                                        lyricContent = content,
                                        suggestedTitle = obj.optString("trackName").ifBlank { title },
                                        suggestedArtist = obj.optString("artistName").ifBlank { artist },
                                        suggestedAlbum = obj.optString("albumName"),
                                        confidenceScore = 1.0f,
                                    )
                                )
                            }
                        }
                    }
                    connection.disconnect()
                } catch (e: Exception) {
                    Log.e("LyricsUseCase", "Error searching LRCLIB", e)
                }
                lrclibResults
            }

            // 2. Lyrist Search API
            val lyristDeferred = async(Dispatchers.IO) {
                val lyristResults = mutableListOf<LyricsResponse>()
                try {
                    val encodedTitle = URLEncoder.encode(title, "UTF-8")
                    val encodedArtist = URLEncoder.encode(artist, "UTF-8")
                    val url = URL("https://lyrist.vercel.app/api/$encodedTitle/$encodedArtist")
                    val connection = url.openConnection() as HttpURLConnection
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 4000
                    connection.readTimeout = 4000

                    if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                        val response = connection.inputStream.bufferedReader().use { it.readText() }
                        val obj = JSONObject(response)
                        val lyrics = obj.optString("lyrics")
                        if (lyrics.isNotBlank()) {
                            lyristResults.add(
                                LyricsResponse(
                                    lyricContent = lyrics,
                                    suggestedTitle = obj.optString("title").ifBlank { title },
                                    suggestedArtist = obj.optString("artist").ifBlank { artist },
                                    suggestedAlbum = obj.optString("album"),
                                    artworkUrl = obj.optString("image").takeIf { it.isNotBlank() },
                                    confidenceScore = 0.9f,
                                )
                            )
                        }
                    }
                    connection.disconnect()
                } catch (e: Exception) {
                    Log.e("LyricsUseCase", "Error searching Lyrist", e)
                }
                lyristResults
            }

            // ChartLyrics was removed: it is plain HTTP, which Android 9+
            // blocks by default, so it only ever produced a silent miss (R14).

            val res1 = lrclibDeferred.await()
            val res2 = lyristDeferred.await()

            results.addAll(res1)
            results.addAll(res2)

            results.distinctBy { it.lyricContent?.take(50) ?: it.suggestedTitle }
        }
    }

    suspend fun fetchLyricsOnline(title: String, artist: String): LyricsResponse? {
        if (!com.music.myusiq.utils.OfflineGate.networkAllowed()) return null
        val fetchedSynced = lrcFetcher.fetchSyncedLyrics(artist, title)
        if (!fetchedSynced.isNullOrBlank()) {
            return LyricsResponse(
                lyricContent = fetchedSynced,
                suggestedTitle = title,
                suggestedArtist = artist,
                suggestedAlbum = "",
                confidenceScore = 1.0f,
            )
        }
        val search = searchLyricsOnline(title, artist)
        return search.firstOrNull()
    }
}
