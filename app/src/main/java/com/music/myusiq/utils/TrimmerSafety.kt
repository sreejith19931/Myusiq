package com.music.myusiq.utils

import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.min

/**
 * Pure policy helpers for the audio trimmer: safe replace checks, file naming,
 * format planning, free-space checks, fade gain, waveform cache keys and the
 * rollback store. No Android types, so unit tests can prove each rule.
 */
object TrimmerSafety {
    const val MIME_MP3 = "audio/mpeg"
    const val MIME_M4A = "audio/mp4"
    const val MIME_WAV = "audio/wav"

    /** Fallback reserve kept free on top of the expected write size. */
    const val SPACE_RESERVE_BYTES = 8L * 1024L * 1024L

    /** A saved selection must cover at least this much audio. */
    const val MIN_SAVE_SELECTION_MS = 50f

    /** Output is re-encoded to lossless WAV when a fade is asked for. */
    const val REENCODE_EXTENSION = "wav"

    fun extensionOf(name: String): String {
        val clean = name.substringAfterLast('/', name)
        val dot = clean.lastIndexOf('.')
        if (dot <= 0 || dot == clean.length - 1) return ""
        val ext = clean.substring(dot + 1).lowercase(Locale.ROOT)
        return if (ext.length in 1..5 && ext.all { it.isLetterOrDigit() }) ext else ""
    }

    fun mimeForExtension(extension: String): String = when (extension.lowercase(Locale.ROOT)) {
        "mp3" -> MIME_MP3
        "m4a", "mp4", "aac" -> MIME_M4A
        "wav" -> MIME_WAV
        "ogg", "oga" -> "audio/ogg"
        "opus" -> "audio/opus"
        "flac" -> "audio/flac"
        "webm" -> "audio/webm"
        "3gp", "3gpp" -> "audio/3gpp"
        "amr" -> "audio/amr"
        else -> "audio/*"
    }

    fun isCopySupported(mime: String): Boolean {
        val m = mime.lowercase(Locale.ROOT)
        return m == "audio/mpeg" || m == "audio/mp4" || m == "audio/m4a" ||
            m == "audio/aac" || m == "audio/3gpp" ||
            m == "audio/webm" || m.startsWith("audio/opus") || m.contains("webm")
    }

    /** Fades need sample gain, and unsupported formats need a decode; both use the WAV path. */
    fun shouldReencode(mime: String, fadeIn: Boolean, fadeOut: Boolean): Boolean =
        fadeIn || fadeOut || !isCopySupported(mime)

    fun outputExtension(sourceExtension: String, reencode: Boolean): String =
        if (reencode) REENCODE_EXTENSION else sourceExtension.lowercase(Locale.ROOT).ifBlank { "mp3" }

    fun outputMime(sourceExtension: String, reencode: Boolean): String =
        if (reencode) MIME_WAV else mimeForExtension(outputExtension(sourceExtension, false))

    /**
     * Builds one safe file name (with extension) from user input. Illegal
     * characters become '_', a typed matching extension is not doubled, and
     * the result is never blank, '.', '..' or longer than 120 characters.
     */
    fun displayName(raw: String, extension: String, fallbackBase: String): String {
        val ext = extension.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        val fallback = fallbackBase.trim().ifBlank { "Trimmed" }
        var base = raw.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
        if (ext.isNotEmpty()) {
            val suffix = ".$ext"
            if (base.lowercase(Locale.ROOT).endsWith(suffix)) {
                base = base.dropLast(suffix.length)
            }
        }
        base = base.trim().trim('.', ' ').replace(Regex("\\s+"), " ")
        if (base.isBlank() || base == "." || base == ".." || base.all { it == '_' }) base = fallback
        base = base.take(120).trim('.', ' ')
        if (base.isBlank()) base = fallback
        return if (ext.isEmpty()) base else "$base.$ext"
    }

