package com.music.myusiq.utils

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.music.myusiq.utils.AppLog as Log
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import com.music.myusiq.DatabaseProvider
import com.music.myusiq.domain.models.Playlist
import com.music.myusiq.domain.models.PlaylistTrackCrossRef
import com.music.myusiq.utils.backup.BackupCodec
import com.music.myusiq.utils.backup.BackupCrypto
import com.music.myusiq.utils.backup.BackupLimits
import com.music.myusiq.utils.backup.BackupMapper
import com.music.myusiq.utils.backup.BackupPayload
import com.music.myusiq.utils.backup.BackupPrefPolicy
import com.music.myusiq.utils.backup.BackupRestorePlanner
import com.music.myusiq.utils.backup.BackupSections
import com.music.myusiq.utils.backup.BackupPlaylist
import com.music.myusiq.utils.backup.BackupPlaylistTrack
import com.music.myusiq.utils.backup.BackupPref
import com.music.myusiq.utils.backup.BackupResumePosition
import com.music.myusiq.utils.backup.NotABackupException
import com.music.myusiq.utils.backup.WrongPasswordException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Reads and writes Myusiq backup files.
 *
 * A backup holds every piece of user data the app keeps: playlists and their
 * manual order, favorites, play history, tag edits, custom lyrics, smart
 * playlists, mood profiles and the app preferences (EQ, playback, folders).
 */
object BackupManager {

    private const val TAG = "BackupManager"

    /** REPLACE clears the current user data first; MERGE adds to it. */
    enum class RestoreMode { REPLACE, MERGE }

    sealed interface ExportResult {
        data object Success : ExportResult

        /** The user pressed Cancel; the target file must be treated as junk. */
        data object Cancelled : ExportResult

        data class Failed(val message: String) : ExportResult
    }

    sealed interface RestoreResult {
        data class Success(
            val playlists: Int,
            val favorites: Int,
            val historyEntries: Int,
            val mode: RestoreMode,
            /**
             * Folders from the backup that cannot be read on this device. A
             * restored library is empty when its folders do not resolve, so
             * the caller must tell the user.
             */
            val missingFolders: Int = 0,
            /**
             * Tracks restored and dropped while ids were resolved: playlist
             * rows, favourites, history entries and mood profiles together.
             * Shown so a restore never claims success for missing tracks.
             */
            val resolvedTracks: Int = 0,
            val skippedTracks: Int = 0,
        ) : RestoreResult

        /** The file is encrypted and no password was given. */
        data object PasswordRequired : RestoreResult

        /** The password did not open the file. */
        data object WrongPassword : RestoreResult

        /** The file is not a Myusiq backup. */
        data object NotABackup : RestoreResult

        /** The user pressed Cancel while the file was read or applied. */
        data object Cancelled : RestoreResult

        data class Failed(val message: String) : RestoreResult
    }

    /** What the restore dialog shows before anything is written. */
    data class Preview(
        val createdAt: Long,
        val appVersion: String,
        val formatVersion: Int,
        val playlists: Int,
        val playlistTracks: Int,
        val favorites: Int,
        val edits: Int,
        val historyEntries: Int,
        val folders: Int,
        /** Lyric overrides stored in the backup. */
        val lyricOverrides: Int = 0,
        /** Folders in the file that this device cannot open. */
        val unreadableFolders: Int = 0,
        /** True when the file is locked and needs its password first. */
        val passwordRequired: Boolean = false,
    )

    /** A locked file: nothing can be read until the password is given. */
    fun lockedPreview(): Preview = Preview(
        createdAt = 0L,
        appVersion = "",
        formatVersion = 0,
        playlists = 0,
        playlistTracks = 0,
        favorites = 0,
        edits = 0,
        historyEntries = 0,
        folders = 0,
        passwordRequired = true,
    )

    private const val PREFS_APP = "app_prefs"
    private const val PREFS_FOLDERS = "music_player_folders"
    private const val PREFS_EQ = "music_player_equalizer_settings"
    private const val STRING_SET_SEPARATOR = "\n"

    /** Key in [PREFS_FOLDERS] that holds the tree URIs the user picked. */
    private const val KEY_ALLOWED_FOLDER_URIS = "scannable_folder_uris"

    /** The verified copy written before the user's file is touched. */
    private const val EXPORT_CACHE_NAME = "backup-export.json"

    // ---------------------------------------------------------------- export

    /**
     * Writes a backup into the given stream.
     *
     * Kept for callers that already hold a stream. The body is encoded to a
     * cache file, checked, and only then copied, so a full disk or a revoked
     * URI never leaves a half-written file that looks like a backup.
     */
    suspend fun exportBackup(
        context: Context,
        outputStream: OutputStream,
        password: String? = null,
        onProgress: ((Float) -> Unit)? = null,
        shouldContinue: () -> Boolean = { true },
        sections: BackupSections = BackupSections.ALL,
    ): Boolean = withContext(Dispatchers.IO) {
        writeVerified(context, outputStream, password, onProgress, shouldContinue, sections) is ExportResult.Success
    }

