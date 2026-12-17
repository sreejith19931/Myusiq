package com.music.myusiq.ui.viewmodels

import android.app.Application
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import com.music.myusiq.utils.AppLog as Log
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import com.music.myusiq.R
import com.music.myusiq.data.MusicRepository
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.SongOverride
import com.music.myusiq.utils.CloudMetadataResolver
import com.music.myusiq.utils.FileMover
import com.music.myusiq.utils.FileTagEditor
import com.music.myusiq.utils.LyricsFileRegistry
import com.music.myusiq.utils.MoveOutcome
import com.music.myusiq.utils.PlatformUtils
import com.music.myusiq.utils.ArtworkUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

class MetadataUpdateUseCase(
    private val musicRepository: MusicRepository,
    private val application: Application,
    private val scope: CoroutineScope,
) {
    interface MetadataUpdateListener {
        fun onPendingWriteIntent(intent: IntentSenderRequest, data: PendingTrackEdit)
        fun onUpdateStarted()
        fun onUpdateProgress(songId: Long, title: String, artist: String, album: String)
        fun onBulkProgress(current: Int, total: Int, title: String) {}
        fun onBulkFinished() {}
        /** What the last bulk fix did: fixed, skipped and failed counts. */
        fun onBulkReport(report: com.music.myusiq.domain.usecase.FixReport) {}
        fun onUpdateFinished(data: PendingTrackEdit, refreshLibrary: Boolean)
        fun getOriginalTrackList(): List<Song>
        fun getCurrentPlayingSong(): Song?
    }

    fun permanentUpdateSongMetadata(
        context: Context,
        songId: Long,
        title: String,
        artist: String,
        album: String,
        year: String = "",
        genre: String = "",
        artUri: Uri? = null,
        path: String = "",
        listener: MetadataUpdateListener,
        albumArtist: String = "",
        extraArtists: String = "",
        extraGenres: String = "",
        trackNumber: Int = 0,
        discNumber: Int = 0,
        composer: String = "",
    ) {
        scope.launch(Dispatchers.IO) {
            val trackUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, songId)
            val pendingData = PendingTrackEdit(
                songId, title, artist, album, year, genre, artUri, path,
                albumArtist = albumArtist,
                extraArtists = extraArtists,
                extraGenres = extraGenres,
                trackNumber = trackNumber,
                discNumber = discNumber,
                composer = composer,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    val intent = MediaStore.createWriteRequest(context.contentResolver, listOf(trackUri))
                    withContext(Dispatchers.Main) {
                        listener.onPendingWriteIntent(IntentSenderRequest.Builder(intent.intentSender).build(), pendingData)
                    }
                } catch (e: Exception) {
                    Log.e("MetadataUpdateUseCase", "Failed to create write request for single song", e)
                    executeMediaStoreUpdate(context, pendingData, listener = listener)
                }
            } else {
                executeMediaStoreUpdate(context, pendingData, listener = listener)
            }
        }
    }

    /** Returns true only when the tags reached the disk and the row was updated. */
    suspend fun executeMediaStoreUpdate(
        context: Context,
        data: PendingTrackEdit,
        refreshLibrary: Boolean = true,
        showToast: Boolean = true,
        listener: MetadataUpdateListener
    ): Boolean {
        val currentPlayingId = listener.getCurrentPlayingSong()?.id
        if ((currentPlayingId == data.songId) && !showToast) {
            Log.w("MetadataUpdateUseCase", "Skipping background update for currently playing track: ${data.songId}")
            return false
        }

        val originalSong = listener.getOriginalTrackList().find { it.id == data.songId }
        
        val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, data.songId)
        try {
            Log.d("MetadataUpdateUseCase", "Starting update for: ${data.title} (ID: ${data.songId})")
            
            withContext(Dispatchers.Main) {
                listener.onUpdateStarted()
            }
            
            // 1. Update physical file tags, local artwork cache, and physical filename
            var newFilePath = data.path
            var targetFileName = ""
            var appliedMove: MoveOutcome? = null
            var moveFailureFileName: String? = null
            if (data.path.isNotEmpty()) {
                try {
                    val originalFile = File(data.path)
                    val ext = if (originalFile.extension.isNotBlank()) originalFile.extension else "mp3"
                    val cleanTitle = data.title.replace(Regex("""[\/:*?"<>|]"""), "_").trim()
                        .ifBlank { originalFile.nameWithoutExtension }

                    targetFileName = "$cleanTitle.$ext"

                    val parentDir = originalFile.parentFile
                    if (originalFile.exists() && parentDir != null && targetFileName.isNotBlank()) {
                        val targetFile = File(parentDir, targetFileName)
                        if (originalFile.absolutePath != targetFile.absolutePath) {
                            // A move counts only when the new path holds the bytes and the old path is empty.
                            val move = FileMover.move(originalFile.absolutePath, targetFile.absolutePath)
                            if (move.ok) {
                                newFilePath = move.to
                                appliedMove = move
                                Log.d("MetadataUpdateUseCase", "Moved file on storage to: $newFilePath")
                            } else {
                                Log.w("MetadataUpdateUseCase", "Move failed (${move.failure}); the file keeps its old name")
                                targetFileName = ""
                                moveFailureFileName = originalFile.name
                            }
                        }
                    }

                    // Success means the tags are on the disk and read back from the file.
                    val tagResult = FileTagEditor.updateFileTags(
                        context,
                        newFilePath,
                        uri,
                        data.title,
                        data.artist,
                        data.album,
                        data.year,
                        data.genre,
                        data.artworkUri,
                        albumArtist = data.albumArtist,
                        extraArtists = data.extraArtists,
                        extraGenres = data.extraGenres,
                        trackNumber = data.trackNumber,
                        discNumber = data.discNumber,
                        composer = data.composer,
                    )
                    if (!tagResult.saved) {
                        // Undo a move that already happened: a failed edit leaves the file where it was.
                        appliedMove?.let { FileMover.undo(it) }
                        newFilePath = data.path
                        withContext(Dispatchers.Main) {
                            if (showToast) {
                                Toast.makeText(
                                    context,
                                    application.getString(R.string.tag_write_failed_file, File(data.path).name),
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }
                        listener.onUpdateFinished(data, refreshLibrary)
                        return false
                    }
                    // Auto-embed and save fetched lyrics if available
                    data.lyrics?.takeIf { it.isNotBlank() }?.let { lyricsText ->
                        val baseName = File(newFilePath).nameWithoutExtension
                        val parent = File(newFilePath).parentFile
                        if (parent != null) {
                            val lyricsDir = File(parent, "lyrics")
                            if (!lyricsDir.exists()) lyricsDir.mkdirs()
                            try {
                                val lrcFile = File(lyricsDir, "$baseName.lrc")
                                lrcFile.writeText(lyricsText)
                                LyricsFileRegistry.forApp(context).record(lrcFile.absolutePath)
                            } catch (_: Exception) {}
                        }
                        val appLyricsDir = File(context.getExternalFilesDir(null), "lyrics")
                        if (appLyricsDir != null) {
                            if (!appLyricsDir.exists()) appLyricsDir.mkdirs()
                            try {
                                val backupLrc = File(appLyricsDir, "$baseName.lrc")
                                backupLrc.writeText(lyricsText)
                                LyricsFileRegistry.forApp(context).record(backupLrc.absolutePath)
                            } catch (_: Exception) {}
                        }
                        
                        FileTagEditor.embedLyrics(context, File(newFilePath), lyricsText)
                        if (data.path != newFilePath) {
                            FileTagEditor.embedLyrics(context, File(data.path), lyricsText)
                        }
                    }

                    // Rename/migrate only app-owned .lrc files. A user .txt or unowned
                    // .lrc sidecar must survive a tag edit untouched.
                    val oldBase = originalFile.nameWithoutExtension
                    val newBase = File(newFilePath).nameWithoutExtension
                    if (oldBase.isNotBlank() && newBase.isNotBlank() && !oldBase.equals(newBase, ignoreCase = true)) {
                        val lyricsDir = File(parentDir, "lyrics")
                        if (!lyricsDir.exists()) lyricsDir.mkdirs()
                        val appLyricsDir = File(context.getExternalFilesDir(null), "lyrics")
                        val registry = LyricsFileRegistry.forApp(context)
                        val recorded = registry.recorded()
                        var migratedLyrics: String? = null
                        listOfNotNull(lyricsDir, parentDir, appLyricsDir).filter { it.exists() }.forEach { dir ->
                            val oldLrc = File(dir, "$oldBase.lrc")
                            if (oldLrc.exists() && oldLrc.absolutePath in recorded && LyricsFileRegistry.isLyricFile(oldLrc.absolutePath)) {
                                try {
                                    val text = oldLrc.readText()
                                    val newLrc = File(lyricsDir, "$newBase.lrc")
                                    newLrc.writeText(text)
                                    registry.record(newLrc.absolutePath)
                                    if (appLyricsDir != null) {
                                        if (!appLyricsDir.exists()) appLyricsDir.mkdirs()
                                        val migrated = File(appLyricsDir, "$newBase.lrc")
                                        migrated.writeText(text)
                                        registry.record(migrated.absolutePath)
                                    }
                                    migratedLyrics = text
                                    // Delete only after the copy is written; never truncate.
                                    if (oldLrc.exists() && !oldLrc.delete()) {
                                        Log.w("MetadataUpdateUseCase", "Old lyric file could not be deleted: ${oldLrc.absolutePath}")
                                    }
                                } catch (e: Exception) {
                                    Log.e("MetadataUpdateUseCase", "Lyric migration failed", e)
                                }
                            }
                        }
                        migratedLyrics?.let { try { FileTagEditor.embedLyrics(File(newFilePath), it) } catch (_: Exception) {} }
                    }

                    com.music.myusiq.utils.ArtworkUtils.copyArtworkCache(context, data.songId, data.path, newFilePath)

                    if (data.artworkUri != null) {
                        com.music.myusiq.utils.ArtworkUtils.saveArtworkCache(context, data.songId, newFilePath, data.artworkUri, data.album)
                        if (data.path != newFilePath) {
                            com.music.myusiq.utils.ArtworkUtils.saveArtworkCache(context, data.songId, data.path, data.artworkUri, data.album)
                        }
                    } else {
                        com.music.myusiq.utils.ArtworkUtils.clearArtworkCache(context, data.songId, data.path, data.album)
                        if (data.path != newFilePath) {
                            com.music.myusiq.utils.ArtworkUtils.clearArtworkCache(context, data.songId, newFilePath, data.album)
                        }
                    }

                    // 1b. Save to local override table to prevent reverting UI
                    val normOldPath = PlatformUtils.normalizePath(data.path)
                    val normNewPath = PlatformUtils.normalizePath(newFilePath)

                    val overrideNew = overrideFrom(normNewPath, data)
                    musicRepository.upsertOverride(overrideNew)
                    com.music.myusiq.utils.MetadataBackupUtils.saveOverrideToBackup(context, overrideNew)

                    if (normOldPath != normNewPath) {
                        val overrideOld = overrideFrom(normOldPath, data)
                        musicRepository.upsertOverride(overrideOld)
                        com.music.myusiq.utils.MetadataBackupUtils.saveOverrideToBackup(context, overrideOld)
                    }
                    // History is written only after the file and overrides are saved.
                    if (originalSong != null) {
                        com.music.myusiq.utils.MetadataBackupUtils.logTrackEdit(context, originalSong, data)
                    }
                } catch (e: Exception) {
                    Log.e("MetadataUpdateUseCase", "Tag update failed", e)
                    appliedMove?.let { FileMover.undo(it) }
                    newFilePath = data.path
                    withContext(Dispatchers.Main) {
                        if (showToast) {
                            Toast.makeText(context, R.string.update_pending_scan, Toast.LENGTH_LONG).show()
                        }
                        listener.onUpdateFinished(data, refreshLibrary)
                    }
                    return false
                }
            }

            // 2. Update MediaStore database entries including DISPLAY_NAME to rename physical file on Scoped Storage
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.TITLE, data.title)
                put(MediaStore.Audio.Media.ARTIST, data.artist)
                put(MediaStore.Audio.Media.ALBUM, data.album)
                if (targetFileName.isNotBlank()) {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, targetFileName)
                }
                if (data.year.isNotBlank()) {
                    put(MediaStore.Audio.Media.YEAR, data.year.toIntOrNull() ?: 0)
                }
            }

            val updated = try {
                context.contentResolver.update(uri, values, null, null)
            } catch (e: SecurityException) {
                Log.e("MetadataUpdateUseCase", "Permission denied for update", e)
                0
            } catch (e: Exception) {
                Log.e("MetadataUpdateUseCase", "Resolver update crashed", e)
                0
            }
            Log.d("MetadataUpdateUseCase", "MediaStore update result: $updated for ID: ${data.songId}")

            // On Android 10+, updating MediaStore DISPLAY_NAME renames the file on storage.
            // Check if the renamed file exists and update newFilePath accordingly.
            val originalFile = File(data.path)
            val parentDir = originalFile.parentFile
            if (updated > 0 && targetFileName.isNotBlank() && parentDir != null) {
                val renamedFile = File(parentDir, targetFileName)
                if (renamedFile.exists() && renamedFile.absolutePath != newFilePath) {
                    val oldPathBeforeRename = newFilePath
                    newFilePath = renamedFile.absolutePath
                    Log.d("MetadataUpdateUseCase", "MediaStore renamed file on storage to: $newFilePath")

                    // Re-sync artwork cache and overrides with true path
                    com.music.myusiq.utils.ArtworkUtils.copyArtworkCache(context, data.songId, oldPathBeforeRename, newFilePath)
                    val normOldPath = PlatformUtils.normalizePath(oldPathBeforeRename)
                    val normNewPath = PlatformUtils.normalizePath(newFilePath)

                    val overrideNew = overrideFrom(normNewPath, data)
                    musicRepository.upsertOverride(overrideNew)
                    com.music.myusiq.utils.MetadataBackupUtils.saveOverrideToBackup(context, overrideNew)

                    if (normOldPath != normNewPath) {
                        val overrideOld = overrideFrom(normOldPath, data)
                        musicRepository.upsertOverride(overrideOld)
                        com.music.myusiq.utils.MetadataBackupUtils.saveOverrideToBackup(context, overrideOld)
                    }
                }
            }

            withContext(Dispatchers.Main) {
                if (showToast) {
                    if (moveFailureFileName != null) {
                        Toast.makeText(
                            context,
                            application.getString(R.string.move_failed_file, moveFailureFileName),
                            Toast.LENGTH_LONG,
                        ).show()
                    } else if (updated > 0) {
                        val msg = application.getString(R.string.track_details_updated)
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    } else {
                        val msg = application.getString(R.string.update_pending_scan)
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                }

                // Update local lists immediately in memory
                listener.onUpdateProgress(data.songId, data.title, data.artist, data.album)
            }

            // 3. Scan the files to ensure MediaStore is fully synced
            val scanPaths = if (newFilePath != data.path) arrayOf(newFilePath, data.path) else arrayOf(data.path)
            MediaScannerConnection.scanFile(context, scanPaths, null) { _, _ ->
                scope.launch(Dispatchers.Main) {
                    listener.onUpdateFinished(data.copy(path = newFilePath), refreshLibrary)
                }
            }
            return true
        } catch (e: Exception) {
            Log.e("MetadataUpdateUseCase", "Error in executeMediaStoreUpdate", e)
            withContext(Dispatchers.Main) {
                listener.onUpdateFinished(data, refreshLibrary)
            }
            return false
        }
    }

    private fun overrideFrom(path: String, data: PendingTrackEdit) = SongOverride(
        path = path,
        title = data.title,
        artist = data.artist,
        album = data.album,
        year = data.year,
        genre = data.genre,
        albumArtist = data.albumArtist,
        extraArtists = data.extraArtists,
        extraGenres = data.extraGenres,
        trackNumber = data.trackNumber,
        discNumber = data.discNumber,
        composer = data.composer,
    )

    fun repairUnknownMetadata(
        context: Context,
        songs: List<Song>,
        onProgress: (Int, Int, String) -> Unit,
        onComplete: (Int) -> Unit,
        listener: MetadataUpdateListener
    ) {
        scope.launch(Dispatchers.IO) {
            var repairedCount = 0
            
            songs.forEachIndexed { index, song ->
                withContext(Dispatchers.Main) {
                    onProgress(index + 1, songs.size, song.title)
                }
                
                // Clean title using YouTubeTitleCleaner to remove junk
                val (extractedArtist, extractedTitle) = com.music.myusiq.utils.YouTubeTitleCleaner.cleanAndSplit(song.title)
                val cleanTitle = extractedTitle.ifBlank { com.music.myusiq.utils.YouTubeTitleCleaner.cleanTitle(song.title) }
                val cleanArtist = if (!CloudMetadataResolver.isGenericArtist(song.artist)) song.artist else if (extractedArtist != "Unknown Artist") extractedArtist else ""

                val metadata = CloudMetadataResolver.resolve(cleanTitle, cleanArtist)
                if (metadata != null) {
                    val artworkUri = metadata.artworkUrl?.let { downloadImageToCache(context, it) }
                    val proposedTitle = metadata.foundTitle ?: cleanTitle
                    val proposedArtist = metadata.foundArtist ?: if (cleanArtist.isNotBlank()) cleanArtist else song.artist
                    val proposedAlbum = metadata.album ?: if (song.album.equals("<unknown>", true)) "Unknown Album" else song.album

                    val edit = PendingTrackEdit(
                        songId = song.id,
                        title = proposedTitle,
                        artist = proposedArtist,
                        album = proposedAlbum,
                        year = metadata.year ?: "",
                        genre = metadata.genre ?: "",
                        artworkUri = artworkUri,
                        path = song.path
                    )
                    executeMediaStoreUpdate(context, edit, refreshLibrary = false, showToast = false, listener = listener)
                    repairedCount++
                }
                delay(1000.milliseconds) // Rate limiting for API
            }
            
            withContext(Dispatchers.Main) { 
                onComplete(repairedCount)
            }
        }
    }

    fun isMessyOrUnknownTrack(song: Song): Boolean {
        val artist = song.artist.trim()
        val title = song.title.trim()
        val album = song.album.trim()

        val isUnknownArtist = CloudMetadataResolver.isGenericArtist(artist)
        val isUnknownAlbum = ArtworkUtils.isGenericAlbum(album)
        val hasFileExtension = Regex("(?i)\\.(mp3|m4a|flac|wav|aac|ogg|wma)$").containsMatchIn(title)
        val isGenericTitle = Regex("(?i)^(track|audio|sound|recording|song)[_\\s\\-]*\\d*$").matches(title) || title.isBlank()
        
        val hasClutter = title.contains("_") ||
                         Regex("""(?i)\b(www\.|https?://)?[a-z0-9\-]+\.(com|net|org|io|me|co|info|biz)\b""").containsMatchIn(title) ||
                         Regex("""(?i)[(\[{].*?(official|music\s+video|official\s+audio|lyric\s+video|hd\s+1080p|4k|visualizer|y2mate|ytmp3).*?[)\]}]""").containsMatchIn(title)

        return isUnknownArtist || isUnknownAlbum || hasFileExtension || isGenericTitle || hasClutter
    }

    private val processedAutoImproveTrackIds = java.util.Collections.synchronizedSet(HashSet<Long>())

    fun startAutoMetadataImprovement(listener: MetadataUpdateListener) {
        if (!com.music.myusiq.utils.MyusiqPrefs.isAutoImproveMetadataEnabled(application)) return
        
        scope.launch(Dispatchers.IO) {
            val currentPlayingId = listener.getCurrentPlayingSong()?.id
            val originalTrackList = listener.getOriginalTrackList()
            val initialScanDone = com.music.myusiq.utils.MyusiqPrefs
                .isJanitorInitialScanDone(application)

            val toImprove = originalTrackList.asSequence().filter { song ->
                val needsCheck = if (!initialScanDone) {
                    true
                } else {
                    isMessyOrUnknownTrack(song) || com.music.myusiq.utils.ArtworkUtils.getArtworkFile(application, song.id, song.path, song.album) == null
                }
                song.id != currentPlayingId && !processedAutoImproveTrackIds.contains(song.id) && needsCheck
            }.take(3).toList()
            
            if (toImprove.isEmpty()) return@launch

            toImprove.forEach { song ->
                processedAutoImproveTrackIds.add(song.id)

                val (extractedArtist, extractedTitle) = com.music.myusiq.utils.YouTubeTitleCleaner.cleanAndSplit(song.title)
                val cleanTitle = extractedTitle.ifBlank { com.music.myusiq.utils.YouTubeTitleCleaner.cleanTitle(song.title) }
                val cleanArtist = if (!CloudMetadataResolver.isGenericArtist(song.artist)) song.artist else if (extractedArtist != "Unknown Artist") extractedArtist else ""

                val metadata = CloudMetadataResolver.resolve(cleanTitle, cleanArtist)
                if (metadata != null) {
                    val artworkUri = metadata.artworkUrl?.let { downloadImageToCache(application, it) }
                    val proposedTitle = metadata.foundTitle ?: cleanTitle
                    val proposedArtist = metadata.foundArtist ?: if (cleanArtist.isNotBlank()) cleanArtist else song.artist
                    val proposedAlbum = metadata.album ?: if (song.album.equals("<unknown>", true)) "Unknown Album" else song.album

                    val edit = PendingTrackEdit(
                        songId = song.id,
                        title = proposedTitle,
                        artist = proposedArtist,
                        album = proposedAlbum,
                        year = metadata.year ?: "",
                        genre = metadata.genre ?: "",
                        artworkUri = artworkUri,
                        path = song.path
                    )
                    executeMediaStoreUpdate(application, edit, refreshLibrary = false, showToast = false, listener = listener)
                }
                delay(2000.milliseconds)
            }
            com.music.myusiq.utils.MyusiqPrefs.setJanitorInitialScanDone(application)
        }
    }

    suspend fun downloadImageToCache(context: Context, imageUrl: String): Uri? {
        return withContext(Dispatchers.IO) {
            try {
                val client = okhttp3.OkHttpClient.Builder()
                    .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build()
                val request = okhttp3.Request.Builder()
                    .url(imageUrl)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                    .build()
                val response = client.newCall(request).execute()
                if (response.isSuccessful) {
                    val body = response.body
                    if (body != null) {
                        val tempFile = File(context.cacheDir, "temp_art_${System.currentTimeMillis()}.jpg")
                        tempFile.outputStream().use { output ->
                            body.byteStream().copyTo(output)
                        }
                        if (tempFile.exists() && tempFile.length() > 0) {
                            return@withContext Uri.fromFile(tempFile)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("MetadataUpdateUseCase", "Error downloading image: $imageUrl", e)
            }
            null
        }
    }

    private fun savePreEditSnapshotsIfAvailable(context: Context, updates: List<PendingTrackEdit>, listener: MetadataUpdateListener) {
        try {
            val originalTrackMap = listener.getOriginalTrackList().associateBy { it.id }
            val snapshots = updates.mapNotNull { edit ->
                val song = originalTrackMap[edit.songId]
                if (song != null) {
                    val existingArt = com.music.myusiq.utils.ArtworkUtils.getArtworkFile(context, song.id, song.path, song.album)
                    val artUri = if (existingArt != null && existingArt.exists() && existingArt.length() > 0) Uri.fromFile(existingArt) else null
                    val existingLyrics = FileTagEditor.extractLyrics(File(song.path))
                    PendingTrackEdit(
                        songId = song.id,
                        title = song.title,
                        artist = song.artist,
                        album = song.album,
                        year = song.year.orEmpty(),
                        genre = song.genre,
                        artworkUri = artUri,
                        path = song.path,
                        lyrics = existingLyrics,
                        albumArtist = song.albumArtist,
                        extraArtists = song.extraArtists,
                        extraGenres = song.extraGenres,
                        trackNumber = song.trackNumber,
                        discNumber = song.discNumber,
                        composer = song.composer,
                    )
                } else null
            }
            if (snapshots.isNotEmpty()) {
                com.music.myusiq.utils.MetadataBackupUtils.savePreEditSnapshots(context, snapshots)
            }
        } catch (e: Exception) {
            Log.e("MetadataUpdateUseCase", "Failed to record pre-edit snapshot", e)
        }
    }

    private var isBulkCancelled = false
    private var activeBulkJob: kotlinx.coroutines.Job? = null

    fun cancelBulkUpdate() {
        isBulkCancelled = true
        activeBulkJob?.cancel()
        activeBulkJob = null
    }

    fun requestBulkMetadataUpdate(context: Context, updates: List<PendingTrackEdit>, listener: MetadataUpdateListener, onIntent: (IntentSenderRequest) -> Unit) {
        if (updates.isEmpty()) return
        isBulkCancelled = false
        activeBulkJob = scope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                listener.onBulkProgress(0, updates.size, "Preparing updates...")
            }
            savePreEditSnapshotsIfAvailable(context, updates, listener)
            // One job per track: the plan says whether anything changes, and
            // the runner counts fixed, skipped and failed tracks.
            val songsById = listener.getOriginalTrackList().associateBy { it.id }
            val jobs = updates.map { edit ->
                edit to com.music.myusiq.domain.usecase.MetadataFixPlanner.planForEdit(
                    songsById[edit.songId], edit
                )
            }
            val runner = com.music.myusiq.domain.usecase.FixRunner<
                Pair<PendingTrackEdit, com.music.myusiq.domain.usecase.MetadataFixPlan>>(
                needsFix = { it.second.hasChanges },
                apply = { (edit, _) ->
                    executeMediaStoreUpdate(
                        context, edit, refreshLibrary = false, showToast = false, listener = listener
                    )
                },
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    val uris = updates.map { ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it.songId) }
                    val intent = MediaStore.createWriteRequest(context.contentResolver, uris)
                    withContext(Dispatchers.Main) {
                        onIntent(IntentSenderRequest.Builder(intent.intentSender).build())
                    }
                } catch (e: Exception) {
                    Log.e("MetadataUpdateUseCase", "Failed to create write request for bulk updates", e)
                    runFixJobs(runner, jobs, listener)
                }
            } else {
                runFixJobs(runner, jobs, listener)
            }
        }
    }

    /** Runs the fix and reports what it did, including a stop in the middle. */
    private suspend fun runFixJobs(
        runner: com.music.myusiq.domain.usecase.FixRunner<
            Pair<PendingTrackEdit, com.music.myusiq.domain.usecase.MetadataFixPlan>>,
        jobs: List<Pair<PendingTrackEdit, com.music.myusiq.domain.usecase.MetadataFixPlan>>,
        listener: MetadataUpdateListener,
    ) {
        val report = runner.run(
            items = jobs,
            isStopped = { isBulkCancelled },
            onProgress = { current, total ->
                val title = jobs.getOrNull(current - 1)?.first?.title.orEmpty()
                withContext(Dispatchers.Main) {
                    listener.onBulkProgress(current, total, title)
                }
            },
        )
        withContext(Dispatchers.Main) {
            listener.onBulkReport(report)
            listener.onBulkFinished()
        }
    }

    fun executePendingWrite(context: Context, pendingTrackEditData: PendingTrackEdit?, pendingBulkTrackEditData: List<PendingTrackEdit>?, listener: MetadataUpdateListener, onConsume: () -> Unit) {
        isBulkCancelled = false
        activeBulkJob = scope.launch(Dispatchers.IO) {
            try {
                Log.d("MetadataUpdateUseCase", "Executing pending write. data=$pendingTrackEditData, bulk=$pendingBulkTrackEditData")
                
                val bulkList = pendingBulkTrackEditData ?: listOfNotNull(pendingTrackEditData)
                val isBulk = bulkList.size > 1

                savePreEditSnapshotsIfAvailable(context, bulkList, listener)

                // The same runner as the other paths, so a run stopped here
                // still reports fixed, skipped and failed counts.
                val songsById = listener.getOriginalTrackList().associateBy { it.id }
                val jobs = bulkList.map { edit ->
                    edit to com.music.myusiq.domain.usecase.MetadataFixPlanner.planForEdit(
                        songsById[edit.songId], edit
                    )
                }
                val runner = com.music.myusiq.domain.usecase.FixRunner<
                    Pair<PendingTrackEdit, com.music.myusiq.domain.usecase.MetadataFixPlan>>(
                    needsFix = { it.second.hasChanges },
                    apply = { (edit, _) ->
                        executeMediaStoreUpdate(
                            context, edit, refreshLibrary = false, showToast = !isBulk, listener = listener
                        )
                    },
                )
                runFixJobs(runner, jobs, listener)
            } catch (e: Exception) {
                Log.e("MetadataUpdateUseCase", "Crash in executePendingWrite", e)
                withContext(Dispatchers.Main) {
                    listener.onBulkFinished()
                }
            } finally {
                withContext(Dispatchers.Main) {
                    onConsume()
                }
            }
        }
    }

    fun revertLastMetadataFix(
        context: Context,
        listener: MetadataUpdateListener,
        onComplete: (Int) -> Unit
    ) {
        scope.launch(Dispatchers.IO) {
            val snapshots = com.music.myusiq.utils.MetadataBackupUtils.loadPreEditSnapshots(context)
            if (snapshots.isEmpty()) {
                withContext(Dispatchers.Main) { onComplete(0) }
                return@launch
            }

            val failed = mutableListOf<PendingTrackEdit>()
            var restored = 0
            snapshots.forEachIndexed { index, snapshot ->
                withContext(Dispatchers.Main) {
                    listener.onBulkProgress(index + 1, snapshots.size, snapshot.title)
                }
                val ok = executeMediaStoreUpdate(context, snapshot, refreshLibrary = false, showToast = false, listener = listener)
                if (ok) restored++ else failed.add(snapshot)
            }

            if (failed.isEmpty()) {
                com.music.myusiq.utils.MetadataBackupUtils.clearPreEditSnapshots(context)
            } else {
                com.music.myusiq.utils.MetadataBackupUtils.savePreEditSnapshots(context, failed)
            }

            withContext(Dispatchers.Main) {
                listener.onBulkFinished()
                onComplete(restored)
            }
        }
    }

    fun setAsRingtone(context: Context, song: Song) {
        if (!Settings.System.canWrite(context)) {
            val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
            intent.data = Uri.parse("package:" + context.packageName)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return
        }

        scope.launch(Dispatchers.IO) {
            try {
                val file = File(song.path)
                if (!file.exists()) throw Exception("File not found")

                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, song.title)
                    put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp3")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_RINGTONES)
                    put(MediaStore.Audio.Media.IS_RINGTONE, true)
                }

                val ringtoneUri = context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw Exception("Failed to create MediaStore entry")

                context.contentResolver.openOutputStream(ringtoneUri)?.use { output ->
                    file.inputStream().use { input ->
                        input.copyTo(output)
                    }
                }

                RingtoneManager.setActualDefaultRingtoneUri(
                    context,
                    RingtoneManager.TYPE_RINGTONE,
                    ringtoneUri
                )
                
                withContext(Dispatchers.Main) {
                    val msg = application.getString(R.string.ringtone_set, song.title)
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    val msg = application.getString(R.string.error_setting_ringtone)
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    Log.e("MetadataUpdateUseCase", "Error setting ringtone", e)
                }
            }
        }
    }
}