    /** Adds " (1)", " (2)" ... until [exists] is false, so a saved file never overwrites another. */
    fun uniqueDisplayName(displayName: String, extension: String, exists: (String) -> Boolean): String {
        if (!exists(displayName)) return displayName
        val ext = extension.lowercase(Locale.ROOT)
        val suffix = if (ext.isNotEmpty() && displayName.lowercase(Locale.ROOT).endsWith(".$ext")) ".$ext" else ""
        val base = if (suffix.isNotEmpty()) displayName.dropLast(suffix.length) else displayName
        var i = 1
        while (i < 10_000) {
            val candidate = "$base ($i)$suffix"
            if (!exists(candidate)) return candidate
            i++
        }
        return "$base (${System.currentTimeMillis()})$suffix"
    }

    fun normalizePath(path: String): String = path.replace('\\', '/').replace(Regex("/+"), "/").trimEnd('/')

    /**
     * True only when the MediaStore row id equals the library song id AND the
     * row's data path is the song's own path. This stops Replace from using a
     * path-hash id or a stale id to overwrite another song.
     */
    fun isTrustedReplaceRow(songId: Long, songPath: String, rowId: Long, rowPath: String?): Boolean {
        if (songId <= 0L || songId != rowId) return false
        if (songPath.isBlank() || songPath.startsWith("content://", ignoreCase = true)) return false
        if (rowPath.isNullOrBlank()) return false
        val a = normalizePath(songPath)
        val b = normalizePath(rowPath)
        return a.isNotEmpty() && a == b
    }

    fun requiredTemporaryBytes(sourceSize: Long, replace: Boolean): Long {
        val size = sourceSize.coerceAtLeast(0L)
        // Replace needs a persistent backup copy plus the trimmed temp file.
        return if (replace) (size * 2).coerceAtLeast(0L) else size
    }

    fun hasEnoughSpace(requiredBytes: Long, availableBytes: Long, reserveBytes: Long = SPACE_RESERVE_BYTES): Boolean {
        if (requiredBytes <= 0L) return true
        if (availableBytes <= 0L) return false
        val needed = if (requiredBytes > Long.MAX_VALUE - reserveBytes) Long.MAX_VALUE else requiredBytes + reserveBytes
        return availableBytes >= needed
    }

    fun validSelection(startMs: Float, endMs: Float, durationMs: Float): Boolean {
        if (!startMs.isFinite() || !endMs.isFinite() || !durationMs.isFinite()) return false
        if (durationMs <= 0f || startMs < 0f || endMs > durationMs + 1f) return false
        return (endMs - startMs) >= MIN_SAVE_SELECTION_MS
    }

    /** Linear gain (0..1) at [timeInClipMs] for a clip of [clipDurationMs]. */
    fun fadeGainMs(timeInClipMs: Float, clipDurationMs: Float, fadeInMs: Float, fadeOutMs: Float): Float {
        if (clipDurationMs <= 0f) return 0f
        var g = 1f
        val t = timeInClipMs.coerceIn(0f, clipDurationMs)
        if (fadeInMs > 0f && t < fadeInMs) g = min(g, (t / fadeInMs).coerceIn(0f, 1f))
        if (fadeOutMs > 0f) {
            val remain = clipDurationMs - t
            if (remain < fadeOutMs) g = min(g, (remain / fadeOutMs).coerceIn(0f, 1f))
        }
        return g.coerceIn(0f, 1f)
    }

    /** Fade length in frames, never longer than half of the clip. */
    fun fadeFrames(clipFrames: Int, sampleRate: Int, fadeMs: Int): Int {
        if (clipFrames <= 0 || sampleRate <= 0 || fadeMs <= 0) return 0
        val frames = (sampleRate.toLong() * fadeMs / 1000L).toInt()
        return frames.coerceIn(0, clipFrames / 2)
    }

