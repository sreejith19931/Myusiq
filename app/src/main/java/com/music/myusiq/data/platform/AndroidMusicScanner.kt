package com.music.myusiq.data.platform

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.music.myusiq.utils.AppLog as Log
import android.widget.Toast
import androidx.core.net.toUri
import com.music.myusiq.R
import com.music.myusiq.data.MusicScanner
import com.music.myusiq.data.RawSong
import com.music.myusiq.utils.FolderPreferences
import com.music.myusiq.utils.PathNormalizer
import com.music.myusiq.utils.PlatformUtils
import com.music.myusiq.utils.ScanDepth
import com.music.myusiq.utils.SongIdentity
import com.music.myusiq.utils.TagValues
import com.music.myusiq.utils.YearParser
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "AndroidMusicScanner"

private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "flac", "wav", "aac", "ogg", "opus", "wma")

/**
 * The 10 second scan cache. It lives in its own object so that the folder
 * preference writers can drop it without depending on the scanner.
 */
internal object ScannerCache {
    @Volatile
    var songs: List<RawSong>? = null

    @Volatile
    var lastScanTimestamp = 0L

    const val TTL_MS = 10_000L

    fun invalidate() {
        songs = null
        lastScanTimestamp = 0L
    }
}

/**
 * Picks the title of a scanned row.
 *
 * MediaStore can return an empty title, a single space, or the literal
 * "track". `File(path).exists()` is not a reliable check either: under
 * scoped storage a MediaStore path can be unreadable even when the file is
 * there. So the order is: MediaStore title, MediaStore display name, the
 * file name from the path, the last path segment, then "Unknown title".
 * The result is never blank.
 */
internal object ScanTitles {
    private val junkTitles = setOf("track", "audio", "unknown", "<unknown>", "untitled")

    fun resolve(rawTitle: String?, displayName: String?, path: String?): String {
        val title = rawTitle?.trim().orEmpty()
        if (title.isNotEmpty() && title.lowercase() !in junkTitles) return title

        val fromDisplayName = displayName
            ?.trim()
            .orEmpty()
            .substringAfterLast('/')
            .substringBeforeLast('.')
            .trim()
        if (fromDisplayName.isNotEmpty()) return fromDisplayName

        val fromPath = path
            ?.substringAfterLast('/')
            .orEmpty()
            .substringBeforeLast('.')
            .trim()
        if (fromPath.isNotEmpty()) return fromPath

        return "Unknown Title"
    }
}

class AndroidMusicScanner(private val context: Context) : MusicScanner {
    private val folderPreferences = FolderPreferences(context)
    private val extraTagStore by lazy {
        runCatching { ExtraTagStore(File(context.cacheDir, "tag_extras_cache.txt")) }.getOrNull()
    }

    companion object {
        /** Kept for existing callers; the cache itself lives in [ScannerCache]. */
        fun invalidateCache() = ScannerCache.invalidate()

        /** Set once per process, so a partial scan does not toast on every refresh. */
        @Volatile
        private var partialScanNoticeShown = false
    }

    override suspend fun scanAllSongs(deep: Boolean): List<RawSong> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = ScannerCache.songs
        if (cached != null && (now - ScannerCache.lastScanTimestamp < ScannerCache.TTL_MS)) {
            return@withContext cached
        }

        val songs = mutableListOf<RawSong>()

