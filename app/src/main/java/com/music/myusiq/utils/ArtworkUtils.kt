package com.music.myusiq.utils

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.music.myusiq.utils.AppLog as Log
import org.jaudiotagger.audio.AudioFileIO
import java.io.File

object ArtworkUtils {

    fun isGenericAlbum(albumName: String): Boolean {
        return YouTubeTitleCleaner.isGenericAlbumName(albumName)
    }

    private fun getPublicBackupDir(): File? {
        val dirs = listOfNotNull(
            try { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) } catch (_: Exception) { null },
            try { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS) } catch (_: Exception) { null },
            try { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC) } catch (_: Exception) { null },
            try { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES) } catch (_: Exception) { null }
        )
        for (dir in dirs) {
            try {
                val myusiqDir = File(dir, ".myusiq_backup/artwork")
                if (!myusiqDir.exists()) {
                    val legacyDir = File(dir, ".rhythm_backup/artwork")
                    if (legacyDir.exists()) return legacyDir
                    myusiqDir.mkdirs()
                }
                if (myusiqDir.exists()) return myusiqDir
            } catch (_: Exception) {}
        }
        return null
    }

    private fun savePublicMediaStoreImage(context: Context, filename: String, bytes: ByteArray) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && bytes.isNotEmpty()) {
            try {
                val resolver = context.contentResolver
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/.myusiq_backup/artwork")
                }

                val projection = arrayOf(MediaStore.MediaColumns._ID)
                val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
                val selectionArgs = arrayOf(filename, "%${Environment.DIRECTORY_PICTURES}/.myusiq_backup%")
                val queryUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

                var existingUri: Uri? = null
                resolver.query(queryUri, projection, selection, selectionArgs, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                        existingUri = ContentUris.withAppendedId(queryUri, id)
                    }
                }

                val targetUri = existingUri ?: resolver.insert(queryUri, contentValues)
                if (targetUri != null) {
                    resolver.openOutputStream(targetUri, "rwt")?.use { output ->
                        output.write(bytes)
                        output.flush()
                    }
                }
            } catch (e: Exception) {
                Log.d("ArtworkUtils", "Failed to save public MediaStore image: ${e.message}")
            }
        }
    }

    /**
     * Removes this app's copy of a cover from the public MediaStore images
     * folder. The public copy is a backup only: it must never be read back as
     * a source, otherwise a cover the user removed would return after a cache
     * clear. Only rows inside the app's own backup folder are touched.
     */
    private fun deletePublicMediaStoreImage(context: Context, filename: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val resolver = context.contentResolver
                val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND (" +
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR " +
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?)"
                val selectionArgs = arrayOf(
                    filename,
                    "%${Environment.DIRECTORY_PICTURES}/.myusiq_backup%",
                    "%${Environment.DIRECTORY_PICTURES}/.rhythm_backup%",
                )
                resolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, selection, selectionArgs)
            } catch (e: Exception) {
                Log.d("ArtworkUtils", "Failed to delete public MediaStore image: ${e.message}")
            }
        }
    }

    private val memoryArtworkFileCache = java.util.concurrent.ConcurrentHashMap<String, File>()
    private val NULL_FILE_SENTINEL = File("")

    fun invalidateMemoryArtworkCache() {
        memoryArtworkFileCache.clear()
    }

    /**
     * Album-level cover file name. The album artist is part of the key so two
     * different albums that share a name (e.g. "Greatest Hits") never share one
     * cached cover. A blank album artist keeps the legacy album-only name.
     */
    private fun albumKeyName(albumName: String, albumArtist: String = ""): String? {
        if (isGenericAlbum(albumName)) return null
        val name = albumName.trim().lowercase()
        val artist = albumArtist.trim().lowercase()
        val hash = if (artist.isEmpty()) name.hashCode() else "$name|$artist".hashCode()
        return "album_$hash.jpg"
    }

    /** Album-only key used by older builds, read once to migrate old covers. */
    private fun legacyAlbumKeyName(albumName: String): String? {
        if (isGenericAlbum(albumName)) return null
        return "album_${albumName.trim().lowercase().hashCode()}.jpg"
    }

    /** Wait-free replacement: write a sibling temp file, then rename it over the target. */
    private fun writeBytesAtomic(file: File, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val dir = file.parentFile
        if (dir != null && !dir.exists()) dir.mkdirs()
        val tmp = File(dir, "${file.name}.tmp")
        try {
            tmp.writeBytes(bytes)
            if (file.exists() && !file.delete()) {
                // Fall through: rename may still replace on some filesystems.
            }
            if (!tmp.renameTo(file)) {
                file.writeBytes(bytes)
                tmp.delete()
            }
        } catch (e: Exception) {
            try { tmp.delete() } catch (_: Exception) {}
            throw e
        }
    }

    /** Copies a legacy album-only cover to its artist-aware key once. */
    private fun adoptLegacyAlbumFile(cacheDir: File, albumName: String, albumArtist: String, name: String): File? {
        if (albumArtist.isBlank()) return null
        val legacy = legacyAlbumKeyName(albumName) ?: return null
        if (legacy == name) return null
        val legacyFile = File(cacheDir, legacy)
        if (!legacyFile.exists() || legacyFile.length() <= 0) return null
        return try {
            val bytes = legacyFile.readBytes()
            writeBytesAtomic(File(cacheDir, name), bytes)
            File(cacheDir, name).takeIf { it.exists() && it.length() > 0 }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Drops stale quick-lookup results (including negative entries) whenever the
     * slow path finds a cover that the quick lookup had missed.
     */
    private fun rememberArtwork(file: File): File {
        invalidateMemoryArtworkCache()
        return file
    }

    /**
     * Cache signature for a Glide artwork load. The cached cover file keeps the
     * same path when it is replaced (songId/hash/album keys), so the file's
     * size and modification time must be part of the key. Otherwise Glide's
     * disk cache keeps serving the old picture after a metadata fix, even
     * across restarts when the in-memory refresh timestamps are reset.
     */
    fun artworkSignature(file: File?, refreshStamp: Long = 0L): String {
        return if (file != null && file.exists()) {
            "$refreshStamp:${file.length()}:${file.lastModified()}"
        } else {
            refreshStamp.toString()
        }
    }

    private val artworkRefreshStamps = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Remembers that a track's cover changed so every artwork surface (lists,
     * playlists, lyrics, widget, player) can sign its Glide request. Returns
     * the new stamp; repeated updates in the same millisecond stay distinct.
     */
    fun recordArtworkRefresh(songPath: String, songId: Long = 0L): Long {
        val keys = buildList {
            if (songPath.isNotBlank()) add(PlatformUtils.normalizePath(songPath))
            if (songId > 0L) add(songId.toString())
        }
        var stamp = System.currentTimeMillis()
        for (key in keys) {
            val previous = artworkRefreshStamps[key] ?: 0L
            if (stamp <= previous) stamp = previous + 1
        }
        for (key in keys) artworkRefreshStamps[key] = stamp
        return stamp
    }

    fun refreshStampFor(songPath: String, songId: Long = 0L): Long {
        if (songPath.isNotBlank()) {
            artworkRefreshStamps[PlatformUtils.normalizePath(songPath)]?.let { return it }
        }
        if (songId > 0L) {
            artworkRefreshStamps[songId.toString()]?.let { return it }
        }
        return 0L
    }

    fun artworkSignature(file: File?, songPath: String, songId: Long = 0L): String =
        artworkSignature(file, refreshStampFor(songPath, songId))

    fun getQuickArtworkFile(
        context: Context,
        songId: Long,
        songPath: String,
        albumName: String = "",
        albumArtist: String = "",
    ): File? {
        val cacheKey = "$songId|${songPath.hashCode()}|$albumName|$albumArtist"
        val cached = memoryArtworkFileCache[cacheKey]
        if (cached != null) {
            if (cached === NULL_FILE_SENTINEL) return null
            // A cached file can vanish (cache clear/prune) or be replaced; never
            // hand out a stale entry without checking it is still a real cover.
            if (cached.exists() && cached.length() > 0) return cached
            memoryArtworkFileCache.remove(cacheKey, cached)
        }

        val cacheDir = File(context.filesDir, "artwork_cache")
        val idFile = File(cacheDir, "$songId.jpg")
        if (idFile.exists() && idFile.length() > 0) {
            memoryArtworkFileCache[cacheKey] = idFile
            return idFile
        }

        val normPath = PlatformUtils.normalizePath(songPath)
        if (normPath.isNotBlank()) {
            val hashFile = File(cacheDir, "${normPath.hashCode()}.jpg")
            if (hashFile.exists() && hashFile.length() > 0) {
                memoryArtworkFileCache[cacheKey] = hashFile
                return hashFile
            }

            val hashLowerFile = File(cacheDir, "${normPath.lowercase().hashCode()}.jpg")
            if (hashLowerFile.exists() && hashLowerFile.length() > 0) {
                memoryArtworkFileCache[cacheKey] = hashLowerFile
                return hashLowerFile
            }
        }

        val albumKey = albumKeyName(albumName, albumArtist)
        if (albumKey != null) {
            val albumFile = File(cacheDir, albumKey)
            if (albumFile.exists() && albumFile.length() > 0) {
                memoryArtworkFileCache[cacheKey] = albumFile
                return albumFile
            }
            // Older builds shared one file per album name; read it until the
            // slow path migrates it to the artist-aware key.
            val legacyFile = legacyAlbumKeyName(albumName)?.let { File(cacheDir, it) }
            if (legacyFile != null && legacyFile.exists() && legacyFile.length() > 0) {
                memoryArtworkFileCache[cacheKey] = legacyFile
                return legacyFile
            }
        }

        memoryArtworkFileCache[cacheKey] = NULL_FILE_SENTINEL
        return null
    }

    fun getArtworkFile(
        context: Context,
        songId: Long,
        songPath: String,
        albumName: String = "",
        albumArtist: String = "",
    ): File? {
        val cacheDir = File(context.filesDir, "artwork_cache")
        val idFile = File(cacheDir, "$songId.jpg")
        if (idFile.exists() && idFile.length() > 0) return rememberArtwork(idFile)

        val normPath = PlatformUtils.normalizePath(songPath)
        val hashFile = File(cacheDir, "${normPath.hashCode()}.jpg")
        if (hashFile.exists() && hashFile.length() > 0) return rememberArtwork(hashFile)

        val hashLowerFile = File(cacheDir, "${normPath.lowercase().hashCode()}.jpg")
        if (hashLowerFile.exists() && hashLowerFile.length() > 0) return rememberArtwork(hashLowerFile)

        val albumKey = albumKeyName(albumName, albumArtist)
        if (albumKey != null) {
            val albumFile = File(cacheDir, albumKey)
            if (albumFile.exists() && albumFile.length() > 0) return rememberArtwork(albumFile)
            adoptLegacyAlbumFile(cacheDir, albumName, albumArtist, albumKey)?.let { return rememberArtwork(it) }
        }

        // 1. Check persistent external/public artwork backup directories (including album-level backups)
        val extBackupDir = File(context.getExternalFilesDir(null), "artwork_backup")
        val publicBackupDir = getPublicBackupDir()
        val legacyAlbumKey = legacyAlbumKeyName(albumName)

        val backupFiles = listOfNotNull(
            File(extBackupDir, "${normPath.hashCode()}.jpg"),
            albumKey?.let { File(extBackupDir, it) },
            legacyAlbumKey?.takeIf { it != albumKey }?.let { File(extBackupDir, it) },
            if (publicBackupDir != null) File(publicBackupDir, "${normPath.hashCode()}.jpg") else null,
            if (publicBackupDir != null) albumKey?.let { File(publicBackupDir, it) } else null,
            if (publicBackupDir != null) legacyAlbumKey?.takeIf { it != albumKey }?.let { File(publicBackupDir, it) } else null,
        )

        for (backupFile in backupFiles) {
            if (backupFile.exists() && backupFile.length() > 0) {
                try {
                    if (!cacheDir.exists()) cacheDir.mkdirs()
                    val bytes = backupFile.readBytes()
                    writeBytesAtomic(idFile, bytes)
                    writeBytesAtomic(hashFile, bytes)
                    if (albumKey != null) {
                        val albumFile = File(cacheDir, albumKey)
                        if (!albumFile.exists()) writeBytesAtomic(albumFile, bytes)
                    }
                    invalidateMemoryArtworkCache()
                    return idFile
                } catch (_: Exception) {}
            }
        }

        // 2. Extract the embedded cover. Try the MediaStore content URI
        // first (works with scoped storage even when the raw path is not
        // readable), then the path or SAF URI, then the tag reader.
        if (normPath.isNotBlank() || songId > 0) {
            val picture = readEmbeddedArtworkBytes(context, songId, normPath)
            if (picture != null && picture.isNotEmpty()) {
                try {
                    if (!cacheDir.exists()) cacheDir.mkdirs()
                    writeBytesAtomic(idFile, picture)
                    writeBytesAtomic(hashFile, picture)

                    if (albumKey != null) {
                        try {
                            writeBytesAtomic(File(cacheDir, albumKey), picture)
                        } catch (_: Exception) {}
                    }

                    // Save backup copy in external and public dirs
                    try {
                        if (!extBackupDir.exists()) extBackupDir.mkdirs()
                        writeBytesAtomic(File(extBackupDir, "${normPath.hashCode()}.jpg"), picture)
                        if (publicBackupDir != null && !publicBackupDir.exists()) publicBackupDir.mkdirs()
                        publicBackupDir?.let { writeBytesAtomic(File(it, "${normPath.hashCode()}.jpg"), picture) }
                        savePublicMediaStoreImage(context, "${normPath.hashCode()}.jpg", picture)
                    } catch (_: Exception) {}

                    invalidateMemoryArtworkCache()
                    return idFile
                } catch (e: Exception) {
                    Log.d("ArtworkUtils", "Could not cache embedded picture for $normPath: ${e.message}")
                }
            }
        }

        return null
    }

    /**
     * Reads the embedded cover bytes from a MediaStore URI, a SAF URI, a file
     * path, or the file's tags. Each reader gets its own retriever because a
     * failed setDataSource leaves that instance unusable.
     */
    private fun readEmbeddedArtworkBytes(context: Context, songId: Long, normPath: String): ByteArray? {
        val trimmed = normPath.trim()

        if (songId > 0) {
            try {
                val mediaUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, songId)
                readEmbeddedPicture { it.setDataSource(context, mediaUri) }?.let { return it }
            } catch (_: Exception) {}
        }

        if (trimmed.startsWith("content://")) {
            try {
                readEmbeddedPicture { it.setDataSource(context, Uri.parse(trimmed)) }?.let { return it }
            } catch (_: Exception) {}
        }

        val filePath = when {
            trimmed.startsWith("content://") -> null
            trimmed.startsWith("file://") -> runCatching { Uri.parse(trimmed).path }.getOrNull()
            else -> trimmed.takeIf { it.isNotBlank() }
        }
        val audioFile = filePath?.let { File(it) }
        if (audioFile != null && audioFile.exists() && audioFile.length() > 0) {
            readEmbeddedPicture { it.setDataSource(audioFile.absolutePath) }?.let { return it }
            try {
                val artwork = AudioFileIO.read(audioFile).tag?.firstArtwork
                val bytes = artwork?.binaryData
                if (bytes != null && bytes.isNotEmpty()) return bytes
            } catch (e: Exception) {
                Log.d("ArtworkUtils", "Tag artwork read failed for $filePath: ${e.message}")
            }
        }

        return null
    }

    private inline fun readEmbeddedPicture(setSource: (MediaMetadataRetriever) -> Unit): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            setSource(retriever)
            retriever.embeddedPicture?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    fun compressAndOptimizeArtwork(rawBytes: ByteArray, maxDimension: Int = 1000, quality: Int = 85): ByteArray {
        if (rawBytes.isEmpty()) return rawBytes
        return try {
            val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, options)
            
            var sampleSize = 1
            var w = options.outWidth
            var h = options.outHeight
            while (w > maxDimension || h > maxDimension) {
                sampleSize *= 2
                w /= 2
                h /= 2
            }

            val decodeOptions = android.graphics.BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val bitmap = android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOptions) 
                ?: return rawBytes

            val outStream = java.io.ByteArrayOutputStream()
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, outStream)
            bitmap.recycle()
            val compressed = outStream.toByteArray()
            if (compressed.isNotEmpty() && compressed.size < rawBytes.size) compressed else rawBytes
        } catch (e: Exception) {
            Log.d("ArtworkUtils", "Artwork compression skipped: ${e.message}")
            rawBytes
        }
    }

    fun openUriInputStream(context: Context, uri: Uri): java.io.InputStream? {
        return try {
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                val file = File(uri.path!!)
                if (file.exists()) file.inputStream() else null
            } else {
                context.contentResolver.openInputStream(uri)
            }
        } catch (_: Exception) {
            try {
                if (!uri.path.isNullOrBlank()) {
                    val file = File(uri.path!!)
                    if (file.exists()) file.inputStream() else null
                } else null
            } catch (_: Exception) { null }
        }
    }

    fun saveArtworkCache(
        context: Context,
        songId: Long,
        songPath: String,
        artUri: Uri,
        albumName: String = "",
        albumArtist: String = "",
    ) {
        try {
            val cacheDir = File(context.filesDir, "artwork_cache")
            if (!cacheDir.exists()) cacheDir.mkdirs()

            val extBackupDir = File(context.getExternalFilesDir(null), "artwork_backup")
            if (!extBackupDir.exists()) extBackupDir.mkdirs()

            val publicBackupDir = getPublicBackupDir()

            val normPath = PlatformUtils.normalizePath(songPath)
            val idFile = if (songId > 0) File(cacheDir, "$songId.jpg") else null
            val hashFile = if (normPath.isNotBlank()) File(cacheDir, "${normPath.hashCode()}.jpg") else null
            val hashLowerFile = if (normPath.isNotBlank()) File(cacheDir, "${normPath.lowercase().hashCode()}.jpg") else null
            val albumKey = albumKeyName(albumName, albumArtist)
            val albumFile = albumKey?.let { File(cacheDir, it) }

            openUriInputStream(context, artUri)?.use { input ->
                val rawBytes = input.readBytes()
                if (rawBytes.isNotEmpty()) {
                    val bytes = compressAndOptimizeArtwork(rawBytes)

                    idFile?.let { writeBytesAtomic(it, bytes) }
                    hashFile?.let { writeBytesAtomic(it, bytes) }
                    hashLowerFile?.let { writeBytesAtomic(it, bytes) }
                    albumFile?.let { writeBytesAtomic(it, bytes) }

                    if (idFile != null) {
                        try { writeBytesAtomic(File(extBackupDir, "$songId.jpg"), bytes) } catch (_: Exception) {}
                    }
                    if (hashFile != null) {
                        try { writeBytesAtomic(File(extBackupDir, "${normPath.hashCode()}.jpg"), bytes) } catch (_: Exception) {}
                        try { publicBackupDir?.let { writeBytesAtomic(File(it, "${normPath.hashCode()}.jpg"), bytes) } } catch (_: Exception) {}
                        savePublicMediaStoreImage(context, "${normPath.hashCode()}.jpg", bytes)
                    }
                    if (albumKey != null) {
                        try { writeBytesAtomic(File(extBackupDir, albumKey), bytes) } catch (_: Exception) {}
                        try { publicBackupDir?.let { writeBytesAtomic(File(it, albumKey), bytes) } } catch (_: Exception) {}
                    }
                }
            }
            invalidateMemoryArtworkCache()
            // The cache had no size limit. Keep it at 64 MB from now on.
            pruneArtworkCacheAsync(context)
            Log.d("ArtworkUtils", "Saved optimized shared artwork cache for song $songId album $albumName")
        } catch (e: Exception) {
            Log.e("ArtworkUtils", "Error saving artwork cache", e)
        }
    }

    fun clearArtworkCache(
        context: Context,
        songId: Long,
        songPath: String,
        albumName: String = "",
        albumArtist: String = "",
    ) {
        try {
            val cacheDir = File(context.filesDir, "artwork_cache")
            val extBackupDir = File(context.getExternalFilesDir(null), "artwork_backup")
            val publicBackupDir = getPublicBackupDir()
            val normPath = PlatformUtils.normalizePath(songPath)
            val albumKey = albumKeyName(albumName, albumArtist)
            val legacyAlbumKey = legacyAlbumKeyName(albumName)?.takeIf { it != albumKey }

            val filesToDelete = listOfNotNull(
                if (songId > 0) File(cacheDir, "$songId.jpg") else null,
                if (normPath.isNotBlank()) File(cacheDir, "${normPath.hashCode()}.jpg") else null,
                if (normPath.isNotBlank()) File(cacheDir, "${normPath.lowercase().hashCode()}.jpg") else null,
                albumKey?.let { File(cacheDir, it) },
                legacyAlbumKey?.let { File(cacheDir, it) },
                if (songId > 0) File(extBackupDir, "$songId.jpg") else null,
                if (normPath.isNotBlank()) File(extBackupDir, "${normPath.hashCode()}.jpg") else null,
                albumKey?.let { File(extBackupDir, it) },
                legacyAlbumKey?.let { File(extBackupDir, it) },
                if (publicBackupDir != null && normPath.isNotBlank()) File(publicBackupDir, "${normPath.hashCode()}.jpg") else null,
                if (publicBackupDir != null) albumKey?.let { File(publicBackupDir, it) } else null,
                if (publicBackupDir != null) legacyAlbumKey?.let { File(publicBackupDir, it) } else null,
            )

            for (file in filesToDelete) {
                try { if (file.exists()) file.delete() } catch (_: Exception) {}
            }
            if (normPath.isNotBlank()) {
                deletePublicMediaStoreImage(context, "${normPath.hashCode()}.jpg")
            }
            invalidateMemoryArtworkCache()
            Log.d("ArtworkUtils", "Cleared artwork cache for song $songId path $songPath")
        } catch (e: Exception) {
            Log.e("ArtworkUtils", "Error clearing artwork cache", e)
        }
    }

    /**
     * Removes only the album-level cached cover. Used when a tag edit renames
     * an album (or changes its album artist): the old album key must stop
     * serving the previous cover to the remaining tracks of that album.
     */
    fun clearAlbumArtworkCache(context: Context, albumName: String, albumArtist: String = "") {
        if (isGenericAlbum(albumName)) return
        try {
            val cacheDir = File(context.filesDir, "artwork_cache")
            val extBackupDir = File(context.getExternalFilesDir(null), "artwork_backup")
            val publicBackupDir = getPublicBackupDir()
            val keys = listOfNotNull(albumKeyName(albumName, albumArtist), legacyAlbumKeyName(albumName)).distinct()
            for (key in keys) {
                try { File(cacheDir, key).takeIf { it.exists() }?.delete() } catch (_: Exception) {}
                try { File(extBackupDir, key).takeIf { it.exists() }?.delete() } catch (_: Exception) {}
                try { publicBackupDir?.let { File(it, key).takeIf { f -> f.exists() }?.delete() } } catch (_: Exception) {}
            }
            invalidateMemoryArtworkCache()
        } catch (e: Exception) {
            Log.d("ArtworkUtils", "Could not clear album artwork cache: ${e.message}")
        }
    }

    /** One thread for pruning, so a save never waits for the list of files. */
    private val cachePruneExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    fun pruneArtworkCacheAsync(context: Context) {
        val appContext = context.applicationContext
        try {
            cachePruneExecutor.execute { pruneArtworkCache(appContext) }
        } catch (_: Exception) {}
    }

    /**
     * Keeps the cache under [limitBytes] (64 MB by default). The oldest files
     * go first; a cover that is needed again is written back from the file tag.
     * Returns the number of deleted files.
     */
    fun pruneArtworkCache(context: Context, limitBytes: Long = ArtworkCachePruner.LIMIT_BYTES): Int {
        return try {
            val cacheDir = File(context.filesDir, "artwork_cache")
            if (!cacheDir.exists()) return 0
            val entries = cacheDir.listFiles()
                ?.filter { it.isFile }
                ?.map { ArtworkCacheEntry(it.name, it.length(), it.lastModified()) }
                ?: return 0
            var deleted = 0
            ArtworkCachePruner.filesToDelete(entries, limitBytes).forEach { name ->
                if (File(cacheDir, name).delete()) deleted++
            }
            if (deleted > 0) {
                invalidateMemoryArtworkCache()
                Log.d("ArtworkUtils", "Pruned $deleted old artwork files")
            }
            deleted
        } catch (e: Exception) {
            Log.d("ArtworkUtils", "Artwork cache prune skipped: ${e.message}")
            0
        }
    }

    fun copyArtworkCache(context: Context, oldSongId: Long, oldPath: String, newPath: String) {
        try {
            val existingArt = getArtworkFile(context, oldSongId, oldPath) ?: return
            if (!existingArt.exists() || existingArt.length() == 0L) return

            val cacheDir = File(context.filesDir, "artwork_cache")
            if (!cacheDir.exists()) cacheDir.mkdirs()

            val extBackupDir = File(context.getExternalFilesDir(null), "artwork_backup")
            if (!extBackupDir.exists()) extBackupDir.mkdirs()

            val publicBackupDir = getPublicBackupDir()

            val bytes = existingArt.readBytes()
            if (bytes.isEmpty()) return

            val normOldPath = PlatformUtils.normalizePath(oldPath)
            val normNewPath = PlatformUtils.normalizePath(newPath)

            if (normOldPath != normNewPath && normOldPath.isNotBlank()) {
                try { File(cacheDir, "${normOldPath.hashCode()}.jpg").delete() } catch (_: Exception) {}
                try { File(extBackupDir, "${normOldPath.hashCode()}.jpg").delete() } catch (_: Exception) {}
            }

            if (oldSongId > 0) {
                try { writeBytesAtomic(File(cacheDir, "$oldSongId.jpg"), bytes) } catch (_: Exception) {}
            }

            val newHashFile = File(cacheDir, "${normNewPath.hashCode()}.jpg")
            val newExtBackupFile = File(extBackupDir, "${normNewPath.hashCode()}.jpg")
            val newPublicBackupFile = publicBackupDir?.let { File(it, "${normNewPath.hashCode()}.jpg") }

            writeBytesAtomic(newHashFile, bytes)
            try { writeBytesAtomic(newExtBackupFile, bytes) } catch (_: Exception) {}
            try { newPublicBackupFile?.let { writeBytesAtomic(it, bytes) } } catch (_: Exception) {}
            savePublicMediaStoreImage(context, "${normNewPath.hashCode()}.jpg", bytes)
            invalidateMemoryArtworkCache()
            Log.d("ArtworkUtils", "Copied artwork cache from $oldPath to $newPath and cleaned up old path")
        } catch (e: Exception) {
            Log.e("ArtworkUtils", "Error copying artwork cache", e)
        }
    }
}