    /** Snaps [timeMs] to the quietest waveform window within [radiusMs]. */
    fun snapToQuietest(
        amplitudes: List<Float>,
        timeMs: Float,
        durationMs: Float,
        radiusMs: Float,
    ): Float {
        if (amplitudes.isEmpty() || durationMs <= 0f || radiusMs <= 0f) return timeMs
        val n = amplitudes.size
        val step = durationMs / n
        val from = ((timeMs - radiusMs).coerceAtLeast(0f) / step).toInt().coerceIn(0, n - 1)
        val to = ((timeMs + radiusMs).coerceAtMost(durationMs) / step).toInt().coerceIn(0, n - 1)
        if (from > to) return timeMs
        var best = from
        for (i in from..to) {
            if (amplitudes[i] < amplitudes[best]) best = i
        }
        return ((best + 0.5f) * step).coerceIn(0f, durationMs)
    }

    /** "mm:ss.mmm" for trimmer readouts. */
    fun formatTimeMs(ms: Float): String {
        val total = if (ms.isFinite()) ms.coerceAtLeast(0f).toLong() else 0L
        val minutes = total / 60000L
        val seconds = (total % 60000L) / 1000L
        val milli = total % 1000L
        return String.format(Locale.US, "%02d:%02d.%03d", minutes, seconds, milli)
    }

    /**
     * Parses "mm:ss(.ms)" or plain seconds ("12.5") into milliseconds, clamped
     * to the song. Returns null for text that is not a time.
     */
    fun parseTimeInput(text: String, durationMs: Float): Float? {
        val raw = text.trim().replace(',', '.')
        if (raw.isEmpty()) return null
        val valueMs: Float? = if (raw.contains(':')) {
            val parts = raw.split(':')
            if (parts.size != 2) {
                null
            } else {
                val minutes = parts[0].trim().toFloatOrNull()
                val seconds = parts[1].trim().toFloatOrNull()
                if (minutes == null || seconds == null || minutes < 0f || seconds < 0f || seconds >= 60f) {
                    null
                } else {
                    minutes * 60000f + seconds * 1000f
                }
            }
        } else {
            raw.toFloatOrNull()?.let { it * 1000f }
        }
        if (valueMs == null || !valueMs.isFinite() || valueMs < 0f) return null
        return valueMs.coerceIn(0f, durationMs.coerceAtLeast(0f))
    }

