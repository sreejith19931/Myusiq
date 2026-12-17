package com.music.myusiq.utils

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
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
import com.music.myusiq.utils.backup.BackupPlaylist
import com.music.myusiq.utils.backup.BackupPlaylistTrack
import com.music.myusiq.utils.backup.BackupPref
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
    )

    private const val PREFS_APP = "app_prefs"
    private const val PREFS_FOLDERS = "music_player_folders"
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
    ): Boolean = withContext(Dispatchers.IO) {
        writeVerified(context, outputStream, password, onProgress, shouldContinue) is ExportResult.Success
    }

    /** Writes a backup to a document the user picked, and says why if it fails. */
    suspend fun exportToUri(
        context: Context,
        uri: Uri,
        onProgress: ((Float) -> Unit)? = null,
        shouldContinue: () -> Boolean = { true },
        password: String? = null,
    ): ExportResult = withContext(Dispatchers.IO) {
        try {
            val stream = context.contentResolver.openOutputStream(uri)
                ?: return@withContext ExportResult.Failed("Cannot open the chosen file for writing")
            stream.use { writeVerified(context, it, password, onProgress, shouldContinue) }
        } catch (e: SecurityException) {
            Log.e(TAG, "No permission to write the backup to $uri", e)
            ExportResult.Failed("No permission to write the chosen file")
        } catch (e: Exception) {
            Log.e(TAG, "Could not open the backup target $uri", e)
            ExportResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun writeVerified(
        context: Context,
        outputStream: OutputStream,
        password: String?,
        onProgress: ((Float) -> Unit)?,
        shouldContinue: () -> Boolean,
    ): ExportResult {
        val cacheFile = File(context.cacheDir, EXPORT_CACHE_NAME)
        return try {
            val json = BackupCodec.encode(collect(context.applicationContext))
            val plain = json.toByteArray(Charsets.UTF_8)
            val body = if (password.isNullOrEmpty()) plain else BackupCrypto.encrypt(plain, password)
            cacheFile.writeBytes(body)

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
            onProgress?.invoke(0f)
            var copied = 0L
            cacheFile.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    if (!shouldContinue()) return ExportResult.Cancelled
                    val read = input.read(buffer)
                    if (read < 0) break
                    outputStream.write(buffer, 0, read)
                    copied += read
                    onProgress?.invoke((copied.toFloat() / total).coerceIn(0f, 1f))
                }
            }
            outputStream.flush()
            if (copied != total) {
                Log.e(TAG, "Backup copy stopped at $copied of $total bytes")
                return ExportResult.Failed("The backup file is incomplete")
            }
            onProgress?.invoke(1f)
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

    private suspend fun collect(context: Context): BackupPayload {
        val db = DatabaseProvider.getDatabase(context)
        val playlistDao = db.playlistDao()

        val crossRefs = playlistDao.getAllCrossRefsSync().groupBy { it.playlistId }
        val favorites = playlistDao.getFavoriteTracksSync()
        val historyRows = db.songHistoryDao().getAllHistorySync()
        val moodRows = db.moodDao().getAllMoodProfiles()
        val libraryTracks = playlistDao.getAllLibraryTracksSync().associateBy { it.id }

        // A playlist row, favourite, history entry or mood profile used to
        // carry only the MediaStore id, which changes on a new phone. One
        // MediaStore query finds the stable file path for every referenced id.
        val referencedIds = (crossRefs.values.flatten().map { it.trackId } +
            favorites.map { it.id } +
            historyRows.map { it.songId } +
            moodRows.map { it.trackId }).toSet()
        val pathById = PlaylistTrackResolver.mediaStorePathsById(context, referencedIds)

        val playlists = playlistDao.getAllPlaylistsWithTracksSync().map { pwt ->
            BackupPlaylist(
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
        }

        return BackupPayload(
            formatVersion = BackupPayload.FORMAT_VERSION,
            appVersion = appVersion(context),
            createdAt = System.currentTimeMillis(),
            playlists = playlists,
            tracks = favorites.map { track -> BackupMapper.track(track, pathById[track.id]) },
            history = historyRows.map { entry -> BackupMapper.history(entry, pathById[entry.songId]) },
            overrides = db.songDao().getAllOverrides().map(BackupMapper::override),
            lyrics = db.songDao().getAllLyricsOverridesSync().map(BackupMapper::lyrics),
            smartPlaylists = db.customSmartPlaylistDao().getAllSync().map(BackupMapper::smartPlaylist),
            moodProfiles = moodRows.map { profile -> BackupMapper.moodProfile(profile, pathById[profile.trackId]) },
            playlistProfiles = db.moodDao().getAllPlaylistProfiles().map(BackupMapper::playlistProfile),
            // An explicit allowlist: legacy scrobble keys still sitting in
            // app_prefs can never reach the plain JSON file (R4).
            prefs = BackupPrefPolicy.exportable(readPrefs(context, PREFS_APP)),
            folders = readPrefs(context, PREFS_FOLDERS),
        )
    }

    // --------------------------------------------------------------- preview

    /**
     * Reads a backup far enough to show what it holds, without writing
     * anything. Null when the file is not a readable backup.
     */
    suspend fun inspectBackup(context: Context, uri: Uri, password: String? = null): Preview? = withContext(Dispatchers.IO) {
        try {
            val size = querySize(context, uri)
            val stream = context.contentResolver.openInputStream(uri) ?: return@withContext null
            val bytes = stream.use { BackupLimits.readAll(it, total = size) }
            val text = readText(bytes, password) ?: return@withContext null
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
            )
        } catch (e: WrongPasswordException) {
            null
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
            val bytes = inputStream.use {
                BackupLimits.readAll(it, total = total, onProgress = onProgress, shouldContinue = shouldContinue)
            }
            if (bytes.isEmpty()) return@withContext RestoreResult.NotABackup

            val text = readText(bytes, password) ?: return@withContext when {
                BackupCrypto.isEncrypted(bytes) -> RestoreResult.PasswordRequired
                else -> RestoreResult.NotABackup
            }

            val payload = BackupCodec.decode(text)
            apply(context.applicationContext, payload, mode, shouldContinue)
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

    /** True when the picked document carries the encrypted-backup header. */
    suspend fun isEncryptedBackup(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val head = ByteArray(16)
                var read = 0
                while (read < head.size) {
                    val n = stream.read(head, read, head.size - read)
                    if (n < 0) break
                    read += n
                }
                read >= head.size && BackupCrypto.isEncrypted(head)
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
        onProgress: ((Float) -> Unit)? = null,
        shouldContinue: () -> Boolean = { true },
        password: String? = null,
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
        if (!hasPassword) return String(bytes, Charsets.UTF_8)

        // A password was given but the file has no tag: either an encrypted
        // file from 1.8.2 or older, or a plain file.
        return try {
            String(BackupCrypto.decryptLegacy(bytes, password!!), Charsets.UTF_8)
        } catch (e: WrongPasswordException) {
            // A plain file starts with '{'. Anything else was meant to be
            // encrypted, so the password is wrong: say that, not "not a backup".
            val text = String(bytes, Charsets.UTF_8)
            if (text.trimStart().startsWith("{")) text else throw e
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
    ): RestoreResult {
        val db = DatabaseProvider.getDatabase(context)
        val playlistDao = db.playlistDao()
        val songDao = db.songDao()
        val historyDao = db.songHistoryDao()
        val smartDao = db.customSmartPlaylistDao()
        val moodDao = db.moodDao()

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

        val (favorites, favoriteCounts) = BackupRestorePlanner.resolveFavorites(
            payload.tracks.orEmpty().filterNotNull(), idsByPath, normalize,
        )
        val (history, historyCounts) = BackupRestorePlanner.resolveHistory(
            payload.history.orEmpty().filterNotNull(), idsByPath, normalize,
        )
        val (moodProfiles, moodCounts) = BackupRestorePlanner.resolveMoodProfiles(
            payload.moodProfiles.orEmpty().filterNotNull(), idsByPath, normalize,
        )

        var playlistCount = 0
        var historyAdded = 0
        var trackCounts = favoriteCounts + historyCounts + moodCounts

        try {
            db.withTransaction {
                if (mode == RestoreMode.REPLACE) {
                    playlistDao.deleteAllCrossRefs()
                    playlistDao.deleteAllPlaylists()
                    playlistDao.clearAllFavorites()
                    historyDao.deleteAllHistory()
                    songDao.deleteAllOverrides()
                    songDao.deleteAllLyricsOverrides()
                    smartDao.deleteAll()
                    moodDao.clearMoodProfiles()
                    moodDao.clearPlaylistProfiles()
                } else {
                    val existingNames = smartDao.getAllSync().map { it.name.lowercase() }.toMutableSet()
                    smart.forEach { entry ->
                        if (!existingNames.add(entry.name.lowercase())) return@forEach
                        smartDao.insert(entry.copy(id = 0))
                    }
                }

                if (favorites.isNotEmpty()) playlistDao.insertLibraryTracks(favorites)

                // Only the favorite flag matters here; a scan owns the other columns.
                // The flag is set on the resolved row: a scan may already hold
                // the same id with isFavorite = 0 and insertLibraryTracks ignores it.
                favorites.filter { it.isFavorite }.forEach { track ->
                    playlistDao.updateFavoriteStatus(track.id, true)
                }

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
                if (overrides.isNotEmpty()) songDao.insertSongOverrides(overrides)
                if (lyrics.isNotEmpty()) songDao.insertLyricsOverrides(lyrics)

                if (mode == RestoreMode.REPLACE && smart.isNotEmpty()) {
                    smart.forEach { smartDao.insert(it.copy(id = 0)) }
                }

                // Mood profiles belong to a track, so they merge safely. Writing
                // them only on REPLACE left every merged track unclassified and
                // the mood mixes empty.
                moodProfiles.forEach { moodDao.upsertMoodProfile(it) }
                payload.playlistProfiles.orEmpty().filterNotNull().mapNotNull(BackupMapper::playlistProfile)
                    .forEach { moodDao.upsertPlaylistProfile(it) }

                payload.playlists.orEmpty().filterNotNull().forEach { entry ->
                    val name = entry.name?.takeIf { it.isNotBlank() } ?: return@forEach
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
                        rawTracks, idsByPath, normalize,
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
                    if (refs.isNotEmpty() || rawTracks.isEmpty()) playlistCount++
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

        var missingFolders = 0
        if (mode == RestoreMode.REPLACE) {
            // Only allowlisted, non-secret app_prefs go back in: an old backup
            // can no longer re-inject legacy scrobble keys into app_prefs.
            applyPrefs(context, PREFS_APP, BackupPrefPolicy.restoreable(payload.prefs.orEmpty()))
            applyPrefs(context, PREFS_FOLDERS, BackupPrefPolicy.sanitizeFolders(payload.folders.orEmpty()))
            missingFolders = countUnreadableFolders(context)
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
        val persisted = context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri.toString() }
            .toSet()
        return countUnreadable(uris) { raw ->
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

    private fun applyPrefs(context: Context, name: String, entries: List<BackupPref>) {
        if (entries.isEmpty()) return
        val prefs: SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val editor = prefs.edit()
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