    /**
     * Writes a backup to a document the user picked, and says why if it fails.
     *
     * A file that is not a finished backup is deleted here, whether the user
     * cancelled, the disk filled up or the URI was revoked. A half file that
     * looks like a backup is only discovered on restore day.
     */
    suspend fun exportToUri(
        context: Context,
        uri: Uri,
        password: String? = null,
        onProgress: ((Float) -> Unit)? = null,
        shouldContinue: () -> Boolean = { true },
        sections: BackupSections = BackupSections.ALL,
        updateManualTimestamp: Boolean = true,
    ): ExportResult = withContext(Dispatchers.IO) {
        if (sections.isEmpty) return@withContext ExportResult.Failed("No backup section is selected")
        val result = try {
            val stream = context.contentResolver.openOutputStream(uri, "wt")
            if (stream == null) {
                ExportResult.Failed("Cannot open the chosen file for writing")
            } else {
                stream.use {
                    writeVerified(context, it, password, onProgress, shouldContinue, sections, updateManualTimestamp)
                }
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "No permission to write the backup to $uri", e)
            ExportResult.Failed("No permission to write the chosen file")
        } catch (e: Exception) {
            Log.e(TAG, "Could not open the backup target $uri", e)
            ExportResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        if (ExportCleanup.shouldDelete(result)) deleteDocument(context, uri)
        result
    }

    /**
     * Removes a document the export did not finish. Delete is tried first, then
     * the document API, and as a last resort the file is emptied, so nothing
     * that looks like a backup is left behind.
     */
    internal fun deleteDocument(context: Context, uri: Uri): Boolean {
        try {
            if (context.contentResolver.delete(uri, null, null) > 0) return true
        } catch (e: Exception) {
            Log.w(TAG, "Could not delete $uri", e)
        }
        try {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
            return true
        } catch (e: Exception) {
            Log.w(TAG, "Could not delete the document $uri", e)
        }
        return try {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.flush() }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Could not empty $uri", e)
            false
        }
    }

