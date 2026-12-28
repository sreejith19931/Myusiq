package com.music.myusiq.utils

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.music.myusiq.utils.AppLog as Log
import com.music.myusiq.data.MusicRepository
import com.music.myusiq.domain.models.SongOverride
import org.json.JSONArray
import org.json.JSONObject
import androidx.room.withTransaction
import com.music.myusiq.DatabaseProvider
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

object MetadataBackupUtils {

    /** Writes through a same-folder temp file and never deletes the old file first. */
    private fun atomicWriteText(target: File, text: String) {
        try {
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, "${target.name}.tmp")
            temp.writeText(text)
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: Exception) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            Log.d("MetadataBackupUtils", "Atomic write failed for ${target.absolutePath}: ${e.message}")
        }
    }

    private const val OVERRIDES_FILE = "metadata_overrides_backup.json"
    private const val SNAPSHOTS_FILE = "pre_edit_snapshots.json"
    private const val HISTORY_FILE = "track_edit_history.json"

    /** App-private internal file: never written to or read from shared storage. */
    private fun privateFile(context: Context, name: String): File = File(context.filesDir, name)

    /**
     * Writes through the atomic temp-file swap. The body must be encrypted with
     * the Keystore-backed box; if that fails the write is skipped rather than
     * silently downgrading to plaintext (the current file stays intact).
     */
    private fun writePrivateText(target: File, plain: String) {
        val stored = KeystoreSecretBox.encrypt(plain)
        if (stored == null) {
            Log.w("MetadataBackupUtils", "Keystore unavailable; not writing ${target.name}")
            return
        }
        atomicWriteText(target, stored)
    }

    /** Reads an app-private file, decrypting when the body carries the `ke1:` box. */
    private fun readPrivateText(target: File): String? {
        if (try { !target.exists() || target.length() == 0L } catch (_: Exception) { true }) return null
        val raw = try {
            target.readText()
        } catch (e: Exception) {
            Log.d("MetadataBackupUtils", "Error reading ${target.name}: ${e.message}")
            return null
        }
        if (raw.isBlank()) return null
        if (!KeystoreSecretBox.isEncrypted(raw)) return raw
        return KeystoreSecretBox.decrypt(raw)
    }

    /**
     * One-way migration from the old app-specific external file, then removes
     * that old copy. Public Downloads/Documents/Music copies are never read:
     * a same-name file in shared storage is not trusted as app data.
     */
    private fun migrateLegacyAppFile(context: Context, name: String): File {
        val target = privateFile(context, name)
        try {
            if (target.exists() && target.length() > 0L) {
                deleteLegacyAppFile(context, name)
                return target
            }
            val legacyDir = try { context.getExternalFilesDir(null) } catch (_: Exception) { null }
                ?: return target
            val legacy = File(legacyDir, name)
            if (!legacy.exists() || legacy.length() == 0L) return target
            val raw = legacy.readText()
            val plain = if (KeystoreSecretBox.isEncrypted(raw)) KeystoreSecretBox.decrypt(raw) else raw
            if (!plain.isNullOrBlank()) {
                writePrivateText(target, plain)
                if (target.exists() && target.length() > 0L) {
                    try { legacy.delete() } catch (_: Exception) {}
                }
            }
        } catch (e: Exception) {
            Log.d("MetadataBackupUtils", "Legacy app file migration failed for $name: ${e.message}")
        }
        return target
    }

    @Synchronized
    fun saveOverrideToBackup(context: Context, override: SongOverride) {
        try {
            val appFile = privateFile(context, OVERRIDES_FILE)

            val existingList = loadOverridesFromBackup(context).toMutableList()
            existingList.removeAll { it.path == override.path }
            existingList.add(override)

            val jsonArray = JSONArray()
            existingList.forEach { item ->
                val obj = JSONObject().apply {
                    put("path", item.path)
                    put("title", item.title)
                    put("artist", item.artist)
                    put("album", item.album)
                    put("genre", item.genre)
                    put("year", item.year)
                    put("hasManualArtwork", item.hasManualArtwork)
                    put("albumArtist", item.albumArtist)
                    put("extraArtists", item.extraArtists)
                    put("extraGenres", item.extraGenres)
                    put("trackNumber", item.trackNumber)
                    put("discNumber", item.discNumber)
                    put("composer", item.composer)
                }
                jsonArray.put(obj)
            }

            val jsonString = jsonArray.toString()
            writePrivateText(appFile, jsonString)

            Log.d("MetadataBackupUtils", "Saved metadata override backup for ${override.path}")
        } catch (e: Exception) {
            Log.e("MetadataBackupUtils", "Error saving metadata backup", e)
        }
    }

    @Synchronized
    fun loadOverridesFromBackup(context: Context): List<SongOverride> {
        // Only the app-private copy (or its one-way migration source) is read.
        val appFile = migrateLegacyAppFile(context, OVERRIDES_FILE)
        val jsonText = readPrivateText(appFile) ?: return emptyList()

        return try {
            val jsonArray = JSONArray(jsonText)
            val list = mutableListOf<SongOverride>()

            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                list.add(
                    SongOverride(
                        path = obj.optString("path", ""),
                        title = obj.optString("title", ""),
                        artist = obj.optString("artist", ""),
                        album = obj.optString("album", ""),
                        genre = obj.optString("genre", ""),
                        year = obj.optString("year", ""),
                        hasManualArtwork = obj.optBoolean("hasManualArtwork", false),
                        albumArtist = obj.optString("albumArtist", ""),
                        extraArtists = obj.optString("extraArtists", ""),
                        extraGenres = obj.optString("extraGenres", ""),
                        trackNumber = obj.optInt("trackNumber", 0),
                        discNumber = obj.optInt("discNumber", 0),
                        composer = obj.optString("composer", ""),
                    )
                )
            }
            list
        } catch (e: Exception) {
            Log.e("MetadataBackupUtils", "Error loading metadata backup", e)
            emptyList()
        }
    }

    suspend fun restoreOverridesIfEmpty(context: Context, repository: MusicRepository) {
        try {
            val dbOverrides = repository.getAllOverrides()
            if (dbOverrides.isEmpty()) {
                val backupOverrides = loadOverridesFromBackup(context)
                if (backupOverrides.isNotEmpty()) {
                    // One transaction: a failure restores all rows and the next launch retries.
                    val db = DatabaseProvider.getDatabase(context)
                    db.withTransaction { db.songDao().insertSongOverrides(backupOverrides) }
                    Log.d("MetadataBackupUtils", "Restored ${backupOverrides.size} metadata overrides from backup")
                }
            }
        } catch (e: Exception) {
            Log.e("MetadataBackupUtils", "Error restoring metadata overrides", e)
        }
    }

    @Synchronized
    fun savePreEditSnapshots(context: Context, snapshots: List<com.music.myusiq.ui.viewmodels.PendingTrackEdit>) {
        try {
            val snapshotFile = privateFile(context, SNAPSHOTS_FILE)
            val jsonArray = JSONArray()
            snapshots.forEach { edit ->
                val obj = JSONObject().apply {
                    put("songId", edit.songId)
                    put("title", edit.title)
                    put("artist", edit.artist)
                    put("album", edit.album)
                    put("year", edit.year)
                    put("genre", edit.genre)
                    put("path", edit.path)
                    put("artworkUri", edit.artworkUri?.toString() ?: "")
                    put("lyrics", edit.lyrics ?: "")
                    put("albumArtist", edit.albumArtist)
                    put("extraArtists", edit.extraArtists)
                    put("extraGenres", edit.extraGenres)
                    put("trackNumber", edit.trackNumber)
                    put("discNumber", edit.discNumber)
                    put("composer", edit.composer)
                }
                jsonArray.put(obj)
            }
            writePrivateText(snapshotFile, jsonArray.toString())
            deleteLegacyAppFile(context, SNAPSHOTS_FILE)
            Log.d("MetadataBackupUtils", "Saved pre-edit snapshots for ${snapshots.size} tracks")
        } catch (e: Exception) {
            Log.e("MetadataBackupUtils", "Failed to save pre-edit snapshots", e)
        }
    }

    fun loadPreEditSnapshots(context: Context): List<com.music.myusiq.ui.viewmodels.PendingTrackEdit> {
        return try {
            val snapshotFile = migrateLegacyAppFile(context, SNAPSHOTS_FILE)
            val jsonText = readPrivateText(snapshotFile) ?: return emptyList()

            val jsonArray = JSONArray(jsonText)
            val list = mutableListOf<com.music.myusiq.ui.viewmodels.PendingTrackEdit>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val artUriStr = obj.optString("artworkUri", "")
                val artUri = if (artUriStr.isNotBlank()) Uri.parse(artUriStr) else null
                val lyrics = obj.optString("lyrics", "").ifBlank { null }
                list.add(
                    com.music.myusiq.ui.viewmodels.PendingTrackEdit(
                        songId = obj.optLong("songId", -1L),
                        title = obj.optString("title", ""),
                        artist = obj.optString("artist", ""),
                        album = obj.optString("album", ""),
                        year = obj.optString("year", ""),
                        genre = obj.optString("genre", ""),
                        path = obj.optString("path", ""),
                        artworkUri = artUri,
                        lyrics = lyrics,
                        albumArtist = obj.optString("albumArtist", ""),
                        extraArtists = obj.optString("extraArtists", ""),
                        extraGenres = obj.optString("extraGenres", ""),
                        trackNumber = obj.optInt("trackNumber", 0),
                        discNumber = obj.optInt("discNumber", 0),
                        composer = obj.optString("composer", "")
                    )
                )
            }
            list
        } catch (e: Exception) {
            Log.e("MetadataBackupUtils", "Failed to load pre-edit snapshots", e)
            emptyList()
        }
    }

    fun hasPreEditSnapshots(context: Context): Boolean {
        return try {
            val snapshotFile = migrateLegacyAppFile(context, SNAPSHOTS_FILE)
            snapshotFile.exists() && snapshotFile.length() > 0L
        } catch (_: Exception) {
            false
        }
    }

    fun clearPreEditSnapshots(context: Context) {
        try {
            val snapshotFile = privateFile(context, SNAPSHOTS_FILE)
            if (snapshotFile.exists()) snapshotFile.delete()
            deleteLegacyAppFile(context, SNAPSHOTS_FILE)
        } catch (_: Exception) {}
    }

    /** Removes the old app-specific external copy, if one was left behind. */
    private fun deleteLegacyAppFile(context: Context, name: String) {
        try {
            val legacyDir = context.getExternalFilesDir(null) ?: return
            val legacy = File(legacyDir, name)
            if (legacy.exists()) legacy.delete()
        } catch (_: Exception) {}
    }

    @Synchronized
    fun logTrackEdit(context: Context, oldSong: com.music.myusiq.domain.models.Song, newEdit: com.music.myusiq.ui.viewmodels.PendingTrackEdit) {
        try {
            val existing = loadTrackEditHistory(context).toMutableList()
            existing.removeAll { it.songId == oldSong.id }
            val existingArt = try {
                ArtworkUtils.getArtworkFile(context, oldSong.id, oldSong.path, oldSong.album, oldSong.albumArtist)
                    ?.takeIf { it.exists() }?.let { Uri.fromFile(it).toString() }
            } catch (_: Exception) { null }
            val item = TrackEditHistoryItem(
                songId = oldSong.id,
                path = oldSong.path,
                timestamp = System.currentTimeMillis(),
                oldTitle = oldSong.title,
                oldArtist = oldSong.artist,
                oldAlbum = oldSong.album,
                oldYear = oldSong.year ?: "",
                oldGenre = oldSong.genre,
                newTitle = newEdit.title,
                newArtist = newEdit.artist,
                newAlbum = newEdit.album,
                newYear = newEdit.year,
                newGenre = newEdit.genre,
                oldAlbumArtist = oldSong.albumArtist,
                oldExtraArtists = oldSong.extraArtists,
                oldExtraGenres = oldSong.extraGenres,
                oldTrackNumber = oldSong.trackNumber,
                oldDiscNumber = oldSong.discNumber,
                oldComposer = oldSong.composer,
                oldArtworkUri = existingArt,
                newAlbumArtist = newEdit.albumArtist,
                newExtraArtists = newEdit.extraArtists,
                newExtraGenres = newEdit.extraGenres,
                newTrackNumber = newEdit.trackNumber,
                newDiscNumber = newEdit.discNumber,
                newComposer = newEdit.composer,
                newArtworkUri = newEdit.artworkUri?.toString()
            )
            existing.add(0, item)
            saveTrackEditHistory(context, existing)
        } catch (e: Exception) {
            Log.e("MetadataBackupUtils", "Failed to log track edit history", e)
        }
    }

    /** The history list after one entry is removed, keeping order and timestamps. */
    fun withoutHistoryEntry(
        history: List<TrackEditHistoryItem>,
        item: TrackEditHistoryItem,
    ): List<TrackEditHistoryItem> = history.filterNot {
        it.songId == item.songId && it.timestamp == item.timestamp
    }

    /** Writes the given history as it is; used by single-entry removal and logging. */
    @Synchronized
    fun saveTrackEditHistory(context: Context, history: List<TrackEditHistoryItem>) {
        try {
            val historyFile = privateFile(context, HISTORY_FILE)
            val jsonArray = JSONArray()
            history.take(100).forEach { h ->
                val obj = JSONObject().apply {
                    put("songId", h.songId)
                    put("path", h.path)
                    put("timestamp", h.timestamp)
                    put("oldTitle", h.oldTitle)
                    put("oldArtist", h.oldArtist)
                    put("oldAlbum", h.oldAlbum)
                    put("oldYear", h.oldYear)
                    put("oldGenre", h.oldGenre)
                    put("newTitle", h.newTitle)
                    put("newArtist", h.newArtist)
                    put("newAlbum", h.newAlbum)
                    put("newYear", h.newYear)
                    put("newGenre", h.newGenre)
                    put("oldAlbumArtist", h.oldAlbumArtist)
                    put("oldExtraArtists", h.oldExtraArtists)
                    put("oldExtraGenres", h.oldExtraGenres)
                    put("oldTrackNumber", h.oldTrackNumber)
                    put("oldDiscNumber", h.oldDiscNumber)
                    put("oldComposer", h.oldComposer)
                    put("oldArtworkUri", h.oldArtworkUri ?: "")
                    put("newAlbumArtist", h.newAlbumArtist)
                    put("newExtraArtists", h.newExtraArtists)
                    put("newExtraGenres", h.newExtraGenres)
                    put("newTrackNumber", h.newTrackNumber)
                    put("newDiscNumber", h.newDiscNumber)
                    put("newComposer", h.newComposer)
                    put("newArtworkUri", h.newArtworkUri ?: "")
                }
                jsonArray.put(obj)
            }
            val jsonString = jsonArray.toString()
            writePrivateText(historyFile, jsonString)
            deleteLegacyAppFile(context, HISTORY_FILE)
        } catch (e: Exception) {
            Log.e("MetadataBackupUtils", "Failed to save track edit history", e)
        }
    }

    @Synchronized
    fun loadTrackEditHistory(context: Context): List<TrackEditHistoryItem> {
        // Only the app-private copy (or its one-way migration source) is read.
        val appFile = migrateLegacyAppFile(context, HISTORY_FILE)
        val jsonText = readPrivateText(appFile) ?: return emptyList()

        return try {
            val jsonArray = JSONArray(jsonText)
            val list = mutableListOf<TrackEditHistoryItem>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                list.add(
                    TrackEditHistoryItem(
                        songId = obj.optLong("songId", -1L),
                        path = obj.optString("path", ""),
                        timestamp = obj.optLong("timestamp", 0L),
                        oldTitle = obj.optString("oldTitle", ""),
                        oldArtist = obj.optString("oldArtist", ""),
                        oldAlbum = obj.optString("oldAlbum", ""),
                        oldYear = obj.optString("oldYear", ""),
                        oldGenre = obj.optString("oldGenre", ""),
                        newTitle = obj.optString("newTitle", ""),
                        newArtist = obj.optString("newArtist", ""),
                        newAlbum = obj.optString("newAlbum", ""),
                        newYear = obj.optString("newYear", ""),
                        newGenre = obj.optString("newGenre", ""),
                        oldAlbumArtist = obj.optString("oldAlbumArtist", ""),
                        oldExtraArtists = obj.optString("oldExtraArtists", ""),
                        oldExtraGenres = obj.optString("oldExtraGenres", ""),
                        oldTrackNumber = obj.optInt("oldTrackNumber", 0),
                        oldDiscNumber = obj.optInt("oldDiscNumber", 0),
                        oldComposer = obj.optString("oldComposer", ""),
                        oldArtworkUri = obj.optString("oldArtworkUri", "").ifBlank { null },
                        newAlbumArtist = obj.optString("newAlbumArtist", ""),
                        newExtraArtists = obj.optString("newExtraArtists", ""),
                        newExtraGenres = obj.optString("newExtraGenres", ""),
                        newTrackNumber = obj.optInt("newTrackNumber", 0),
                        newDiscNumber = obj.optInt("newDiscNumber", 0),
                        newComposer = obj.optString("newComposer", ""),
                        newArtworkUri = obj.optString("newArtworkUri", "").ifBlank { null }
                    )
                )
            }
            list
        } catch (e: Exception) {
            Log.e("MetadataBackupUtils", "Failed to load track edit history", e)
            emptyList()
        }
    }

    @Synchronized
    fun clearTrackEditHistory(context: Context) {
        try {
            val appFile = privateFile(context, HISTORY_FILE)
            if (appFile.exists()) appFile.delete()
            deleteLegacyAppFile(context, HISTORY_FILE)
            // Older builds also mirrored the history to Downloads/.myusiq_backup
            // through MediaStore. Remove those legacy rows too so an old copy
            // does not stay exposed in shared storage. New builds never write
            // or read them.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val queryUri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
                val selectionArgs = arrayOf("track_edit_history.json")
                val ids = mutableListOf<Long>()
                try {
                    resolver.query(queryUri, arrayOf(MediaStore.MediaColumns._ID), selection, selectionArgs, null)?.use { cursor ->
                        while (cursor.moveToNext()) ids.add(cursor.getLong(0))
                    }
                } catch (_: Exception) {}
                ids.forEach { id ->
                    try {
                        resolver.delete(ContentUris.withAppendedId(queryUri, id), null, null)
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
    }
}

data class TrackEditHistoryItem(
    val songId: Long,
    val path: String,
    val timestamp: Long,
    val oldTitle: String,
    val oldArtist: String,
    val oldAlbum: String,
    val oldYear: String,
    val oldGenre: String,
    val newTitle: String,
    val newArtist: String,
    val newAlbum: String,
    val newYear: String,
    val newGenre: String,
    val oldAlbumArtist: String = "",
    val oldExtraArtists: String = "",
    val oldExtraGenres: String = "",
    val oldTrackNumber: Int = 0,
    val oldDiscNumber: Int = 0,
    val oldComposer: String = "",
    val oldArtworkUri: String? = null,
    val newAlbumArtist: String = "",
    val newExtraArtists: String = "",
    val newExtraGenres: String = "",
    val newTrackNumber: Int = 0,
    val newDiscNumber: Int = 0,
    val newComposer: String = "",
    val newArtworkUri: String? = null,
)
