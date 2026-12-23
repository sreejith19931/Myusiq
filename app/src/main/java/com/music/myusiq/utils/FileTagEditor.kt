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

    /** How many failed-restore copies stay in the cache, and for how long. */
    private const val KEEP_RECOVERY_BACKUPS = 3
    private const val RECOVERY_BACKUP_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000L

    /** Field values a caller expects on disk after a write. */
    data class ExpectedTags(
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val year: String? = null,
        val genre: String? = null,
        val lyrics: String? = null,
        /** True when the LYRICS field must be empty after the write. */
        val lyricsEmpty: Boolean = false,
        val artworkExpected: Boolean = false,
        val albumArtist: String? = null,
        val composer: String? = null,
        val trackNumber: Int? = null,
        val discNumber: Int? = null,
        /** Full artist list; written as a multi-value tag when the format allows. */
        val artists: List<String>? = null,
        /** Full genre list; written as a multi-value tag when the format allows. */
        val genres: List<String>? = null,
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
        albumArtist: String? = null,
        extraArtists: String? = null,
        extraGenres: String? = null,
        trackNumber: Int? = null,
        discNumber: Int? = null,
        composer: String? = null,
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
            albumArtist = albumArtist,
            composer = composer,
            trackNumber = trackNumber,
            discNumber = discNumber,
            artists = if (artist != null || extraArtists != null) {
                TagValues.allValues(artist.orEmpty(), extraArtists.orEmpty())
            } else null,
            genres = if (genre != null || extraGenres != null) {
                TagValues.allValues(genre.orEmpty(), extraGenres.orEmpty())
            } else null,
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
        albumArtist: String? = null,
        extraArtists: String? = null,
        extraGenres: String? = null,
        trackNumber: Int? = null,
        discNumber: Int? = null,
        composer: String? = null,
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
                albumArtist = albumArtist,
                extraArtists = extraArtists,
                extraGenres = extraGenres,
                trackNumber = trackNumber,
                discNumber = discNumber,
                composer = composer,
            )
            if (local.saved) {
                // A successful local write still has to tell MediaStore about
                // the new tags, or other apps and the next scan read old data.
                try { MediaScannerScans.scan(context, filePath) } catch (_: Exception) {}
                return local
            }
            Log.w("FileTagEditor", "Local atomic write did not save ${local.failure}; trying the MediaStore entry")
        }

        return editThroughUri(
            context, trackUri, filePath, title, artist, album, year, genre, artworkBytes,
            albumArtist, extraArtists, extraGenres, trackNumber, discNumber, composer,
        )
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
        albumArtist: String?,
        extraArtists: String?,
        extraGenres: String?,
        trackNumber: Int?,
        discNumber: Int?,
        composer: String?,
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
                albumArtist = albumArtist,
                composer = composer,
                trackNumber = trackNumber,
                discNumber = discNumber,
                artists = TagValues.allValues(artist, extraArtists.orEmpty()),
                genres = TagValues.allValues(
                    genre.takeIf { it.isNotBlank() && it != "Unknown" }.orEmpty(),
                    extraGenres.orEmpty(),
                ),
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
            cleanupRecoveryBackups(context)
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
            if (keepBackup) cleanupRecoveryBackups(context)
        }
    }

    /** Returns true when the file is safe again (restored, or nothing to restore). */
    private fun restoreOriginal(context: Context, backup: File, trackUri: Uri): Boolean {
        if (!backup.exists() || backup.length() == 0L) return true
        val restored = copyFileToUri(context, backup, trackUri) &&
            descriptorSize(context, trackUri) == backup.length()
        return if (restored) {
            Log.d("FileTagEditor", "Original bytes restored for $trackUri")
            cleanupRecoveryBackups(context)
            true
        } else {
            // Keep the copy instead of deleting the only remaining original.
            Log.e("FileTagEditor", "Could not restore the original bytes for $trackUri; the copy stays at ${backup.absolutePath}")
            cleanupRecoveryBackups(context)
            false
        }
    }

    /**
     * Removes old recovery copies (`tag_orig_*`, `lyrics_orig_*`) from the
     * cache directory. The newest few and copies younger than a week are kept
     * so a failed rollback can still be recovered, but copies never pile up
     * without bound. Safe to call from a background thread.
     */
    fun cleanupRecoveryBackups(context: Context) {
        try {
            val dir = context.cacheDir ?: return
            val copies = dir.listFiles { file ->
                file.isFile && (file.name.startsWith("tag_orig_") || file.name.startsWith("lyrics_orig_"))
            }?.sortedByDescending { it.lastModified() } ?: return
            val now = System.currentTimeMillis()
            copies.forEachIndexed { index, file ->
                val old = now - file.lastModified() > RECOVERY_BACKUP_MAX_AGE_MS
                if (index >= KEEP_RECOVERY_BACKUPS || old) {
                    runCatching { file.delete() }
                }
            }
        } catch (e: Exception) {
            Log.d("FileTagEditor", "Could not prune recovery copies: ${e.message}")
        }
    }

    private fun descriptorSize(context: Context, uri: Uri): Long = try {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
    } catch (_: Exception) {
        -1L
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
        val expected = source.length()
        for (mode in arrayOf("rwt", "w")) {
            try {
                val descriptor = context.contentResolver.openFileDescriptor(uri, mode) ?: continue
                descriptor.use { pfd ->
                    java.io.FileOutputStream(pfd.fileDescriptor).use { output ->
                        // Start from an empty stream: a provider whose "w"
                        // mode does not truncate would otherwise keep trailing
                        // bytes when the new content is shorter.
                        output.channel.truncate(0)
                        output.channel.position(0)
                        source.inputStream().use { input -> input.copyTo(output) }
                        output.flush()
                        try { output.fd.sync() } catch (_: Exception) {}
                        output.channel.truncate(expected)
                    }
                }
                // Only a write whose resulting length is proven is accepted.
                if (descriptorSize(context, uri) == expected) return true
                Log.d("FileTagEditor", "Write mode '$mode' left a wrong size for $uri")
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
        if (expected.artists != null) {
            writeMulti(tag, FieldKey.ARTIST, expected.artists)
        } else {
            expected.artist?.let { tag.setField(FieldKey.ARTIST, it) }
        }
        expected.album?.let { tag.setField(FieldKey.ALBUM, it) }
        expected.year?.let { tag.setField(FieldKey.YEAR, it) }
        if (expected.genres != null) {
            writeMulti(tag, FieldKey.GENRE, expected.genres)
        } else {
            expected.genre?.let { tag.setField(FieldKey.GENRE, it) }
        }
        expected.albumArtist?.let { value ->
            if (value.isBlank()) runCatching { tag.deleteField(FieldKey.ALBUM_ARTIST) }
            else tag.setField(FieldKey.ALBUM_ARTIST, value.trim())
        }
        expected.composer?.let { value ->
            if (value.isBlank()) runCatching { tag.deleteField(FieldKey.COMPOSER) }
            else tag.setField(FieldKey.COMPOSER, value.trim())
        }
        expected.trackNumber?.let { value ->
            if (value <= 0) runCatching { tag.deleteField(FieldKey.TRACK) }
            else tag.setField(FieldKey.TRACK, value.toString())
        }
        expected.discNumber?.let { value ->
            if (value <= 0) runCatching { tag.deleteField(FieldKey.DISC_NO) }
            else tag.setField(FieldKey.DISC_NO, value.toString())
        }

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
        val lyricsCleared = !expected.lyricsEmpty ||
            runCatching { tag.getFirst(FieldKey.LYRICS) }.getOrNull().isNullOrBlank()
        fun sameOrEmpty(key: FieldKey, want: String?): Boolean {
            if (want == null) return true
            val have = runCatching { tag.getFirst(key) }.getOrNull().orEmpty().trim()
            return have.equals(want.trim(), ignoreCase = false)
        }
        fun sameMulti(key: FieldKey, want: List<String>?): Boolean {
            if (want == null) return true
            val wanted = want.map { it.trim() }.filter { it.isNotEmpty() }
            val have = readMulti(tag, key)
            if (have.map { it.lowercase() } == wanted.map { it.lowercase() }) return true
            // A format with one value per field stores the joined app form.
            val joined = TagValues.joinMulti(wanted)
            return have.size == 1 && have[0].equals(joined, ignoreCase = true)
        }
        fun sameNumber(key: FieldKey, want: Int?): Boolean {
            if (want == null) return true
            val have = TagValues.parseNumber(runCatching { tag.getFirst(key) }.getOrNull())
            return have == want.coerceAtLeast(0)
        }
        same(FieldKey.TITLE, expected.title) &&
            sameMulti(FieldKey.ARTIST, expected.artists ?: expected.artist?.let { listOf(it) }) &&
            sameMulti(FieldKey.GENRE, expected.genres ?: expected.genre?.let { listOf(it) }) &&
            same(FieldKey.ALBUM, expected.album) &&
            same(FieldKey.YEAR, expected.year) &&
            sameOrEmpty(FieldKey.ALBUM_ARTIST, expected.albumArtist) &&
            sameOrEmpty(FieldKey.COMPOSER, expected.composer) &&
            sameNumber(FieldKey.TRACK, expected.trackNumber) &&
            sameNumber(FieldKey.DISC_NO, expected.discNumber) &&
            same(FieldKey.LYRICS, expected.lyrics) &&
            lyricsCleared &&
            (!expected.artworkExpected || runCatching { tag.firstArtwork != null }.getOrDefault(false))
    } catch (e: Exception) {
        Log.e("FileTagEditor", "Cannot read back ${file.absolutePath}", e)
        false
    }

    /** Writes (or clears) the LYRICS field in one file. True when the commit returned. */
    private fun writeLyricsTag(file: File, lyrics: String): Boolean = try {
        val audioFile = AudioFileIO.read(file)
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
        Log.e("FileTagEditor", "Error embedding lyrics into ${file.absolutePath}", e)
        false
    }

    /** Writes every name into one field; falls back to "; " when the format has room for one. */
    private fun writeMulti(tag: Tag, key: FieldKey, values: List<String>) {
        val clean = values.map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
        if (clean.isEmpty()) {
            runCatching { tag.deleteField(key) }
            return
        }
        val wrote = runCatching {
            tag.setField(key, *clean.toTypedArray())
        }.isSuccess
        val storedCount = runCatching { tag.getAll(key) }.getOrDefault(emptyList()).size
        if (!wrote || storedCount < clean.size) {
            // Single-value format: one explicit app format, escaped so a
            // ";" or "\" inside a name is not read as a separator.
            runCatching { tag.setField(key, TagValues.joinMulti(clean)) }
        }
    }

    /**
     * Reads a field's real values without splitting arbitrary raw tag text.
     * Only a value carrying this app's escape markers is decoded back to the
     * list it was joined from.
     */
    private fun readMulti(tag: Tag, key: FieldKey): List<String> =
        runCatching { tag.getAll(key) }.getOrDefault(emptyList())
            .flatMap { value ->
                if (value.contains('\\')) TagValues.splitMulti(value) else listOf(value)
            }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }

    /**
     * Embeds lyrics text directly into the ID3/FLAC tag, through the atomic
     * writer so a failed edit leaves the audio file as it was. Clearing the
     * lyrics is read back too, so a tag that still holds the old words is
     * reported as a failure instead of a silent success.
     */
    fun embedLyrics(file: File, lyrics: String): TagWriteOutcome {
        if (!file.exists()) return TagWriteOutcome.failed(file.absolutePath, TagWriteFailure.FILE_MISSING)
        val expected = ExpectedTags(
            lyrics = lyrics.takeIf { it.isNotBlank() },
            lyricsEmpty = lyrics.isBlank(),
        )
        return AtomicTagWrite.write(
            originalPath = file.absolutePath,
            ops = LocalTagFileOps(),
            writeTags = { path -> writeLyricsTag(File(path), lyrics) },
            readBack = { path -> tagsMatch(File(path), expected) },
        )
    }

    /**
     * Embeds lyrics with a MediaStore fallback for Android 11+ shared storage,
     * where a direct write next to the track is blocked. The original bytes
     * are kept and put back when the new tag does not verify.
     */
    fun embedLyrics(context: Context, file: File, lyrics: String): TagWriteOutcome {
        val local = embedLyrics(file, lyrics)
        if (local.saved) return local
        val uri = findAudioUri(context, file.absolutePath) ?: return local
        return embedLyricsThroughUri(context, uri, file, lyrics)
    }

    private fun findAudioUri(context: Context, path: String): Uri? = try {
        context.contentResolver.query(
            android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(android.provider.MediaStore.Audio.Media._ID),
            "${android.provider.MediaStore.Audio.Media.DATA} = ?",
            arrayOf(path),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                android.content.ContentUris.withAppendedId(
                    android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    cursor.getLong(0),
                )
            } else null
        }
    } catch (_: Exception) {
        null
    }

    private fun embedLyricsThroughUri(
        context: Context,
        uri: Uri,
        file: File,
        lyrics: String,
    ): TagWriteOutcome {
        val ext = file.extension.ifBlank { "mp3" }
        val stamp = System.currentTimeMillis()
        val backup = File(context.cacheDir, "lyrics_orig_${stamp}.$ext")
        val working = File(context.cacheDir, "lyrics_work_${stamp}.$ext")
        val check = File(context.cacheDir, "lyrics_check_${stamp}.$ext")
        var keepBackup = false
        val expected = ExpectedTags(
            lyrics = lyrics.takeIf { it.isNotBlank() },
            lyricsEmpty = lyrics.isBlank(),
        )
        try {
            if (!copyUriToFile(context, uri, backup) || backup.length() == 0L) {
                return TagWriteOutcome.failed(file.absolutePath, TagWriteFailure.TEMP_COPY)
            }
            if (!backup.copyTo(working, overwrite = true).exists()) {
                return TagWriteOutcome.failed(file.absolutePath, TagWriteFailure.TEMP_COPY)
            }
            if (!writeLyricsTag(working, lyrics)) {
                return TagWriteOutcome.failed(file.absolutePath, TagWriteFailure.TAG_WRITE)
            }
            if (!tagsMatch(working, expected)) {
                return TagWriteOutcome.failed(file.absolutePath, TagWriteFailure.READ_BACK)
            }
            if (!copyFileToUri(context, working, uri)) {
                if (!restoreOriginal(context, backup, uri)) keepBackup = true
                return TagWriteOutcome.failed(file.absolutePath, TagWriteFailure.SWAP)
            }
            if (!copyUriToFile(context, uri, check) ||
                check.length() != working.length() ||
                !tagsMatch(check, expected)
            ) {
                if (!restoreOriginal(context, backup, uri)) keepBackup = true
                return TagWriteOutcome.failed(file.absolutePath, TagWriteFailure.SWAP)
            }
            MediaScannerScans.scan(context, file.absolutePath)
            cleanupRecoveryBackups(context)
            return TagWriteOutcome.saved(file.absolutePath)
        } catch (e: Exception) {
            Log.e("FileTagEditor", "Lyrics tag write failed for ${file.absolutePath}", e)
            if (!restoreOriginal(context, backup, uri)) keepBackup = true
            return TagWriteOutcome.failed(file.absolutePath, TagWriteFailure.DISK)
        } finally {
            working.delete()
            check.delete()
            if (!keepBackup) backup.delete()
            if (keepBackup) cleanupRecoveryBackups(context)
        }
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
