package com.music.myusiq.utils

import android.content.Context
import android.net.Uri
import com.music.myusiq.utils.AppLog as Log
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.images.ArtworkFactory
import java.io.File

object FileTagEditor {

    /** Field values a caller expects on disk after a write. */
    data class ExpectedTags(
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val year: String? = null,
        val genre: String? = null,
        val lyrics: String? = null,
        val artworkExpected: Boolean = false,
    )

    fun compressArtworkForEmbedding(
        bytes: ByteArray,
        maxDimension: Int = 1000,
        quality: Int = 85
    ): ByteArray {
        if (bytes.isEmpty()) return bytes
        return try {
            val options = android.graphics.BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            val origWidth = options.outWidth
            val origHeight = options.outHeight

            if (origWidth <= 0 || origHeight <= 0) return bytes

            if (origWidth <= maxDimension && origHeight <= maxDimension && bytes.size < 300 * 1024) {
                return bytes
            }

            var sampleSize = 1
            var w = origWidth
            var h = origHeight
            while (w > maxDimension * 2 || h > maxDimension * 2) {
                sampleSize *= 2
                w /= 2
                h /= 2
            }

            val decodeOptions = android.graphics.BitmapFactory.Options().apply {
                inSampleSize = sampleSize
            }

            val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
                ?: return bytes

            val scaledBitmap = if (bitmap.width > maxDimension || bitmap.height > maxDimension) {
                val aspect = bitmap.width.toFloat() / bitmap.height.toFloat()
                val targetW: Int
                val targetH: Int
                if (bitmap.width >= bitmap.height) {
                    targetW = maxDimension
                    targetH = (maxDimension / aspect).toInt().coerceAtLeast(1)
                } else {
                    targetH = maxDimension
                    targetW = (maxDimension * aspect).toInt().coerceAtLeast(1)
                }
                val resized = android.graphics.Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
                if (resized != bitmap) {
                    bitmap.recycle()
                }
                resized
            } else {
                bitmap
            }

            val outputStream = java.io.ByteArrayOutputStream()
            scaledBitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, outputStream)
            scaledBitmap.recycle()

            val compressedBytes = outputStream.toByteArray()
            if (compressedBytes.isNotEmpty()) compressedBytes else bytes
        } catch (e: Exception) {
            Log.e("FileTagEditor", "Failed to compress artwork bytes: ${e.message}")
            bytes
        }
    }

    /**
     * Writes tags into [file] through the atomic writer: temp copy, write, read
     * back, swap. The original file is not replaced until the read-back passes.
     */
    fun embedId3TagsAndArtwork(
        file: File,
        title: String? = null,
        artist: String? = null,
        album: String? = null,
        year: String? = null,
        genre: String? = null,
        artworkBytes: ByteArray? = null,
        artworkFile: File? = null,
    ): TagWriteOutcome {
        if (!file.exists()) {
            Log.e("FileTagEditor", "File does not exist: ${file.absolutePath}")
            return TagWriteOutcome.failed(file.absolutePath, TagWriteFailure.FILE_MISSING)
        }

        val rawBytes = artworkBytes ?: artworkFile?.takeIf { it.exists() }?.readBytes()
        val bytesToEmbed = if (rawBytes != null && rawBytes.isNotEmpty()) {
            compressArtworkForEmbedding(rawBytes)
        } else null

        val expected = ExpectedTags(
            title = title,
            artist = artist,
            album = album,
            year = year?.takeIf { it.isNotBlank() && it != "Unknown" },
            genre = genre?.takeIf { it.isNotBlank() && it != "Unknown" },
            artworkExpected = bytesToEmbed != null && bytesToEmbed.isNotEmpty(),
        )

        return AtomicTagWrite.write(
            originalPath = file.absolutePath,
            ops = LocalTagFileOps(),
            writeTags = { path -> setTags(File(path), expected, bytesToEmbed) },
            readBack = { path -> tagsMatch(File(path), expected) },
        )
    }

    /**
     * Writes the tags of one track and reports exactly what reached the disk.
     *
     * A writable file is edited through the atomic swap. A MediaStore entry is
     * edited through its file descriptor, with the original bytes copied aside
     * first and put back when the new bytes do not verify.
     */
    fun updateFileTags(
        context: Context,
        filePath: String,
        trackUri: Uri,
        title: String,
        artist: String,
        album: String,
        year: String,
        genre: String,
        newArtworkUri: Uri? = null,
    ): TagWriteOutcome {
        var artworkBytes: ByteArray? = null
        if (newArtworkUri != null) {
            try {
                ArtworkUtils.openUriInputStream(context, newArtworkUri)?.use { inputStream ->
                    artworkBytes = compressArtworkForEmbedding(inputStream.readBytes())
                }
            } catch (e: Exception) {
                Log.e("FileTagEditor", "Error reading artwork URI: $newArtworkUri", e)
            }
        }

        val originalFile = File(filePath)
        if (originalFile.exists() && originalFile.canWrite()) {
            val local = embedId3TagsAndArtwork(
                file = originalFile,
                title = title,
                artist = artist,
                album = album,
                year = year,
                genre = genre,
                artworkBytes = artworkBytes,
            )
            if (local.saved) return local
            Log.w("FileTagEditor", "Local atomic write did not save ${local.failure}; trying the MediaStore entry")
        }

        return editThroughUri(context, trackUri, filePath, title, artist, album, year, genre, artworkBytes)
    }

    /**
     * MediaStore path: keep the original bytes, write and verify a working copy,
     * copy it over the entry, then read the entry back. On any failure the
     * original bytes go back and the result says the edit did not save.
     */
    private fun editThroughUri(
        context: Context,
        trackUri: Uri,
        filePath: String,
        title: String,
        artist: String,
        album: String,
        year: String,
        genre: String,
        artworkBytes: ByteArray?,
    ): TagWriteOutcome {
        val ext = File(filePath).extension.ifBlank { "mp3" }
        val stamp = System.currentTimeMillis()
        val backup = File(context.cacheDir, "tag_orig_${stamp}.$ext")
        val working = File(context.cacheDir, "tag_work_${stamp}.$ext")
        val check = File(context.cacheDir, "tag_check_${stamp}.$ext")
        var keepBackup = false
        try {
            if (!copyUriToFile(context, trackUri, backup) || backup.length() == 0L) {
                return TagWriteOutcome.failed(filePath, TagWriteFailure.TEMP_COPY)
            }
            if (!backup.copyTo(working, overwrite = true).exists()) {
                return TagWriteOutcome.failed(filePath, TagWriteFailure.TEMP_COPY)
            }

            val expected = ExpectedTags(
                title = title,
                artist = artist,
                album = album,
                year = year.takeIf { it.isNotBlank() && it != "Unknown" },
                genre = genre.takeIf { it.isNotBlank() && it != "Unknown" },
                artworkExpected = artworkBytes != null && artworkBytes.isNotEmpty(),
            )

            if (!setTags(working, expected, artworkBytes)) {
                return TagWriteOutcome.failed(filePath, TagWriteFailure.TAG_WRITE)
            }
            if (!tagsMatch(working, expected)) {
                return TagWriteOutcome.failed(filePath, TagWriteFailure.READ_BACK)
            }

            if (!copyFileToUri(context, working, trackUri)) {
                if (!restoreOriginal(context, backup, trackUri)) keepBackup = true
                return TagWriteOutcome.failed(filePath, TagWriteFailure.SWAP)
            }
            if (!copyUriToFile(context, trackUri, check) ||
                check.length() != working.length() ||
                !tagsMatch(check, expected)
            ) {
                if (!restoreOriginal(context, backup, trackUri)) keepBackup = true
                return TagWriteOutcome.failed(filePath, TagWriteFailure.SWAP)
            }

            MediaScannerScans.scan(context, filePath)
            return TagWriteOutcome.saved(filePath)
        } catch (e: Exception) {
            Log.e("FileTagEditor", "Tag edit failed for $filePath", e)
            if (!restoreOriginal(context, backup, trackUri)) keepBackup = true
            return TagWriteOutcome.failed(filePath, TagWriteFailure.DISK)
        } finally {
            working.delete()
            check.delete()
            // The copy of the original is only removed when the file is safe.
            if (!keepBackup) backup.delete()
        }
    }

    /** Returns true when the file is safe again (restored, or nothing to restore). */
    private fun restoreOriginal(context: Context, backup: File, trackUri: Uri): Boolean {
        if (!backup.exists() || backup.length() == 0L) return true
        return if (copyFileToUri(context, backup, trackUri)) {
            Log.d("FileTagEditor", "Original bytes restored for $trackUri")
            true
        } else {
            // Keep the copy instead of deleting the only remaining original.
            Log.e("FileTagEditor", "Could not restore the original bytes for $trackUri; the copy stays at ${backup.absolutePath}")
            false
        }
    }

    private fun copyUriToFile(context: Context, uri: Uri, target: File): Boolean = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        } != null && target.exists() && target.length() > 0L
    } catch (e: Exception) {
        Log.e("FileTagEditor", "Cannot read $uri: ${e.message}")
        false
    }

    private fun copyFileToUri(context: Context, source: File, uri: Uri): Boolean {
        for (mode in arrayOf("rwt", "w")) {
            try {
                val descriptor = context.contentResolver.openFileDescriptor(uri, mode)
                if (descriptor != null) {
                    descriptor.use { pfd ->
                        java.io.FileOutputStream(pfd.fileDescriptor).use { output ->
                            source.inputStream().use { input -> input.copyTo(output) }
                            output.flush()
                        }
                    }
                    return true
                }
            } catch (e: Exception) {
                Log.d("FileTagEditor", "Write mode '$mode' failed for $uri: ${e.message}")
            }
        }
        return false
    }

    /** Writes the given fields into the tag of [file]. True when the write returned without error. */
    private fun setTags(file: File, expected: ExpectedTags, artworkBytes: ByteArray?): Boolean = try {
        val audioFile = AudioFileIO.read(file)
        val tag = audioFile.tag ?: audioFile.createDefaultTag().also { audioFile.tag = it }

        expected.title?.let { tag.setField(FieldKey.TITLE, it) }
        expected.artist?.let { tag.setField(FieldKey.ARTIST, it) }
        expected.album?.let { tag.setField(FieldKey.ALBUM, it) }
        expected.year?.let { tag.setField(FieldKey.YEAR, it) }
        expected.genre?.let { tag.setField(FieldKey.GENRE, it) }

        if (artworkBytes != null && artworkBytes.isNotEmpty()) {
            val artwork = ArtworkFactory.getNew()
            artwork.binaryData = artworkBytes
            tag.deleteArtworkField()
            tag.setField(artwork)
        }

        audioFile.tag = tag
        audioFile.commit()
        true
    } catch (e: Exception) {
        Log.e("FileTagEditor", "Error writing tags into ${file.absolutePath}", e)
        false
    }

    /** Reads the tags back and compares them with what the caller asked for. */
    private fun tagsMatch(file: File, expected: ExpectedTags): Boolean = try {
        val tag: Tag = AudioFileIO.read(file).tag ?: return false
        fun same(key: FieldKey, want: String?): Boolean {
            if (want == null) return true
            val have = runCatching { tag.getFirst(key) }.getOrNull().orEmpty().trim()
            return have == want.trim()
        }
        same(FieldKey.TITLE, expected.title) &&
            same(FieldKey.ARTIST, expected.artist) &&
            same(FieldKey.ALBUM, expected.album) &&
            same(FieldKey.YEAR, expected.year) &&
            same(FieldKey.GENRE, expected.genre) &&
            same(FieldKey.LYRICS, expected.lyrics) &&
            (!expected.artworkExpected || runCatching { tag.firstArtwork != null }.getOrDefault(false))
    } catch (e: Exception) {
        Log.e("FileTagEditor", "Cannot read back ${file.absolutePath}", e)
        false
    }

    /**
     * Embeds lyrics text directly into the ID3/FLAC tag, through the atomic
     * writer so a failed edit leaves the audio file as it was.
     */
    fun embedLyrics(file: File, lyrics: String): TagWriteOutcome {
        if (!file.exists()) return TagWriteOutcome.failed(file.absolutePath, TagWriteFailure.FILE_MISSING)
        val expected = ExpectedTags(lyrics = lyrics.takeIf { it.isNotBlank() })
        return AtomicTagWrite.write(
            originalPath = file.absolutePath,
            ops = LocalTagFileOps(),
            writeTags = { path ->
                try {
                    val audioFile = AudioFileIO.read(File(path))
                    val tag = audioFile.tag ?: audioFile.createDefaultTag().also { audioFile.tag = it }
                    if (lyrics.isNotBlank()) {
                        tag.setField(FieldKey.LYRICS, lyrics)
                    } else {
                        tag.deleteField(FieldKey.LYRICS)
                    }
                    audioFile.tag = tag
                    audioFile.commit()
                    true
                } catch (e: Exception) {
                    Log.e("FileTagEditor", "Error embedding lyrics into $path", e)
                    false
                }
            },
            readBack = { path ->
                if (lyrics.isNotBlank()) tagsMatch(File(path), expected) else true
            },
        )
    }

    /**
     * Extracts embedded lyrics from an audio file's ID3/FLAC tag using MediaMetadataRetriever or jaudiotagger.
     */
    fun extractLyrics(file: File): String? {
        if (!file.exists()) return null

        // 1. Try JAudioTagger
        try {
            val audioFile = AudioFileIO.read(file)
            val tag = audioFile.tag
            val lyrics = tag?.getFirst(FieldKey.LYRICS)
            if (!lyrics.isNullOrBlank()) return lyrics
        } catch (_: Exception) {}

        // 2. Try MediaMetadataRetriever with key 1000 (METADATA_KEY_LYRICS)
        try {
            val retriever = android.media.MediaMetadataRetriever()
            retriever.setDataSource(file.absolutePath)
            val lyrics = retriever.extractMetadata(1000)
            retriever.release()
            if (!lyrics.isNullOrBlank()) return lyrics
        } catch (_: Exception) {}

        return null
    }
}

/** One-line MediaStore rescans, kept out of the edit paths. */
internal object MediaScannerScans {
    fun scan(context: Context, path: String) {
        try {
            android.media.MediaScannerConnection.scanFile(context, arrayOf(path), null, null)
        } catch (_: Exception) {
        }
    }
}