    private suspend fun writeVerified(
        context: Context,
        outputStream: OutputStream,
        password: String?,
        onProgress: ((Float) -> Unit)?,
        shouldContinue: () -> Boolean,
        sections: BackupSections = BackupSections.ALL,
        updateManualTimestamp: Boolean = true,
    ): ExportResult {
        val cacheFile = File(context.cacheDir, EXPORT_CACHE_NAME)
        return try {
            onProgress?.invoke(0f)
            // The bar starts at the first playlist instead of sitting at zero
            // until the whole payload has been read.
            val payload = collect(context.applicationContext, sections) { fraction ->
                onProgress?.invoke(ExportProgress.collect(fraction))
            }
            val json = BackupCodec.encode(payload)
            val plain = json.toByteArray(Charsets.UTF_8)
            val body = if (password.isNullOrEmpty()) plain else BackupCrypto.encrypt(plain, password)
            cacheFile.writeBytes(body)
            onProgress?.invoke(ExportProgress.collect(1f))

            // Verify the cache before the user's file is touched.
            if (cacheFile.length() != body.size.toLong()) {
                Log.e(TAG, "Backup cache holds ${cacheFile.length()} of ${body.size} bytes")
                return ExportResult.Failed("The backup could not be written in full")
            }
            if (password.isNullOrEmpty()) {
                val check = readText(cacheFile.readBytes(), null)
                    ?: return ExportResult.Failed("The backup could not be read back")
                BackupCodec.decode(check)
            }

            val total = body.size.toLong().coerceAtLeast(1L)
            var copied = 0L
            cacheFile.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    if (!shouldContinue()) return ExportResult.Cancelled
                    val read = input.read(buffer)
                    if (read < 0) break
                    outputStream.write(buffer, 0, read)
                    copied += read
                    onProgress?.invoke(ExportProgress.copy(copied.toFloat() / total))
                }
            }
            outputStream.flush()
            if (copied != total) {
                Log.e(TAG, "Backup copy stopped at $copied of $total bytes")
                return ExportResult.Failed("The backup file is incomplete")
            }
            onProgress?.invoke(1f)
            // The manual export time is kept for the Settings summary. A
            // scheduled run passes false so it is not shown as a manual backup.
            if (updateManualTimestamp) {
                runCatching {
                    MyusiqPrefs.setLastBackupAt(context.applicationContext, System.currentTimeMillis())
                }
            }
            ExportResult.Success
        } catch (e: BackupLimits.CancelledException) {
            ExportResult.Cancelled
        } catch (e: Exception) {
            Log.e(TAG, "Backup export failed", e)
            ExportResult.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            runCatching { if (cacheFile.exists()) cacheFile.delete() }
        }
    }

    private suspend fun collect(
        context: Context,
        sections: BackupSections = BackupSections.ALL,
        onProgress: (Float) -> Unit = {},
    ): BackupPayload {
        val db = DatabaseProvider.getDatabase(context)
        val playlistDao = db.playlistDao()
        val resumePositions = runCatching {
            com.music.myusiq.service.PlaybackPersistence(context.applicationContext).getResumePositions()
        }.getOrDefault(emptyMap())

        val crossRefs = playlistDao.getAllCrossRefsSync().groupBy { it.playlistId }
        val favoriteRows = playlistDao.getFavoriteTracksSync()
        val libraryTracks = playlistDao.getAllLibraryTracksSync().associateBy { it.id }
        val historyRows = db.songHistoryDao().getAllHistorySync()
        val moodRows = db.moodDao().getAllMoodProfiles()

        // Every row that points at a track stores a path too, so favorites,
        // playlists, history and mood follow the file when MediaStore ids change.
        val referencedIds = (crossRefs.values.flatten().map { it.trackId } +
            favoriteRows.map { it.id } +
            historyRows.map { it.songId } +
            moodRows.map { it.trackId }).toSet()
        var pathById = PlaylistTrackResolver.mediaStorePathsById(context, referencedIds)
        // Hash ids from folder-walk/SAF tracks have no MediaStore row even
        // though the hash is numeric. Scan the local library for every id that
        // still has no path so their paths enter the backup too.
        val missingIds = idsMissingPath(referencedIds, pathById)
        if (missingIds.isNotEmpty()) {
            try {
                val scanned = com.music.myusiq.data.platform.AndroidMusicScanner(context.applicationContext)
                    .scanAllSongs(deep = true)
                scanned.forEach { song ->
                    val key = song.id.toString()
                    if (key in missingIds && song.path.isNotBlank()) {
                        pathById = pathById + (key to song.path)
                    }
                }
            } catch (_: Exception) {}
        }

        val playlistRows = playlistDao.getAllPlaylistsWithTracksSync()
        val playlistTotal = playlistRows.size.coerceAtLeast(1)
        val playlists = playlistRows.mapIndexed { index, pwt ->
            val built = BackupPlaylist(
                name = pwt.playlist.name,
                createdAt = pwt.playlist.createdAt,
                tracks = crossRefs[pwt.playlist.id]
                    .orEmpty()
                    .sortedBy { it.position }
                    .map { ref ->
                        val track = libraryTracks[ref.trackId]
                        BackupPlaylistTrack(
                            trackId = ref.trackId,
                            path = pathById[ref.trackId],
                            position = ref.position,
                            title = track?.title,
                            artist = track?.artist,
                        )
                    },
            )
            // One step for each playlist: the bar moves from the start.
            onProgress((index + 1).toFloat() / playlistTotal)
            built
        }

        return BackupPayload(
            formatVersion = BackupPayload.FORMAT_VERSION,
            appVersion = appVersion(context),
            createdAt = System.currentTimeMillis(),
            playlists = if (sections.playlists) playlists else emptyList(),
            tracks = if (sections.favorites) favoriteRows.map { BackupMapper.track(it, pathById[it.id]) } else emptyList(),
            history = if (sections.history) historyRows.map { BackupMapper.history(it, pathById[it.songId]) } else emptyList(),
            overrides = if (sections.edits) db.songDao().getAllOverrides().map(BackupMapper::override) else emptyList(),
            lyrics = if (sections.lyrics) db.songDao().getAllLyricsOverridesSync().map(BackupMapper::lyrics) else emptyList(),
            smartPlaylists = if (sections.playlists) db.customSmartPlaylistDao().getAllSync().map(BackupMapper::smartPlaylist) else emptyList(),
            moodProfiles = if (sections.history) moodRows.map { BackupMapper.moodProfile(it, pathById[it.trackId]) } else emptyList(),
            playlistProfiles = if (sections.playlists) db.moodDao().getAllPlaylistProfiles().map(BackupMapper::playlistProfile) else emptyList(),
            // An explicit allowlist: legacy scrobble keys still sitting in
            // app_prefs can never reach the plain JSON file (R4).
            prefs = if (sections.settings) BackupPrefPolicy.exportable(readPrefs(context, PREFS_APP)) else emptyList(),
            folders = if (sections.settings) readPrefs(context, PREFS_FOLDERS) else emptyList(),
            eqPrefs = if (sections.settings) BackupPrefPolicy.exportableEq(readPrefs(context, PREFS_EQ)) else emptyList(),
            ratings = if (sections.favorites) db.trackRatingDao().getAllSync().map(BackupMapper::rating) else emptyList(),
            bookmarks = if (sections.history) db.trackBookmarkDao().getAllSync().map(BackupMapper::bookmark) else emptyList(),
            resumePositions = if (sections.history) resumePositions.map { (path, ms) ->
                BackupResumePosition(path = path, positionMs = ms)
            } else emptyList(),
            sections = sections.encode(),
        )
    }

    /** Ids whose path still has to be looked up (blank or missing from MediaStore). */
    internal fun idsMissingPath(
        referencedIds: Collection<String>,
        pathById: Map<String, String>,
    ): Set<String> = referencedIds.filter { pathById[it].isNullOrBlank() }.toSet()

    // --------------------------------------------------------------- preview

    /**
     * Reads a backup far enough to show what it holds, without writing
     * anything. Null when the file is not a readable backup.
     */
    suspend fun inspectBackup(
        context: Context,
        uri: Uri,
        password: String? = null,
    ): Preview? = withContext(Dispatchers.IO) {
        try {
            val size = querySize(context, uri)
            val stream = context.contentResolver.openInputStream(uri) ?: return@withContext null
            val bytes = stream.use { BackupLimits.readAll(it, total = size) }
            val text = readText(bytes, password)
            if (text == null) {
                // Locked, not broken: the screen asks for the password next.
                val locked = BackupCrypto.isEncrypted(bytes) || BackupCrypto.looksLegacyEncrypted(bytes)
                return@withContext if (locked) lockedPreview() else null
            }
            val payload = BackupCodec.decode(text)
            Preview(
                createdAt = payload.createdAt,
                appVersion = payload.appVersion.orEmpty(),
                formatVersion = payload.formatVersion,
                playlists = payload.playlists.orEmpty().filterNotNull().size,
                playlistTracks = payload.playlists.orEmpty().filterNotNull()
                    .sumOf { it.tracks.orEmpty().filterNotNull().size },
                favorites = payload.tracks.orEmpty().filterNotNull().count { it.isFavorite },
                edits = payload.overrides.orEmpty().filterNotNull().size,
                historyEntries = payload.history.orEmpty().filterNotNull().size,
                folders = payload.folders.orEmpty().filterNotNull().size,
                lyricOverrides = payload.lyrics.orEmpty().filterNotNull().size,
                // Shown before a replace wipes the library, so the user knows
                // why the restored library may scan empty on this phone.
                unreadableFolders = countUnreadable(folderUris(payload), canReadFolders(context)),
            )
        } catch (e: WrongPasswordException) {
            lockedPreview()
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the backup preview", e)
            null
        }
    }

    // --------------------------------------------------------------- restore

    /**
     * Restores a backup from a stream.
     *
     * [total] is the size the picker reported, used only for the progress bar.
     */
    suspend fun restoreBackup(
        context: Context,
        inputStream: InputStream,
        password: String? = null,
        mode: RestoreMode = RestoreMode.REPLACE,
        total: Long? = null,
        onProgress: ((Float) -> Unit)? = null,
        shouldContinue: () -> Boolean = { true },
    ): RestoreResult = withContext(Dispatchers.IO) {
        try {
            // Reading the file and writing the database are two phases, so the
            // bar cannot jump to 100% and then wait on the write.
            val bytes = inputStream.use {
                BackupLimits.readAll(
                    it,
                    total = total,
                    onProgress = { fraction -> onProgress?.invoke(RestoreProgress.read(fraction)) },
                    shouldContinue = shouldContinue,
                )
            }
            if (bytes.isEmpty()) return@withContext RestoreResult.NotABackup

            val text = readText(bytes, password) ?: return@withContext when {
                BackupCrypto.isEncrypted(bytes) || BackupCrypto.looksLegacyEncrypted(bytes) ->
                    RestoreResult.PasswordRequired
                else -> RestoreResult.NotABackup
            }

            val payload = BackupCodec.decode(text)
            apply(context.applicationContext, payload, mode, shouldContinue, onProgress)
        } catch (e: WrongPasswordException) {
            RestoreResult.WrongPassword
        } catch (e: BackupLimits.TooLargeException) {
            RestoreResult.Failed(e.message ?: "The file is too large")
        } catch (e: BackupLimits.CancelledException) {
            RestoreResult.Cancelled
        } catch (e: NotABackupException) {
            RestoreResult.NotABackup
        } catch (e: Exception) {
            Log.e(TAG, "Restore failed before the database step", e)
            RestoreResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** True when the picked document looks encrypted (tagged or legacy binary). */
    suspend fun isEncryptedBackup(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val size = querySize(context, uri)
            context.contentResolver.openInputStream(uri)?.use { stream ->
                if (size != null && size <= BackupLimits.MAX_BYTES) {
                    val bytes = BackupLimits.readAll(stream, total = size)
                    BackupCrypto.isEncrypted(bytes) || BackupCrypto.looksLegacyEncrypted(bytes)
                } else {
                    val head = ByteArray(16)
                    var read = 0
                    while (read < head.size) {
                        val n = stream.read(head, read, head.size - read)
                        if (n < 0) break
                        read += n
                    }
                    read >= head.size && BackupCrypto.isEncrypted(head)
                }
            } ?: false
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the start of $uri", e)
            false
        }
    }

    /** Restores a backup from a document the user picked. */
    suspend fun restoreFromUri(
        context: Context,
        uri: Uri,
        mode: RestoreMode,
        password: String? = null,
        onProgress: ((Float) -> Unit)? = null,
        shouldContinue: () -> Boolean = { true },
    ): RestoreResult = withContext(Dispatchers.IO) {
        try {
            val size = querySize(context, uri)
            val stream = context.contentResolver.openInputStream(uri)
                ?: return@withContext RestoreResult.Failed("Cannot open the chosen file")
            stream.use {
                restoreBackup(
                    context,
                    it,
                    password = password,
                    mode = mode,
                    total = size,
                    onProgress = onProgress,
                    shouldContinue = shouldContinue,
                )
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "No permission to read $uri", e)
            RestoreResult.Failed("No permission to read the chosen file")
        } catch (e: Exception) {
            Log.e(TAG, "Could not open the backup $uri", e)
            RestoreResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** The document's size, when the provider reports one. */
    private fun querySize(context: Context, uri: Uri): Long? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0).takeIf { it > 0L } else null
        }
    } catch (e: Exception) {
        null
    }

    /** Returns the JSON body as text, or null when a password must be given. */
    internal fun readText(bytes: ByteArray, password: String?): String? {
        val hasPassword = !password.isNullOrEmpty()
        if (BackupCrypto.isEncrypted(bytes)) {
            if (!hasPassword) return null
            return String(BackupCrypto.decrypt(bytes, password!!), Charsets.UTF_8)
        }
        val text = String(bytes, Charsets.UTF_8)
        val looksJson = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("{")
        if (!hasPassword) {
            // Legacy encrypted files have no tag: show the password prompt
            // instead of reporting them as "not a backup".
            if (!looksJson && BackupCrypto.looksLegacyEncrypted(bytes)) return null
            return text
        }
        // A password was given but the file has no encryption tag. Plain JSON
        // is refused: the password-protected flow must not silently restore an
        // unencrypted file.
        if (looksJson) throw WrongPasswordException()
        return try {
            String(BackupCrypto.decryptLegacy(bytes, password!!), Charsets.UTF_8)
        } catch (e: WrongPasswordException) {
            throw e
        }
    }

    /**
     * Writes a backup payload into the database.
     *
     * Every database write runs inside ONE Room transaction: a failure in the
     * middle (full disk, killed process, bad row) rolls the whole restore back
     * and the user keeps the library they had. Preferences are written with
     * SharedPreferences, which Room cannot cover; they are applied only after
     * the database part has committed.
     */
    private suspend fun apply(
        context: Context,
        payload: BackupPayload,
        mode: RestoreMode,
        shouldContinue: () -> Boolean,
        onProgress: ((Float) -> Unit)? = null,
    ): RestoreResult {
        val db = DatabaseProvider.getDatabase(context)
        val playlistDao = db.playlistDao()
        val songDao = db.songDao()
        val historyDao = db.songHistoryDao()
        val smartDao = db.customSmartPlaylistDao()
        val moodDao = db.moodDao()
        val ratingDao = db.trackRatingDao()
        val bookmarkDao = db.trackBookmarkDao()

        // A hand-edited or older file can hold a null row inside a list. Drop
        // those rows instead of failing the whole restore on them.
        val overrides = payload.overrides.orEmpty().filterNotNull().mapNotNull(BackupMapper::override)
        val lyrics = payload.lyrics.orEmpty().filterNotNull().mapNotNull(BackupMapper::lyrics)
        val smart = payload.smartPlaylists.orEmpty().filterNotNull().mapNotNull(BackupMapper::smartPlaylist)

        // Playlist rows, favourites, history and mood profiles carry a path
        // now, so every id is resolved against this phone's MediaStore before
        // anything is written. The old phone's id is used only when the file
        // has no path (a backup from an older build).
        val idsByPath = PlaylistTrackResolver.mediaStoreIdsByPath(context)
        val normalize: (String) -> String = { path ->
            runCatching { PlatformUtils.normalizePath(path) }.getOrDefault(path)
        }
        fun normalizedKey(raw: String?): String? =
            raw?.takeIf { it.isNotBlank() }?.let { normalize(it).lowercase() }

        // Only the sections the file actually carries are cleared on REPLACE.
        val present = BackupSections.presentIn(payload)

        // A path hash is used only for files that exist in this phone's
        // scanned library. Scan deep once when any row carries a path that
        // MediaStore does not know, so folder-walk/SAF tracks still match.
        val pathKeys = ArrayList<String>()
        payload.tracks.orEmpty().filterNotNull().forEach { normalizedKey(it.path)?.let(pathKeys::add) }
        payload.history.orEmpty().filterNotNull().forEach { normalizedKey(it.path)?.let(pathKeys::add) }
        payload.moodProfiles.orEmpty().filterNotNull().forEach { normalizedKey(it.path)?.let(pathKeys::add) }
        payload.playlists.orEmpty().filterNotNull().forEach { playlist ->
            playlist.tracks.orEmpty().filterNotNull().forEach { normalizedKey(it.path)?.let(pathKeys::add) }
        }
        val existingPaths: Set<String> = if (pathKeys.all { it in idsByPath }) {
            idsByPath.keys
        } else {
            val scanned = idsByPath.keys.toMutableSet()
            runCatching {
                com.music.myusiq.data.platform.AndroidMusicScanner(context.applicationContext)
                    .scanAllSongs(deep = true)
                    .forEach { song -> normalizedKey(song.path)?.let(scanned::add) }
            }
            scanned
        }

        val (favorites, favoriteCounts) = BackupRestorePlanner.resolveFavorites(
            payload.tracks.orEmpty().filterNotNull(), idsByPath, normalize, existingPaths,
        )
        val (history, historyCounts) = BackupRestorePlanner.resolveHistory(
            payload.history.orEmpty().filterNotNull(), idsByPath, normalize, existingPaths,
        )
        val (moodProfiles, moodCounts) = BackupRestorePlanner.resolveMoodProfiles(
            payload.moodProfiles.orEmpty().filterNotNull(), idsByPath, normalize, existingPaths,
        )

        val ratings = payload.ratings.orEmpty().filterNotNull().mapNotNull(BackupMapper::rating)
        val bookmarks = payload.bookmarks.orEmpty().filterNotNull().mapNotNull(BackupMapper::bookmark)

        var playlistCount = 0
        var historyAdded = 0
        var trackCounts = favoriteCounts + historyCounts + moodCounts

        if (!shouldContinue()) return RestoreResult.Cancelled

        try {
            db.withTransaction {
                if (!shouldContinue()) throw BackupLimits.CancelledException()
                if (mode == RestoreMode.REPLACE) {
                    // Clear only the categories the backup actually contains:
                    // a playlists-only file must not wipe favourites or history.
                    if (present.playlists) {
                        playlistDao.deleteAllCrossRefs()
                        playlistDao.deleteAllPlaylists()
                        smartDao.deleteAll()
                        moodDao.clearPlaylistProfiles()
                    }
                    if (present.favorites) {
                        playlistDao.clearAllFavorites()
                        ratingDao.deleteAll()
                    }
                    if (present.history) {
                        historyDao.deleteAllHistory()
                        bookmarkDao.deleteAll()
                        moodDao.clearMoodProfiles()
                    }
                    if (present.edits) songDao.deleteAllOverrides()
                    if (present.lyrics) songDao.deleteAllLyricsOverrides()
                } else {
                    val existingNames = smartDao.getAllSync().map { it.name.lowercase() }.toMutableSet()
                    smart.forEach { entry ->
                        if (!existingNames.add(entry.name.lowercase())) return@forEach
                        smartDao.insert(entry.copy(id = 0))
                    }
                }
                if (!shouldContinue()) throw BackupLimits.CancelledException()

                if (favorites.isNotEmpty()) playlistDao.insertLibraryTracks(favorites)

                // Only the favorite flag matters here; a scan owns the other columns.
                // The flag is set on the resolved row: a scan may already hold
                // the same id with isFavorite = 0 and insertLibraryTracks ignores it.
                favorites.filter { it.isFavorite }.forEach { track ->
                    playlistDao.updateFavoriteStatus(track.id, true)
                }
                if (!shouldContinue()) throw BackupLimits.CancelledException()

                // Two merges used to double every play count, which then fed
                // the mixes and the "top artist" ranking. Same song at the same
                // moment is the same play.
                val toInsert = if (mode == RestoreMode.MERGE) {
                    val seen = historyDao.getAllHistorySync()
                        .map { historyKey(it.songId, it.timestamp) }
                        .toMutableSet()
                    history.filter { seen.add(historyKey(it.songId, it.timestamp)) }
                } else {
                    history
                }
                if (toInsert.isNotEmpty()) {
                    historyDao.insertHistory(toInsert.map { it.copy(id = 0) })
                    historyAdded = toInsert.size
                }
                if (!shouldContinue()) throw BackupLimits.CancelledException()
                if (overrides.isNotEmpty()) songDao.insertSongOverrides(overrides)
                if (lyrics.isNotEmpty()) songDao.insertLyricsOverrides(lyrics)

                if (mode == RestoreMode.REPLACE && smart.isNotEmpty()) {
                    smart.forEach { smartDao.insert(it.copy(id = 0)) }
                }
                if (!shouldContinue()) throw BackupLimits.CancelledException()

                if (ratings.isNotEmpty()) {
                    val toWrite = if (mode == RestoreMode.MERGE) {
                        BackupMapper.newerRatings(ratingDao.getAllSync(), ratings)
                    } else {
                        ratings
                    }
                    if (toWrite.isNotEmpty()) ratingDao.insertAll(toWrite)
                }

                if (bookmarks.isNotEmpty()) {
                    val toWrite = if (mode == RestoreMode.MERGE) {
                        BackupMapper.newBookmarks(bookmarkDao.getAllSync(), bookmarks)
                    } else {
                        bookmarks
                    }.map { it.copy(id = 0) }
                    if (toWrite.isNotEmpty()) bookmarkDao.insertAll(toWrite)
                }
                if (!shouldContinue()) throw BackupLimits.CancelledException()

                // Mood profiles belong to a track, so they merge safely. Writing
                // them only on REPLACE left every merged track unclassified and
                // the mood mixes empty.
                moodProfiles.forEach { moodDao.upsertMoodProfile(it) }
                payload.playlistProfiles.orEmpty().filterNotNull().mapNotNull(BackupMapper::playlistProfile)
                    .forEach { moodDao.upsertPlaylistProfile(it) }
                if (!shouldContinue()) throw BackupLimits.CancelledException()

                val playlistEntries = payload.playlists.orEmpty().filterNotNull()
                val playlistTotal = playlistEntries.size
                playlistEntries.forEachIndexed { index, entry ->
                    val name = entry.name?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
                    if (!shouldContinue()) throw BackupLimits.CancelledException()

                    // Merge appends to a playlist of the same name instead of
                    // creating a twin, so two merges do not leave two "Drive".
                    val existing = if (mode == RestoreMode.MERGE) {
                        playlistDao.getPlaylistByNameSync(name)
                    } else {
                        null
                    }
                    val targetId = existing?.id ?: playlistDao.createPlaylist(
                        Playlist(
                            id = 0,
                            name = name,
                            createdAt = entry.createdAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
                        ),
                    )
                    val rawTracks = entry.tracks.orEmpty().filterNotNull()
                    val (targets, playlistCounts) = BackupRestorePlanner.resolvePlaylistTracks(
                        rawTracks, idsByPath, normalize, existingPaths,
                    )
                    trackCounts += playlistCounts

                    // A song that is only in a playlist (not a favourite) has no
                    // library_tracks row on a new phone. Insert one first, or the
                    // Room relation inner-joins nothing and the playlist opens empty.
                    if (targets.isNotEmpty()) {
                        playlistDao.insertLibraryTracks(targets.map { it.track }.distinctBy { it.id })
                    }
                    val refs = targets.map { target ->
                        PlaylistTrackCrossRef(playlistId = targetId, trackId = target.trackId, position = target.position)
                    }
                    if (refs.isNotEmpty()) {
                        if (existing != null) {
                            // Positions in an existing playlist belong to it.
                            playlistDao.addTracksAtEnd(refs.map { it.copy(playlistId = targetId) })
                        } else {
                            playlistDao.insertPlaylistTrackCrossRefs(refs)
                        }
                    }
                    // A playlist that had tracks in the file but none resolved was
                    // not really restored, so it is not counted as a success.
                    if (refs.isNotEmpty() || rawTracks.isEmpty()) {
                        playlistCount++
                        onProgress?.invoke(RestoreProgress.write(index + 1, playlistTotal))
                    }
                }
            }
        } catch (e: BackupLimits.CancelledException) {
            // Room rolled the transaction back: the old library is intact.
            return RestoreResult.Cancelled
        } catch (e: Exception) {
            // Room rolled the transaction back: the old library is intact.
            Log.e(TAG, "Restore failed and was rolled back", e)
            return RestoreResult.Failed(e.message ?: e.javaClass.simpleName)
        }

        if (!shouldContinue()) return RestoreResult.Cancelled

        var missingFolders = 0
        if (mode == RestoreMode.REPLACE && present.settings) {
            // Only allowlisted, non-secret app_prefs go back in: an old backup
            // can no longer re-inject legacy scrobble keys into app_prefs.
            // All three stores are replaced so a clean restore drops old keys;
            // a backup without the settings section leaves them untouched.
            applyPrefs(
                context, PREFS_APP, BackupPrefPolicy.restoreable(payload.prefs.orEmpty()), replace = true,
            )
            applyPrefs(
                context, PREFS_FOLDERS, BackupPrefPolicy.sanitizeFolders(payload.folders.orEmpty()), replace = true,
            )
            applyPrefs(
                context, PREFS_EQ, BackupPrefPolicy.restoreableEq(payload.eqPrefs.orEmpty()), replace = true,
            )
            // The theme and typography live in DataStore, but a backup carries
            // their synchronous app_prefs cache. Copy the restored values into
            // DataStore so the next start does not overwrite them with old ones.
            runCatching {
                val prefs = MyusiqPrefs.get(context)
                val themeManager = com.music.myusiq.ui.ThemeSettingsManager(context.applicationContext)
                if (prefs.contains(MyusiqPrefs.KEY_CACHED_THEME_MODE)) {
                    themeManager.saveThemeMode(MyusiqPrefs.cachedThemeMode(context))
                }
                if (prefs.contains(MyusiqPrefs.KEY_CACHED_COLOR_STYLE)) {
                    themeManager.saveColorStyle(MyusiqPrefs.cachedColorStyle(context))
                }
                if (prefs.contains(MyusiqPrefs.KEY_CACHED_USE_CUSTOM_FONT)) {
                    themeManager.saveUseCustomFont(MyusiqPrefs.cachedUseCustomFont(context))
                }
            }
            // Let the running audio processors use the restored values now,
            // instead of waiting for the next app start.
            runCatching { com.music.myusiq.audio.ParametricEqStore.load(context.applicationContext) }
            runCatching { com.music.myusiq.audio.BalanceMonoStore.load(context.applicationContext) }
            missingFolders = countUnreadableFolders(context)
        }

        // Resume spots live in DataStore, so they are written after the
        // database commit. A REPLACE restore with no resume section (a backup
        // written before this version) leaves the current spots alone.
        val resume = payload.resumePositions
            ?.filterNotNull()
            ?.mapNotNull(BackupMapper::resumePosition)
            ?.toMap()
        if (resume != null && (mode == RestoreMode.REPLACE || resume.isNotEmpty())) {
            if (!shouldContinue()) return RestoreResult.Cancelled
            runCatching {
                val persistence = com.music.myusiq.service.PlaybackPersistence(context.applicationContext)
                if (mode == RestoreMode.REPLACE) {
                    if (present.history) {
                        persistence.replaceResumePositions(resume)
                    } else if (resume.isNotEmpty()) {
                        persistence.mergeResumePositions(resume)
                    }
                } else {
                    persistence.mergeResumePositions(resume)
                }
            }
        }

        return RestoreResult.Success(
            playlists = playlistCount,
            favorites = favorites.count { it.isFavorite },
            historyEntries = historyAdded,
            mode = mode,
            missingFolders = missingFolders,
            resolvedTracks = trackCounts.resolved,
            skippedTracks = trackCounts.skipped,
        )
    }

    private fun historyKey(songId: String, timestamp: Long): String = "$songId|$timestamp"

    // --------------------------------------------------------------- folders

    /** Folder URIs that the just-restored backup expects to scan. */
    private fun restoredFolderUris(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS_FOLDERS, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_ALLOWED_FOLDER_URIS, emptySet())
            .orEmpty()
            .filter { it.isNotBlank() }
            .toList()
    }

    /**
     * Counts restored folder URIs that cannot be read on this device.
     *
     * A tree permission is only valid on the device that granted it, so a
     * backup moved to a new phone restores URIs that resolve to nothing. The
     * library then scans empty, and the user needs to know why.
     */
    private fun countUnreadableFolders(context: Context): Int {
        val uris = restoredFolderUris(context)
        if (uris.isEmpty()) return 0
        return countUnreadable(uris, canReadFolders(context))
    }

    /** True when this device can read the folder URI right now. */
    private fun canReadFolders(context: Context): (String) -> Boolean {
        val persisted = context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri.toString() }
            .toSet()
        return { raw ->
            if (raw in persisted) {
                true
            } else {
                val uri = runCatching { Uri.parse(raw) }.getOrNull()
                uri != null && runCatching {
                    DocumentFile.fromTreeUri(context, uri)?.canRead() == true
                }.getOrDefault(false)
            }
        }
    }

    /** Folder URIs held in a backup payload, before anything is written. */
    internal fun folderUris(payload: BackupPayload): List<String> =
        payload.folders.orEmpty()
            .filterNotNull()
            .filter { it.key == KEY_ALLOWED_FOLDER_URIS && it.type == BackupPref.TYPE_STRING_SET }
            .flatMap { (it.value ?: "").split(STRING_SET_SEPARATOR) }
            .filter { it.isNotBlank() }

    /**
     * Folders from a previous phone that this one cannot open. Checked at start
     * when the library is empty, so an Android Auto Backup restore does not
     * leave the user with a blank app and no explanation.
     */
    fun restoredFoldersUnreadable(context: Context): Int =
        runCatching { countUnreadableFolders(context) }.getOrDefault(0)

    /** Pure part of the folder check, so it has a unit test. */
    internal fun countUnreadable(uris: Collection<String>, canRead: (String) -> Boolean): Int =
        uris.count { !canRead(it) }

    // ----------------------------------------------------------------- prefs

    private fun readPrefs(context: Context, name: String): List<BackupPref> {
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        return prefs.all.mapNotNull { (key, value) ->
            when (value) {
                is Boolean -> BackupPref(key, BackupPref.TYPE_BOOLEAN, value.toString())
                is Int -> BackupPref(key, BackupPref.TYPE_INT, value.toString())
                is Long -> BackupPref(key, BackupPref.TYPE_LONG, value.toString())
                is Float -> BackupPref(key, BackupPref.TYPE_FLOAT, value.toString())
                is String -> BackupPref(key, BackupPref.TYPE_STRING, value)
                is Set<*> -> BackupPref(
                    key,
                    BackupPref.TYPE_STRING_SET,
                    value.filterIsInstance<String>().joinToString(STRING_SET_SEPARATOR),
                )
                else -> null
            }
        }
    }

    private fun applyPrefs(
        context: Context,
        name: String,
        entries: List<BackupPref>,
        replace: Boolean = false,
    ) {
        val prefs: SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (replace) {
            val payloadKeys = entries.mapNotNull { it.key }.toSet()
            val protected = setOf("scrobble", "lastfm", "listenbrainz", "secret", "token", "api_key")
            prefs.all.keys.forEach { existing ->
                val lower = existing.lowercase()
                // last_backup_at is device-local (when this phone last backed up);
                // a REPLACE restore must not reset it to the backup's timestamp.
                val isProtected = existing == MyusiqPrefs.KEY_LAST_BACKUP_AT ||
                    BackupPrefPolicy.isSecretKey(existing) || protected.any { lower.contains(it) }
                if (!isProtected && existing !in payloadKeys) editor.remove(existing)
            }
        }
        entries.forEach { entry ->
            val key = entry.key?.takeIf { it.isNotBlank() } ?: return@forEach
            val value = entry.value ?: return@forEach
            try {
                when (entry.type) {
                    BackupPref.TYPE_BOOLEAN -> editor.putBoolean(key, value.toBooleanStrictOrNull() ?: return@forEach)
                    BackupPref.TYPE_INT -> editor.putInt(key, value.toIntOrNull() ?: return@forEach)
                    BackupPref.TYPE_LONG -> editor.putLong(key, value.toLongOrNull() ?: return@forEach)
                    BackupPref.TYPE_FLOAT -> editor.putFloat(key, value.toFloatOrNull() ?: return@forEach)
                    BackupPref.TYPE_STRING -> editor.putString(key, value)
                    BackupPref.TYPE_STRING_SET -> editor.putStringSet(
                        key,
                        value.split(STRING_SET_SEPARATOR).filter { it.isNotEmpty() }.toSet(),
                    )
                    else -> Unit
                }
            } catch (e: Exception) {
                // A key that changed type must not stop the rest of the restore.
                Log.w(TAG, "Skipped the preference $key of type ${entry.type}", e)
            }
        }
        editor.apply()
    }

    private fun appVersion(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    } catch (e: Exception) {
        ""
    }
}

