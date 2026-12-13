package com.music.myusiq.ui.viewmodels

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.media.MediaScannerConnection
import com.music.myusiq.utils.AppLog as Log
import com.music.myusiq.data.MusicRepository
import com.music.myusiq.domain.models.LyricsOverride
import com.music.myusiq.utils.LrcFetcher
import com.music.myusiq.utils.LyricsCleanupPlan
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

class LyricsUseCase(
    private val musicRepository: MusicRepository,
    private val application: Application,
    private val scope: CoroutineScope,
    private val lrcFetcher: LrcFetcher = LrcFetcher(),
) {
    private companion object {
        /** Last seen modification time of each song's sidecar lyric file. */
        const val STAMP_PREFS = "lyrics_file_stamps"
    }

    suspend fun getLyricsForSong(path: String): String? {
        val normalizedPath = PlatformUtils.normalizePath(path)
        val dbRecord = musicRepository.getLyricsForPath(normalizedPath)
        val cachedText = dbRecord?.rawLyrics?.takeIf { it.isNotBlank() }

        // The database row used to win for good, so a lyric the user fixed by
        // hand, or a `.lrc` downloaded next to the track, never showed again.
        // Compare the newest sidecar file against the file we cached last and
        // re-read when the file is newer.
        val fileStamp = withContext(Dispatchers.IO) { newestSidecarStamp(path) }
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
                    val appLyricsDir = File(application.getExternalFilesDir(null), "lyrics")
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

                    // 3. Check app external backup directory
                    val backupLrc = File(appLyricsDir, "$baseName.lrc")
                    if (backupLrc.exists() && backupLrc.length() > 0) return@withContext LyricsText.read(backupLrc)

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

    /**
     * Sidecar lyric files for a song, in the same order the reader tries them.
     * The stamp of these files is what tells a cached database row apart from
     * a lyric the user changed afterwards.
     */
    private fun sidecarFiles(path: String): List<File> {
        val musicFile = File(path)
        val parent = musicFile.parentFile ?: return emptyList()
        val baseName = musicFile.nameWithoutExtension
        val lyricsDir = File(parent, "lyrics")
        val appLyricsDir = File(application.getExternalFilesDir(null), "lyrics")
        return listOfNotNull(
            File(lyricsDir, "$baseName.lrc"),
            File(lyricsDir, "$baseName.txt"),
            File(parent, "$baseName.lrc"),
            File(parent, "$baseName.txt"),
            appLyricsDir?.let { File(it, "$baseName.lrc") },
        )
    }

    /** Newest modification time of the sidecar files, or 0 when there are none. */
    private fun newestSidecarStamp(path: String): Long =
        sidecarFiles(path)
            .filter { it.exists() && it.length() > 0 }
            .maxOfOrNull { it.lastModified() }
            ?: 0L

    private fun stamps(): SharedPreferences =
        application.getSharedPreferences(STAMP_PREFS, Context.MODE_PRIVATE)

    private fun rememberStamp(normalizedPath: String, stamp: Long) {
        if (stamp <= 0L) return
        stamps().edit().putLong(normalizedPath, stamp).apply()
    }

    private fun deleteFileSafely(file: File) {
        if (!file.exists()) return

        // Never truncate first: if the delete is blocked, an empty .lrc is
        // worse than the old lyric. Try the delete, then MediaStore.

        // 1. Try standard Java File.delete()
        var deleted = false
        try {
            deleted = file.delete()
        } catch (e: Exception) {
            Log.d("LyricsUseCase", "File.delete() failed for ${file.absolutePath}: ${e.message}")
        }

        // 3. Try MediaStore Files delete
        if (!deleted || file.exists()) {
            try {
                val uri = android.provider.MediaStore.Files.getContentUri("external")
                val selection = "${android.provider.MediaStore.Files.FileColumns.DATA} = ?"
                val selectionArgs = arrayOf(file.absolutePath)
                application.contentResolver.delete(uri, selection, selectionArgs)
            } catch (e: Exception) {
                Log.e("LyricsUseCase", "ContentResolver delete failed for ${file.absolutePath}", e)
            }
        }

        try {
            MediaScannerConnection.scanFile(application, arrayOf(file.absolutePath), null, null)
        } catch (_: Exception) {}
    }

    fun saveLyrics(path: String, lyrics: String) {
        scope.launch(Dispatchers.IO) {
            musicRepository.upsertLyrics(LyricsOverride(PlatformUtils.normalizePath(path), lyrics))
            try {
                val musicFile = File(path)
                if (musicFile.exists()) {
                    val parentFolder = musicFile.parentFile
                    val lyricsDir = File(parentFolder, "lyrics")
                    val appLyricsDir = File(application.getExternalFilesDir(null), "lyrics")
                    if (!lyricsDir.exists()) lyricsDir.mkdirs()
                    if (appLyricsDir != null && !appLyricsDir.exists()) appLyricsDir.mkdirs()

                    val baseName = musicFile.nameWithoutExtension

                    // The writes below overwrite the old lyric, so nothing is
                    // deleted first. A `.txt` sidecar and an `.lrc` that this app
                    // did not write belong to the user and must survive a save.

                    // 1. Write .lrc file in 'lyrics' subfolder ONLY
                    val lrcFile = File(lyricsDir, "$baseName.lrc")
                    try {
                        lrcFile.writeText(lyrics)
                        LyricsFileRegistry.forApp(application).record(lrcFile.absolutePath)
                        // The file this save just wrote is the newest copy, so
                        // it must not read as "changed outside the app".
                        rememberStamp(PlatformUtils.normalizePath(path), lrcFile.lastModified())
                    } catch (e: Exception) {
                        Log.w("LyricsUseCase", "Could not write lyrics file ${lrcFile.absolutePath}", e)
                    }

                    // 2. Write backup copy in app external files dir
                    if (appLyricsDir != null) {
                        val backupLrcFile = File(appLyricsDir, "$baseName.lrc")
                        try {
                            backupLrcFile.writeText(lyrics)
                            LyricsFileRegistry.forApp(application).record(backupLrcFile.absolutePath)
                        } catch (e: Exception) {
                            Log.w("LyricsUseCase", "Could not write lyrics backup ${backupLrcFile.absolutePath}", e)
                        }
                    }

                    // 3. Embed lyrics directly into the physical audio file ID3 tag
                    try {
                        com.music.myusiq.utils.FileTagEditor.embedLyrics(musicFile, lyrics)
                    } catch (e: Exception) {
                        Log.e("LyricsUseCase", "Error embedding lyrics in audio tag", e)
                    }

                    MediaScannerConnection.scanFile(
                        application,
                        arrayOf(lrcFile.absolutePath),
                        null,
                        null
                    )
                }
            } catch (e: Exception) {
                Log.e("LyricsUseCase", "Error saving lyrics to disk", e)
            }
        }
    }

    /**
     * Removes the lyrics of one song. Only files the app wrote are deleted, and
     * `.txt` sidecar files are never touched. The database row and the embedded
     * lyric tag are cleared so the song shows no lyrics any more.
     */
    suspend fun deleteLyrics(path: String) = withContext(Dispatchers.IO) {
        val normalizedPath = PlatformUtils.normalizePath(path)
        musicRepository.upsertLyrics(LyricsOverride(normalizedPath, ""))
        try {
            val musicFile = File(path)
            if (musicFile.exists()) {
                val baseName = musicFile.nameWithoutExtension
                val parentFolder = musicFile.parentFile
                val appLyricsDir = File(application.getExternalFilesDir(null), "lyrics")
                val candidates = listOfNotNull(
                    parentFolder?.let { File(File(it, "lyrics"), "$baseName.lrc") },
                    parentFolder?.let { File(it, "$baseName.lrc") },
                    appLyricsDir?.let { File(it, "$baseName.lrc") },
                )
                deleteOwnedLyricFiles(candidates)
                stamps().edit().remove(normalizedPath).apply()
                com.music.myusiq.utils.FileTagEditor.embedLyrics(musicFile, "")
            }
        } catch (e: Exception) {
            Log.e("LyricsUseCase", "Error deleting lyrics from disk", e)
        }
    }

    /**
     * Deletes a lyric file only when this app wrote it. A sidecar `.lrc` from
     * another source, and every `.txt` file, is left alone.
     */
    private fun deleteOwnedLyricFiles(files: List<File>) {
        val registry = LyricsFileRegistry.forApp(application)
        val recorded = registry.recorded()
        files.forEach { file ->
            if (!file.exists() || !LyricsFileRegistry.isLyricFile(file.absolutePath)) return@forEach
            if (file.absolutePath !in recorded) {
                Log.d("LyricsUseCase", "Keeping a lyric file the app did not write: ${file.absolutePath}")
                return@forEach
            }
            deleteFileSafely(file)
            registry.forget(file.absolutePath)
        }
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
                musicRepository.upsertLyrics(LyricsOverride(PlatformUtils.normalizePath(song.path), ""))
                val musicFile = File(song.path)
                if (musicFile.exists()) {
                    com.music.myusiq.utils.FileTagEditor.embedLyrics(musicFile, "")
                }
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
                deleteFileSafely(file)
                registry.forget(ownedPath)
                deleted++
            }
        }
        deleted
    }

    suspend fun getSongsWithLyrics(songs: List<com.music.myusiq.domain.models.Song>): List<com.music.myusiq.domain.models.Song> {
        return withContext(Dispatchers.IO) {
            val overridesMap = musicRepository.getAllLyricsOverridesSync().associateBy { it.songPath.lowercase() }
            songs.filter { song ->
                val normPath = PlatformUtils.normalizePath(song.path).lowercase()
                val override = overridesMap[normPath]
                if (override != null) {
                    return@filter override.rawLyrics.isNotBlank()
                }

                try {
                    val musicFile = File(song.path)
                    if (musicFile.exists()) {
                        val parentFolder = musicFile.parentFile
                        val lyricsDir = File(parentFolder, "lyrics")
                        val appLyricsDir = File(application.getExternalFilesDir(null), "lyrics")
                        val baseName = musicFile.nameWithoutExtension
                        val lrcFile = File(lyricsDir, "$baseName.lrc")
                        val txtFile = File(lyricsDir, "$baseName.txt")
                        val sameLrc = File(parentFolder, "$baseName.lrc")
                        val sameTxt = File(parentFolder, "$baseName.txt")
                        val backupLrc = File(appLyricsDir, "$baseName.lrc")

                        val hasFile = (lrcFile.exists() && lrcFile.length() > 0) ||
                                (txtFile.exists() && txtFile.length() > 0) ||
                                (sameLrc.exists() && sameLrc.length() > 0) ||
                                (sameTxt.exists() && sameTxt.length() > 0) ||
                                (backupLrc.exists() && backupLrc.length() > 0)

                        if (hasFile) return@filter true

                        val embedded = com.music.myusiq.utils.FileTagEditor.extractLyrics(musicFile)
                        if (!embedded.isNullOrBlank()) return@filter true
                    }
                } catch (_: Exception) {}
                false
            }
        }
    }

    suspend fun searchLyricsOnline(title: String, artist: String): List<LyricsResponse> {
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

            // 3. ChartLyrics Search API
            val chartLyricsDeferred = async(Dispatchers.IO) {
                val chartResults = mutableListOf<LyricsResponse>()
                try {
                    val encodedArtist = URLEncoder.encode(artist, "UTF-8")
                    val encodedTitle = URLEncoder.encode(title, "UTF-8")
                    val url = URL("http://api.chartlyrics.com/apiv1.asmx/SearchLyricDirect?artist=$encodedArtist&song=$encodedTitle")
                    val connection = url.openConnection() as HttpURLConnection
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 4000
                    connection.readTimeout = 4000

                    if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                        val xml = connection.inputStream.bufferedReader().use { it.readText() }
                        val lyrics = xml.substringAfter("<Lyric>", "").substringBefore("</Lyric>").trim()
                        val trackName = xml.substringAfter("<LyricSong>", "").substringBefore("</LyricSong>").trim()
                        val artistName = xml.substringAfter("<LyricArtist>", "").substringBefore("</LyricArtist>").trim()
                        
                        if (lyrics.isNotBlank() && !lyrics.contains("Not found", ignoreCase = true)) {
                            chartResults.add(
                                LyricsResponse(
                                    lyricContent = lyrics,
                                    suggestedTitle = trackName.ifBlank { title },
                                    suggestedArtist = artistName.ifBlank { artist },
                                    suggestedAlbum = "",
                                    confidenceScore = 0.8f,
                                )
                            )
                        }
                    }
                    connection.disconnect()
                } catch (e: Exception) {
                    Log.e("LyricsUseCase", "Error searching ChartLyrics", e)
                }
                chartResults
            }

            val res1 = lrclibDeferred.await()
            val res2 = lyristDeferred.await()
            val res3 = chartLyricsDeferred.await()

            results.addAll(res1)
            results.addAll(res2)
            results.addAll(res3)

            results.distinctBy { it.lyricContent?.take(50) ?: it.suggestedTitle }
        }
    }

    suspend fun fetchLyricsOnline(title: String, artist: String): LyricsResponse? {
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