        // GENRE only exists in the audio collection on API 30+; including it
        // unconditionally throws 'invalid column' and kills the whole scan on
        // Android 8/9, silently falling back to the slow file scan.
        val projection = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.SIZE,
        )
        projection.add(MediaStore.Audio.Media.DISPLAY_NAME)
        // YEAR is the tag year the media store indexed (ID3 TYER/TDRC, Vorbis
        // DATE, MP4 year). Without this column every song had no year at all.
        projection.add(MediaStore.Audio.Media.YEAR)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            projection.add(MediaStore.Audio.Media.GENRE)
        }
        val selection = "${MediaStore.Audio.Media.SIZE} > 0"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} ASC"

        // One query on the external audio collection. The old code also added
        // getContentUri("external"), which is the same URI, so distinct()
        // always dropped it.
        val targetUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        // Newer MediaStore builds index album artist, composer, track and disc;
        // the query is optional because older builds reject unknown columns.
        val storeExtras = runCatching { readStoreExtras(targetUri) }.getOrDefault(emptyMap())
        var mediaStoreQueryFailed = false
        try {
            context.contentResolver.query(targetUri, projection.toTypedArray(), selection, null, sortOrder)?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val dataColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val albumIdColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val albumColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val dateAddedColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val displayNameColumn = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val yearColumn = cursor.getColumnIndex(MediaStore.Audio.Media.YEAR)
                val genreColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    cursor.getColumnIndex(MediaStore.Audio.Media.GENRE)
                } else -1

                while (cursor.moveToNext()) {
                    val path = cursor.getString(dataColumn) ?: continue
                    val id = cursor.getLong(idColumn)
                    val rawTitle = cursor.getString(titleColumn)
                    val displayName = if (displayNameColumn >= 0) cursor.getString(displayNameColumn) else null
                    var artist = cursor.getString(artistColumn) ?: ""
                    val duration = cursor.getInt(durationColumn)
                    val albumId = cursor.getLong(albumIdColumn)
                    var album = cursor.getString(albumColumn) ?: ""
                    val genre = if (genreColumn >= 0) cursor.getString(genreColumn) ?: "" else ""
                    val dateAdded = cursor.getLong(dateAddedColumn)
                    val size = cursor.getLong(sizeColumn)
                    // The store gives 0 for "no year"; keep that out of the library
                    // instead of showing a real year 0.
                    val rawYear = if (yearColumn >= 0 && !cursor.isNull(yearColumn)) {
                        cursor.getInt(yearColumn)
                    } else 0
                    val year = YearParser.parse(rawYear.toString())?.toString()

                    // Never store a blank title: an empty row shows art and
                    // artist with nothing beside them.
                    val title = ScanTitles.resolve(rawTitle, displayName, path)

                    // Store an empty value, never a made-up name. A search for
                    // "Unknown Artist" used to find every untagged track, and a
                    // tag edited later looked different from the scan row. The
                    // display layer labels an empty value with the right string.
                    if (artist.equals("<unknown>", ignoreCase = true)) artist = ""
                    if (album.equals("<unknown>", ignoreCase = true)) album = ""

                    val fallback = ExtraTagReader.readCached(
                        path, size, File(path).lastModified(), artist, genre, extraTagStore,
                    )
                    val extra = storeExtras[id]
                    songs.add(
                        RawSong(
                            id = id,
                            title = title,
                            artist = artist,
                            path = path,
                            duration = duration,
                            albumId = albumId,
                            album = album,
                            genre = genre,
                            dateAdded = dateAdded,
                            size = size,
                            year = year,
                            albumArtist = extra?.albumArtist?.takeIf { it.isNotEmpty() }
                                ?: fallback.albumArtist,
                            extraArtists = fallback.extraArtists,
                            extraGenres = fallback.extraGenres,
                            trackNumber = extra?.trackNumber?.takeIf { it > 0 } ?: fallback.trackNumber,
                            discNumber = extra?.discNumber?.takeIf { it > 0 } ?: fallback.discNumber,
                            composer = extra?.composer?.takeIf { it.isNotEmpty() } ?: fallback.composer,
                        )
                    )
                }
            }
        } catch (e: Exception) {
            mediaStoreQueryFailed = true
            Log.e(TAG, "Error scanning songs via MediaStore URI $targetUri", e)
        }

        val scannedPaths = songs.asSequence()
            .map { PlatformUtils.normalizePath(it.path).lowercase() }
            .toMutableSet()

        // Targeted file walk for folders MediaStore may not cover fully:
        // newly copied files in Music/ or Download/ are not indexed at once,
        // and selected document trees or removable volumes often hold audio
        // the media database never sees. The walk skips a file that MediaStore
        // already returned (per file, not per folder): the old per-folder skip
        // hid every unindexed file in a folder that had at least one indexed
        // song.
        try {
            val storageRoots = mutableListOf<java.io.File>()

            val allowedUris = getAllowedFolderUris()
            if (allowedUris.isNotEmpty()) {
                allowedUris.forEach { path ->
                    val f = java.io.File(path)
                    if (f.exists() && f.isDirectory) storageRoots.add(f)
                }
            }

            val extDir = Environment.getExternalStorageDirectory()
            if (extDir != null && extDir.exists()) {
                listOf(
                    Environment.DIRECTORY_MUSIC,
                    Environment.DIRECTORY_DOWNLOADS,
                    Environment.DIRECTORY_PODCASTS,
                    Environment.DIRECTORY_RINGTONES,
                    "Audiobooks",
                    "Music",
                    "Download",
                    "Podcasts",
                    "Ringtones"
                ).forEach { dirName ->
                    try {
                        val dir = java.io.File(extDir, dirName)
                        if (dir.exists() && dir.isDirectory) storageRoots.add(dir)
                    } catch (_: Exception) {}
                }
            }

            // Broader roots first, so an allowed tree that contains Music/ or
            // Download/ is walked once and the nested default roots are skipped.
            val rootsToWalk = ScanWalkPolicy.planRoots(storageRoots) { path ->
                PlatformUtils.normalizePath(path).lowercase().trimEnd('/')
            }
            for (root in rootsToWalk) {
                root.walkTopDown()
                    .onEnter { dir ->
                        val name = dir.name
                        !name.startsWith(".") && !name.equals("Android", ignoreCase = true)
                    }
                    // No depth cap: Music/Artist/Album/Disc/track.mp3 is
                    // four levels deep and was lost with maxDepth(3).
                    .forEach { file ->
                        try {
                            if (file.isFile && file.length() > 0 && file.extension.lowercase() in AUDIO_EXTENSIONS) {
                                val normPath = PlatformUtils.normalizePath(file.absolutePath)
                                if (ScanWalkPolicy.isNewFile(normPath, scannedPaths)) {
                                    scannedPaths.add(normPath.lowercase())
                                    // Same id rule as PlaylistTrackResolver: hash the
                                    // normalised path so aliases match.
                                    val tags = readFileTags(file)
                                    val songId = PathNormalizer.canonicalId(normPath)

                                    val raw = RawSong(
                                        id = songId,
                                        title = ScanTitles.resolve(tags.title, file.name, normPath),
                                        artist = tags.artist,
                                        path = normPath,
                                        duration = tags.durationMs,
                                        albumId = 0L,
                                        album = tags.album,
                                        genre = tags.genre,
                                        dateAdded = file.lastModified() / 1000,
                                        size = file.length(),
                                        year = tags.year,
                                        albumArtist = tags.albumArtist,
                                        extraArtists = tags.extraArtists,
                                        extraGenres = tags.extraGenres,
                                        trackNumber = tags.trackNumber,
                                        discNumber = tags.discNumber,
                                        composer = tags.composer,
                                    )
                                    songs.add(raw)
                                }
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Cannot read ${file.absolutePath}: ${e.message}")
                        }
                    }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error during targeted file system scan: ${e.message}")
        }

        // Whitelisted SAF trees are scanned on every scan, not only deep ones:
        // SAF-only tracks have no MediaStore path, so gating them behind
        // deep=true made them vanish from normal refreshes and cache-expiry
        // scans. `deep` stays reserved for the broad filesystem walk.
        val unreadableFolders = mutableSetOf<String>()
        try {
            for (uriString in getAllowedTreeUris()) {
                if (uriString.startsWith("content://")) {
                    try {
                        val treeUri = uriString.toUri()
                        val docDir = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, treeUri)
                        if (docDir != null) {
                            scanDocFileRecursive(docDir, songs, scannedPaths, unreadableFolders)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error scanning content URI tree $uriString", e)
                        unreadableFolders.add(uriString)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error during content URI scan: ${e.message}")
        }

        if (unreadableFolders.isNotEmpty()) {
            Log.w(TAG, "${unreadableFolders.size} folder(s) could not be read: $unreadableFolders")
            noticePartialScan(unreadableFolders.size)
        }

        // One row per file. MediaStore and the walk can report the same file,
        // and a file can be listed twice under two media ids.
        runCatching { extraTagStore?.save() }

        // One row per file. MediaStore and the walk can report the same file,
        // and a file can be listed twice under two media ids.
        val unique = SongIdentity.dedupe(songs)
        if (mediaStoreQueryFailed && unique.isEmpty()) {
            // A failed provider/cursor query must not replace the library with
            // an empty cached result. Keep the last good list and let the next
            // refresh retry the query.
            Log.w(TAG, "MediaStore query failed; keeping the previous library cache instead of caching an empty list")
            return@withContext cached ?: unique
        }
        ScannerCache.songs = unique
        ScannerCache.lastScanTimestamp = System.currentTimeMillis()
        unique
    }

    /**
     * Optional second MediaStore pass for the richer columns. Returns an empty
     * map when this Android build does not have the columns.
     */
    private fun readStoreExtras(targetUri: android.net.Uri): Map<Long, ExtraTagFields> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyMap()
        val out = HashMap<Long, ExtraTagFields>()
        try {
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.AudioColumns.TRACK,
                MediaStore.MediaColumns.ALBUM_ARTIST,
                MediaStore.MediaColumns.COMPOSER,
                MediaStore.MediaColumns.DISC_NUMBER,
            )
            val selection = "${MediaStore.Audio.Media.SIZE} > 0"
            context.contentResolver.query(targetUri, projection, selection, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Audio.Media._ID)
                val trackCol = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.TRACK)
                val albumArtistCol = cursor.getColumnIndex(MediaStore.MediaColumns.ALBUM_ARTIST)
                val composerCol = cursor.getColumnIndex(MediaStore.MediaColumns.COMPOSER)
                val discCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISC_NUMBER)
                if (idCol < 0 || trackCol < 0 || albumArtistCol < 0 || composerCol < 0 || discCol < 0) {
                    return emptyMap()
                }
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    fun text(col: Int): String =
                        if (col >= 0 && !cursor.isNull(col)) cursor.getString(col)?.trim().orEmpty() else ""
                    fun number(col: Int): Int =
                        if (col >= 0 && !cursor.isNull(col)) cursor.getInt(col) else 0
                    out[id] = ExtraTagFields(
                        albumArtist = text(albumArtistCol),
                        composer = text(composerCol),
                        trackNumber = number(trackCol).coerceAtLeast(0),
                        discNumber = number(discCol).coerceAtLeast(0),
                    )
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "MediaStore richer columns not available: ${e.message}")
            return emptyMap()
        }
        return out
    }

    /** The tags of one audio file, read once and released at once. */
    private data class FileTags(
        val title: String? = null,
        val artist: String = "",
        val album: String = "",
        val genre: String = "",
        val durationMs: Int = 0,
        val year: String? = null,
        val albumArtist: String = "",
        val extraArtists: String = "",
        val extraGenres: String = "",
        val trackNumber: Int = 0,
        val discNumber: Int = 0,
        val composer: String = "",
    )

    private fun readFileTags(file: File): FileTags {
        if (!file.exists() || !file.canRead()) return FileTags()
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            fun meta(key: Int): String? = retriever.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
            val artist = meta(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: meta(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).orEmpty()
            val genre = meta(MediaMetadataRetriever.METADATA_KEY_GENRE).orEmpty()
            val extra = ExtraTagReader.read(file, artist, genre)
            FileTags(
                title = meta(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = artist,
                album = meta(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty(),
                genre = genre,
                durationMs = meta(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.toInt() ?: 0,
                year = YearParser.parse(meta(MediaMetadataRetriever.METADATA_KEY_YEAR))?.toString(),
                albumArtist = meta(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                    ?: extra.albumArtist,
                extraArtists = extra.extraArtists,
                extraGenres = extra.extraGenres,
                trackNumber = TagValues.parseNumber(
                    meta(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER),
                ).takeIf { it > 0 } ?: extra.trackNumber,
                discNumber = TagValues.parseNumber(
                    meta(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER),
                ).takeIf { it > 0 } ?: extra.discNumber,
                composer = meta(MediaMetadataRetriever.METADATA_KEY_COMPOSER) ?: extra.composer,
            )
        } catch (e: Exception) {
            Log.w(TAG, "Cannot read the tags of ${file.name}: ${e.message}")
            FileTags()
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** The tags of one document, read through its content URI. */
    private fun readDocumentTags(uri: android.net.Uri): FileTags {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            fun meta(key: Int): String? = retriever.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
            val artist = meta(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: meta(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).orEmpty()
            FileTags(
                title = meta(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = artist,
                album = meta(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty(),
                genre = meta(MediaMetadataRetriever.METADATA_KEY_GENRE).orEmpty(),
                durationMs = meta(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.toInt() ?: 0,
                year = YearParser.parse(meta(MediaMetadataRetriever.METADATA_KEY_YEAR))?.toString(),
                albumArtist = meta(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).orEmpty(),
                trackNumber = TagValues.parseNumber(
                    meta(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER),
                ),
                discNumber = TagValues.parseNumber(
                    meta(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER),
                ),
                composer = meta(MediaMetadataRetriever.METADATA_KEY_COMPOSER).orEmpty(),
            )
        } catch (e: Exception) {
            Log.w(TAG, "Cannot read the tags of $uri: ${e.message}")
            FileTags()
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** Walks a folder tree six levels deep and calls [onAudioFile] for each audio file. */
    private fun walkAudioFiles(dir: File, depth: Int = 0, onAudioFile: (File) -> Unit) {
        if (!ScanDepth.mayEnter(depth)) return
        val entries = try {
            dir.listFiles() ?: return
        } catch (e: Exception) {
            Log.w(TAG, "Cannot list ${dir.absolutePath}: ${e.message}")
            return
        }
        for (entry in entries) {
            val name = entry.name
            if (name.startsWith(".") || name.equals("Android", ignoreCase = true)) continue
            if (entry.isDirectory) {
                walkAudioFiles(entry, depth + 1, onAudioFile)
            } else if (entry.isFile && entry.length() > 0 &&
                entry.extension.lowercase() in AUDIO_EXTENSIONS
            ) {
                onAudioFile(entry)
            }
        }
    }

    /** Tells the user once per process that some folders were skipped. */
    private fun noticePartialScan(folderCount: Int) {
        if (partialScanNoticeShown) return
        partialScanNoticeShown = true
        Handler(Looper.getMainLooper()).post {
            try {
                val message = context.resources.getQuantityString(
                    R.plurals.scan_unreadable_folders,
                    folderCount,
                    folderCount
                )
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
                // A missing activity or a destroyed context must not break the scan.
            }
        }
    }

    private fun scanDocFileRecursive(
        dir: androidx.documentfile.provider.DocumentFile,
        songs: MutableList<RawSong>,
        scannedPaths: MutableSet<String>,
        unreadableFolders: MutableSet<String>,
        depth: Int = 0,
    ) {
        if (!ScanDepth.mayEnter(depth)) return
        val entries = try {
            dir.listFiles()
        } catch (e: Exception) {
            // One unreadable folder used to end the whole walk.
            Log.w(TAG, "Cannot list folder ${dir.uri}", e)
            unreadableFolders.add(dir.uri.toString())
            return
        }

        for (file in entries) {
            try {
                if (file.isDirectory) {
                    scanDocFileRecursive(file, songs, scannedPaths, unreadableFolders, depth + 1)
                    continue
                }
                if (!file.isFile) continue

                val name = file.name ?: ""
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext !in AUDIO_EXTENSIONS) continue

                val length = try {
                    file.length()
                } catch (_: Exception) {
                    0L
                }
                if (length <= 0L) continue

                val uri = file.uri
                val rawUri = uri.toString()
                val normPath = PlatformUtils.normalizePath(rawUri)
                if (normPath.lowercase() !in scannedPaths) {
                    scannedPaths.add(normPath.lowercase())
                    // The path keeps its content:// scheme, and the id comes from
                    // the same canonical hash the playlist resolver uses.
                    val tags = readDocumentTags(uri)
                    val songId = PathNormalizer.canonicalId(normPath)
                    val raw = RawSong(
                        id = songId,
                        title = ScanTitles.resolve(tags.title, name, normPath),
                        artist = tags.artist,
                        path = normPath,
                        duration = tags.durationMs,
                        albumId = 0L,
                        album = tags.album,
                        genre = tags.genre,
                        dateAdded = file.lastModified() / 1000,
                        size = length,
                        year = tags.year,
                        albumArtist = tags.albumArtist,
                        extraArtists = tags.extraArtists,
                        extraGenres = tags.extraGenres,
                        trackNumber = tags.trackNumber,
                        discNumber = tags.discNumber,
                        composer = tags.composer,
                    )
                    songs.add(raw)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Cannot read entry in ${dir.uri}", e)
                unreadableFolders.add(dir.uri.toString())
            }
        }
    }

    override fun getBlacklistedFolderPaths(): Set<String> {
        val paths = folderPreferences.getBlacklistedFolderPaths()
            .asSequence()
            // Normalize case: stored entries keep the original discovered-path
            // casing while the repository filters against lowercased parents,
            // so "/storage/emulated/0/Music" would silently never match
            // "/storage/emulated/0/music".
            .map { PlatformUtils.normalizePath(it).trimEnd('/').lowercase() }
            .toMutableSet()
        if (folderPreferences.isExcludeVoiceNotesEnabled()) {
            paths.addAll(listOf("voice recorder", "sound recorder", "voice notes", "recordings"))
        }
        if (folderPreferences.isExcludeMessagingEnabled()) {
            paths.addAll(listOf("whatsapp audio", "whatsapp voice notes", "telegram audio", "telegram documents"))
        }
        if (folderPreferences.isExcludeRingtonesEnabled()) {
            paths.addAll(listOf("ringtones", "notifications", "alarms"))
        }
        return paths
    }

    /**
     * Filesystem paths from the whitelist, normalized and lowercased. Kept
     * separate from SAF tree URIs so a provider's case-sensitive document id
     * is never treated as a filesystem path.
     */
    fun getAllowedFolderPaths(): Set<String> {
        val paths = mutableSetOf<String>()
        for (entry in folderPreferences.getAllowedFolderUris()) {
            try {
                val isPath = entry.startsWith("/") || entry.startsWith("file:") || !entry.contains(":")
                if (!isPath) continue
                val allowedPath = if (entry.startsWith("file:")) entry.toUri().path ?: "" else entry
                val normalized = PlatformUtils.normalizePath(allowedPath).lowercase()
                if (normalized.isNotEmpty()) paths.add(normalized)
            } catch (e: Exception) {
                Log.e(TAG, "Error pre-processing allowed folder: $entry", e)
            }
        }
        return paths
    }

    /**
     * SAF / content tree URIs from the whitelist. Provider-specific parts are
     * kept in their original case; only the path is normalized.
     */
    fun getAllowedTreeUris(): Set<String> {
        val trees = mutableSetOf<String>()
        for (entry in folderPreferences.getAllowedFolderUris()) {
            try {
                val isPath = entry.startsWith("/") || entry.startsWith("file:") || !entry.contains(":")
                if (isPath) continue
                val normalizedUri = PlatformUtils.normalizePath(entry)
                if (normalizedUri.isNotEmpty()) trees.add(normalizedUri)
            } catch (e: Exception) {
                Log.e(TAG, "Error pre-processing allowed folder URI: $entry", e)
            }
        }
        return trees
    }

    /**
     * The union of filesystem paths and SAF tree URIs for repository folder
     * matching. A tree id is only ever resolved to a real filesystem folder on
     * its own volume (primary or `/storage/<volumeId>`) and only when that
     * folder exists; a guessed primary-storage path is never added.
     */
    override fun getAllowedFolderUris(): Set<String> {
        val result = getAllowedFolderPaths().toMutableSet()
        result.addAll(getAllowedTreeUris())
        for (uriString in getAllowedTreeUris()) {
            try {
                val uri = uriString.toUri()
                if (DocumentsContract.isTreeUri(uri)) {
                    resolveTreeFolder(uri)?.let { result.add(PlatformUtils.normalizePath(it.absolutePath).lowercase()) }
                } else if (!uriString.startsWith("content://")) {
                    val path = uri.path
                    if (!path.isNullOrEmpty()) {
                        val normalizedPath = PlatformUtils.normalizePath(path).lowercase()
                        if (normalizedPath.isNotEmpty()) result.add(normalizedPath)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error resolving allowed tree: $uriString", e)
            }
        }
        return result
    }

    /**
     * Maps `primary:Music` to the primary external storage folder and
     * `<volumeId>:Music` to `/storage/<volumeId>/Music`. Other tree ids
     * (Downloads providers, non-storage documents) have no filesystem path.
     */
    private fun resolveTreeFolder(uri: android.net.Uri): File? {
        val treeId = DocumentsContract.getTreeDocumentId(uri)
        if (!treeId.contains(":")) return null
        val volumeId = treeId.substringBefore(":").trim()
        val relativePath = treeId.substringAfter(":").trim()
        if (volumeId.isEmpty()) return null
        val base = if (volumeId.equals("primary", ignoreCase = true)) {
            try { Environment.getExternalStorageDirectory() } catch (_: Exception) { null }
        } else {
            File("/storage", volumeId)
        } ?: return null
        val candidate = if (relativePath.isBlank()) base else File(base, relativePath)
        return candidate.takeIf { it.exists() && it.isDirectory }
    }

    override fun toggleFolderBlacklist(path: String, isIncluded: Boolean) {
        folderPreferences.toggleFolderBlacklist(path, isIncluded)
    }

    override fun addAllowedFolderUri(path: String) {
        folderPreferences.addAllowedFolderUri(path)
    }
}