/**
 * A failed or cancelled export leaves no document behind. Only a finished
 * backup may stay on disk.
 */
object ExportCleanup {
    fun shouldDelete(result: BackupManager.ExportResult): Boolean =
        result !is BackupManager.ExportResult.Success
}

/**
 * The export bar: most of the time goes to reading the playlists, the rest to
 * writing the file. The numbers are shares of one bar.
 */
object ExportProgress {
    const val COLLECT_SHARE = 0.60f

    fun collect(fraction: Float): Float =
        fraction.coerceIn(0f, 1f) * COLLECT_SHARE

    fun copy(fraction: Float): Float =
        COLLECT_SHARE + (1f - COLLECT_SHARE) * fraction.coerceIn(0f, 1f)
}

/**
 * The restore bar: a read phase, then a write phase. Without the split the bar
 * reached 100% while the database write was still running.
 */
object RestoreProgress {
    const val READ_SHARE = 0.35f

    fun read(fraction: Float): Float =
        fraction.coerceIn(0f, 1f) * READ_SHARE

    fun write(done: Int, total: Int): Float {
        if (total <= 0) return READ_SHARE
        val share = (done.toFloat() / total).coerceIn(0f, 1f)
        return READ_SHARE + (1f - READ_SHARE) * share
    }
}