    /** Stable cache key for a trimmed waveform, bound to path, size and modified time. */
    fun waveformCacheKey(path: String, size: Long, lastModified: Long): String {
        val digest = MessageDigest.getInstance("MD5")
        val bytes = digest.digest("$path|$size|$lastModified".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** Parses WAV info from the header. Null when the bytes are not a PCM WAV header. */
    fun readWavInfo(header: ByteArray): WavInfo? {
        if (header.size < 44) return null
        fun tag(offset: Int, text: String): Boolean {
            if (offset + text.length > header.size) return false
            for (i in text.indices) if (header[offset + i].toInt().toChar() != text[i]) return false
            return true
        }
        if (!tag(0, "RIFF") || !tag(8, "WAVE") || !tag(12, "fmt ") || !tag(36, "data")) return null
        fun le16(offset: Int) = (header[offset].toInt() and 0xFF) or ((header[offset + 1].toInt() and 0xFF) shl 8)
        fun le32(offset: Int) = le16(offset) or (le16(offset + 2) shl 16)
        val format = le16(20)
        val channels = le16(22)
        val sampleRate = le32(24)
        val bits = le16(34)
        val dataSize = le32(40)
        if (format != 1 || channels <= 0 || sampleRate <= 0 || bits != 16) return null
        return WavInfo(channels, sampleRate, bits, dataSize, le32(4))
    }

    data class WavInfo(val channels: Int, val sampleRate: Int, val bits: Int, val dataBytes: Int, val riffSize: Int)

    /** Builds a 44-byte PCM WAV header for 16-bit little-endian audio. */
    fun wavHeader(dataBytes: Long, channels: Int, sampleRate: Int): ByteArray {
        val byteRate = sampleRate * channels * 2
        val out = ByteArray(44)
        fun put(offset: Int, text: String) {
            for (i in text.indices) out[offset + i] = text[i].code.toByte()
        }
        fun le32(offset: Int, value: Long) {
            out[offset] = (value and 0xFF).toByte()
            out[offset + 1] = ((value shr 8) and 0xFF).toByte()
            out[offset + 2] = ((value shr 16) and 0xFF).toByte()
            out[offset + 3] = ((value shr 24) and 0xFF).toByte()
        }
        fun le16(offset: Int, value: Int) {
            out[offset] = (value and 0xFF).toByte()
            out[offset + 1] = ((value shr 8) and 0xFF).toByte()
        }
        put(0, "RIFF"); le32(4, (36 + dataBytes).coerceAtLeast(36).toInt().toLong())
        put(8, "WAVE"); put(12, "fmt "); le32(16, 16)
        le16(20, 1); le16(22, channels); le32(24, sampleRate.toLong())
        le32(28, byteRate.toLong()); le16(32, channels * 2); le16(34, 16)
        put(36, "data"); le32(40, dataBytes)
        return out
    }

    /** Removes one ID3v2 frame (for example TLEN) from an ID3v2.3/v2.4 tag header. */
    fun stripId3v2Frame(tag: ByteArray, frameId: String): ByteArray {
        if (tag.size < 10 || tag[0] != 'I'.code.toByte() || tag[1] != 'D'.code.toByte() || tag[2] != '3'.code.toByte()) return tag
        val major = tag[3].toInt() and 0xFF
        if (major != 3 && major != 4) return tag
        val size = ((tag[6].toInt() and 0x7F) shl 21) or ((tag[7].toInt() and 0x7F) shl 14) or
            ((tag[8].toInt() and 0x7F) shl 7) or (tag[9].toInt() and 0x7F)
        if (10 + size > tag.size) return tag
        val kept = java.io.ByteArrayOutputStream()
        var pos = 10
        val end = 10 + size
        var changed = false
        while (pos + 10 <= end) {
            val id = String(tag, pos, 4, Charsets.ISO_8859_1)
            if (id == "\u0000\u0000\u0000\u0000") break // padding to the end
            val frameSize = if (major == 4) {
                ((tag[pos + 4].toInt() and 0x7F) shl 21) or ((tag[pos + 5].toInt() and 0x7F) shl 14) or
                    ((tag[pos + 6].toInt() and 0x7F) shl 7) or (tag[pos + 7].toInt() and 0x7F)
            } else {
                ((tag[pos + 4].toInt() and 0xFF) shl 24) or ((tag[pos + 5].toInt() and 0xFF) shl 16) or
                    ((tag[pos + 6].toInt() and 0xFF) shl 8) or (tag[pos + 7].toInt() and 0xFF)
            }
            if (frameSize <= 0 || pos + 10 + frameSize > end) break
            if (id == frameId) {
                changed = true
            } else {
                kept.write(tag, pos, 10 + frameSize)
            }
            pos += 10 + frameSize
        }
        if (!changed) return tag
        val body = kept.toByteArray()
        val header = tag.copyOfRange(0, 10)
        val newSize = body.size
        header[6] = ((newSize shr 21) and 0x7F).toByte()
        header[7] = ((newSize shr 14) and 0x7F).toByte()
        header[8] = ((newSize shr 7) and 0x7F).toByte()
        header[9] = (newSize and 0x7F).toByte()
        return header + body
    }

    /** Appends the source's ID3v1 block (last 128 bytes starting with "TAG") when the output lacks one. */
    fun appendId3v1IfMissing(source: File, output: File): Boolean {
        return try {
            if (!source.isFile || !output.isFile) return false
            val srcV1 = readTrailingId3v1(source) ?: return false
            if (readTrailingId3v1(output) != null) return false
            FileOutputStream(output, true).use { it.write(srcV1) }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun readTrailingId3v1(file: File): ByteArray? {
        if (file.length() < 128) return null
        val bytes = ByteArray(128)
        java.io.RandomAccessFile(file, "r").use { raf ->
            raf.seek(file.length() - 128)
            raf.readFully(bytes)
        }
        return if (bytes[0] == 'T'.code.toByte() && bytes[1] == 'A'.code.toByte() && bytes[2] == 'G'.code.toByte()) bytes else null
    }

    /**
     * Persistent rollback store for Replace. A staged backup lives in app
     * files (not cache) until the new file is fully written and checked, so a
     * process kill mid-save can be rolled back on the next trimmer open.
     */
    class TrimmerBackupStore(private val dir: File) {
        data class BackupRecord(
            val id: String,
            val mediaUri: String,
            val originalPath: String,
            val backupFile: File,
            val metaFile: File,
        )

        fun stage(id: String, mediaUri: String, originalPath: String, originalFile: File): File {
            dir.mkdirs()
            val backup = File(dir, "$id.bak")
            val meta = File(dir, "$id.meta")
            FileOutputStream(backup).use { out ->
                originalFile.inputStream().use { input -> input.copyTo(out) }
                out.flush()
                runCatching { out.fd.sync() }
            }
            val body = listOf(
                "1",
                encode(mediaUri),
                encode(originalPath),
                originalFile.length().toString(),
            ).joinToString("\n")
            val tmp = File(dir, "$id.meta.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(body.toByteArray(Charsets.UTF_8))
                out.flush()
                runCatching { out.fd.sync() }
            }
            if (!tmp.renameTo(meta)) {
                tmp.copyTo(meta, overwrite = true)
                tmp.delete()
            }
            return backup
        }

        fun listPending(): List<BackupRecord> {
            val metas = dir.listFiles { f -> f.isFile && f.name.endsWith(".meta") } ?: return emptyList()
            return metas.mapNotNull { meta ->
                val id = meta.name.removeSuffix(".meta")
                val lines = runCatching { meta.readLines(Charsets.UTF_8) }.getOrNull() ?: return@mapNotNull null
                if (lines.size < 4 || lines[0] != "1") return@mapNotNull null
                val backup = File(dir, "$id.bak")
                if (!backup.isFile) return@mapNotNull null
                val mediaUri = runCatching { decode(lines[1]) }.getOrNull() ?: return@mapNotNull null
                val originalPath = runCatching { decode(lines[2]) }.getOrNull() ?: return@mapNotNull null
                BackupRecord(id, mediaUri, originalPath, backup, meta)
            }.sortedBy { it.metaFile.lastModified() }
        }

        fun markCommitted(id: String) {
            File(dir, "$id.bak").delete()
            File(dir, "$id.meta").delete()
        }

        private fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")
        private fun decode(text: String): String = URLDecoder.decode(text, "UTF-8")
    }

    /** Small LRU file cache for the 2000-window trimmer waveform, keyed by path/size/time. */
    class TrimmerWaveformCache(private val dir: File, private val maxFiles: Int = 40) {
        fun read(key: String): String? {
            val file = File(dir, "$key.wave")
            if (!file.isFile) return null
            return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()?.takeIf { it.isNotBlank() }
                ?.also { runCatching { file.setLastModified(System.currentTimeMillis()) } }
        }

        fun write(key: String, waveform: String) {
            if (waveform.isBlank()) return
            runCatching {
                dir.mkdirs()
                val target = File(dir, "$key.wave")
                val tmp = File(dir, "$key.wave.tmp")
                tmp.writeText(waveform, Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                prune()
            }
        }

        private fun prune() {
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".wave") } ?: return
            if (files.size <= maxFiles) return
            files.sortedBy { it.lastModified() }.take(files.size - maxFiles).forEach { it.delete() }
        }
    }
}
