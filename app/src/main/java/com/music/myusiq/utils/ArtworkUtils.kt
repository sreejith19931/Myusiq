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

    private fun readPublicMediaStoreImage(context: Context, filename: String): ByteArray? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val resolver = context.contentResolver
                val projection = arrayOf(MediaStore.MediaColumns._ID)
                val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
                val selectionArgs = arrayOf(filename)
                val queryUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

                resolver.query(queryUri, projection, selection, selectionArgs, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                        val uri = ContentUris.withAppendedId(queryUri, id)
                        resolver.openInputStream(uri)?.use { input ->
                            return input.readBytes()
                        }
                    }
                }
            } catch (e: Exception) {
                Log.d("ArtworkUtils", "Failed to read public MediaStore image: ${e.message}")
            }
        }
        return null
    }

    private val memoryArtworkFileCache = java.util.concurrent.ConcurrentHashMap<String, File>()
    private val NULL_FILE_SENTINEL = File("")

    fun invalidateMemoryArtworkCache() {
        memoryArtworkFileCache.clear()
    }

    fun getQuickArtworkFile(context: Context, songId: Long, songPath: String, albumName: String = ""): File? {
        val cacheKey = "$songId|${songPath.hashCode()}|$albumName"
        val cached = memoryArtworkFileCache[cacheKey]
        if (cached != null) {
            return if (cached === NULL_FILE_SENTINEL) null else cached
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

        if (!isGenericAlbum(albumName)) {
            val albumFile = File(cacheDir, "album_${albumName.trim().lowercase().hashCode()}.jpg")
            if (albumFile.exists() && albumFile.length() > 0) {
                memoryArtworkFileCache[cacheKey] = albumFile
                return albumFile
            }
        }

        memoryArtworkFileCache[cacheKey] = NULL_FILE_SENTINEL
        return null
    }

    fun getArtworkFile(context: Context, songId: Long, songPath: String, albumName: String = ""): File? {
        val cacheDir = File(context.filesDir, "artwork_cache")
        val idFile = File(cacheDir, "$songId.jpg")
        if (idFile.exists() && idFile.length() > 0) return idFile

        val normPath = PlatformUtils.normalizePath(songPath)
        val hashFile = File(cacheDir, "${normPath.hashCode()}.jpg")
        if (hashFile.exists() && hashFile.length() > 0) return hashFile

        val hashLowerFile = File(cacheDir, "${normPath.lowercase().hashCode()}.jpg")
        if (hashLowerFile.exists() && hashLowerFile.length() > 0) return hashLowerFile

        if (!isGenericAlbum(albumName)) {
            val albumFile = File(cacheDir, "album_${albumName.trim().lowercase().hashCode()}.jpg")
            if (albumFile.exists() && albumFile.length() > 0) return albumFile
        }

        // 1. Check persistent external/public artwork backup directories (including album-level backups)
        val extBackupDir = File(context.getExternalFilesDir(null), "artwork_backup")
        val publicBackupDir = getPublicBackupDir()

        val backupFiles = listOf(
            File(extBackupDir, "${normPath.hashCode()}.jpg"),
            if (!isGenericAlbum(albumName)) File(extBackupDir, "album_${albumName.trim().lowercase().hashCode()}.jpg") else null,
            if (publicBackupDir != null) File(publicBackupDir, "${normPath.hashCode()}.jpg") else null,
            if (publicBackupDir != null && !isGenericAlbum(albumName)) File(publicBackupDir, "album_${albumName.trim().lowercase().hashCode()}.jpg") else null
        )

        for (backupFile in backupFiles) {
            if (backupFile != null && backupFile.exists() && backupFile.length() > 0) {
                try {
                    if (!cacheDir.exists()) cacheDir.mkdirs()
                    val bytes = backupFile.readBytes()
                    idFile.writeBytes(bytes)
                    hashFile.writeBytes(bytes)
                    if (!isGenericAlbum(albumName)) {
                        val albumFile = File(cacheDir, "album_${albumName.trim().lowercase().hashCode()}.jpg")
                        if (!albumFile.exists()) albumFile.writeBytes(bytes)
                    }
                    return idFile
                } catch (_: Exception) {}
            }
        }

        // 2. Check public MediaStore image store
        val publicMediaBytes = readPublicMediaStoreImage(context, "${normPath.hashCode()}.jpg")
        if (publicMediaBytes != null && publicMediaBytes.isNotEmpty()) {
            try {
                if (!cacheDir.exists()) cacheDir.mkdirs()
                idFile.writeBytes(publicMediaBytes)
                hashFile.writeBytes(publicMediaBytes)
                return idFile
            } catch (_: Exception) {}
        }

        // 3. Extract the embedded cover. Try the MediaStore content URI
        // first (works with scoped storage even when the raw path is not
        // readable), then the path or SAF URI, then the tag reader.
        if (normPath.isNotBlank() || songId > 0) {
            val picture = readEmbeddedArtworkBytes(context, songId, normPath)
            if (picture != null && picture.isNotEmpty()) {
                try {
                    if (!cacheDir.exists()) cacheDir.mkdirs()
                    idFile.writeBytes(picture)
                    hashFile.writeBytes(picture)

                    if (!isGenericAlbum(albumName)) {
                        try {
                            val albumFile = File(cacheDir, "album_${albumName.trim().lowercase().hashCode()}.jpg")
                            albumFile.writeBytes(picture)
                        } catch (_: Exception) {}
                    }

                    // Save backup copy in external and public dirs
                    try {
                        if (!extBackupDir.exists()) extBackupDir.mkdirs()
                        File(extBackupDir, "${normPath.hashCode()}.jpg").writeBytes(picture)
                        if (publicBackupDir != null && !publicBackupDir.exists()) publicBackupDir.mkdirs()
                        publicBackupDir?.let { File(it, "${normPath.hashCode()}.jpg").writeBytes(picture) }
                        savePublicMediaStoreImage(context, "${normPath.hashCode()}.jpg", picture)
                    } catch (_: Exception) {}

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

    fun saveArtworkCache(context: Context, songId: Long, songPath: String, artUri: Uri, albumName: String = "") {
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
            val albumFile = if (!isGenericAlbum(albumName)) File(cacheDir, "album_${albumName.trim().lowercase().hashCode()}.jpg") else null

            openUriInputStream(context, artUri)?.use { input ->
                val rawBytes = input.readBytes()
                if (rawBytes.isNotEmpty()) {
                    val bytes = compressAndOptimizeArtwork(rawBytes)
                    
                    idFile?.writeBytes(bytes)
                    hashFile?.writeBytes(bytes)
                    hashLowerFile?.writeBytes(bytes)
                    albumFile?.writeBytes(bytes)

                    if (idFile != null) {
                        try { File(extBackupDir, "$songId.jpg").writeBytes(bytes) } catch (_: Exception) {}
                    }
                    if (hashFile != null) {
                        try { File(extBackupDir, "${normPath.hashCode()}.jpg").writeBytes(bytes) } catch (_: Exception) {}
                        try { publicBackupDir?.let { File(it, "${normPath.hashCode()}.jpg").writeBytes(bytes) } } catch (_: Exception) {}
                        savePublicMediaStoreImage(context, "${normPath.hashCode()}.jpg", bytes)
                    }
                    if (albumFile != null && !isGenericAlbum(albumName)) {
                        try { File(extBackupDir, "album_${albumName.trim().lowercase().hashCode()}.jpg").writeBytes(bytes) } catch (_: Exception) {}
                        try { publicBackupDir?.let { File(it, "album_${albumName.trim().lowercase().hashCode()}.jpg").writeBytes(bytes) } } catch (_: Exception) {}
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

    fun clearArtworkCache(context: Context, songId: Long, songPath: String, albumName: String = "") {
        try {
            val cacheDir = File(context.filesDir, "artwork_cache")
            val extBackupDir = File(context.getExternalFilesDir(null), "artwork_backup")
            val publicBackupDir = getPublicBackupDir()
            val normPath = PlatformUtils.normalizePath(songPath)

            val filesToDelete = listOfNotNull(
                if (songId > 0) File(cacheDir, "$songId.jpg") else null,
                if (normPath.isNotBlank()) File(cacheDir, "${normPath.hashCode()}.jpg") else null,
                if (normPath.isNotBlank()) File(cacheDir, "${normPath.lowercase().hashCode()}.jpg") else null,
                if (!isGenericAlbum(albumName)) File(cacheDir, "album_${albumName.trim().lowercase().hashCode()}.jpg") else null,
                if (songId > 0) File(extBackupDir, "$songId.jpg") else null,
                if (normPath.isNotBlank()) File(extBackupDir, "${normPath.hashCode()}.jpg") else null,
                if (!isGenericAlbum(albumName)) File(extBackupDir, "album_${albumName.trim().lowercase().hashCode()}.jpg") else null,
                if (publicBackupDir != null && normPath.isNotBlank()) File(publicBackupDir, "${normPath.hashCode()}.jpg") else null,
                if (publicBackupDir != null && !isGenericAlbum(albumName)) File(publicBackupDir, "album_${albumName.trim().lowercase().hashCode()}.jpg") else null
            )

            for (file in filesToDelete) {
                try { if (file.exists()) file.delete() } catch (_: Exception) {}
            }
            invalidateMemoryArtworkCache()
            Log.d("ArtworkUtils", "Cleared artwork cache for song $songId path $songPath")
        } catch (e: Exception) {
            Log.e("ArtworkUtils", "Error clearing artwork cache", e)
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
                try { File(cacheDir, "$oldSongId.jpg").writeBytes(bytes) } catch (_: Exception) {}
            }

            val newHashFile = File(cacheDir, "${normNewPath.hashCode()}.jpg")
            val newExtBackupFile = File(extBackupDir, "${normNewPath.hashCode()}.jpg")
            val newPublicBackupFile = publicBackupDir?.let { File(it, "${normNewPath.hashCode()}.jpg") }

            newHashFile.writeBytes(bytes)
            try { newExtBackupFile.writeBytes(bytes) } catch (_: Exception) {}
            try { newPublicBackupFile?.writeBytes(bytes) } catch (_: Exception) {}
            savePublicMediaStoreImage(context, "${normNewPath.hashCode()}.jpg", bytes)
            invalidateMemoryArtworkCache()
            Log.d("ArtworkUtils", "Copied artwork cache from $oldPath to $newPath and cleaned up old path")
        } catch (e: Exception) {
            Log.e("ArtworkUtils", "Error copying artwork cache", e)
        }
    }
}
