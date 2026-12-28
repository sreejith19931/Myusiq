package com.music.myusiq.utils

import android.content.Context
import com.music.myusiq.domain.models.Song
import org.json.JSONArray
import java.io.File

/**
 * Remembers which tracks the Library Janitor has already reviewed or fixed,
 * keyed by a fingerprint of the file path, its metadata and its current file
 * stats.
 *
 * The record lives in the app's own files folder (external when available,
 * with an internal fallback). It is never written to a public folder: on
 * modern Android that write fails silently, and it also puts app data where
 * the user did not ask for it. If the user (or another app) later edits the
 * tags or replaces the file, the fingerprint changes and the track is
 * reviewed again.
 */
object JanitorProcessedCache {
    private const val FILE_NAME = "janitor_processed.json"
    private const val MAX_ENTRIES = 2000
    private val lock = Any()

    @Volatile
    private var memoryCache: LinkedHashSet<String>? = null

    fun fingerprintOf(
        path: String,
        title: String,
        artist: String,
        album: String,
        year: String? = null,
        genre: String? = null,
        size: Long = 0L,
        mtime: Long = 0L,
    ): String =
        listOf(
            PlatformUtils.normalizePath(path).lowercase(),
            title.trim().lowercase(),
            artist.trim().lowercase(),
            album.trim().lowercase(),
            YearParser.parse(year)?.toString().orEmpty(),
            GenreNormalizer.normalize(genre).orEmpty().lowercase(),
            size.toString(),
            mtime.toString(),
        ).joinToString("|")

    fun fingerprint(song: Song): String =
        fingerprintOfFile(
            path = song.path,
            title = song.title,
            artist = song.artist,
            album = song.album,
            year = song.year,
            genre = song.genre,
        )

    /**
     * Builds the fingerprint for values that were just written to disk, reading
     * the file's current size and modified time. Call from an IO context.
     */
    fun fingerprintOfFile(
        path: String,
        title: String,
        artist: String,
        album: String,
        year: String? = null,
        genre: String? = null,
    ): String {
        val file = File(path)
        val size = runCatching { if (file.exists()) file.length() else 0L }.getOrDefault(0L)
        val mtime = runCatching { if (file.exists()) file.lastModified() else 0L }.getOrDefault(0L)
        return fingerprintOf(
            path = path,
            title = title,
            artist = artist,
            album = album,
            year = year,
            genre = genre,
            size = size,
            mtime = mtime,
        )
    }

    /** Old four-field fingerprint, kept so existing records still match. */
    private fun legacyFingerprint(song: Song): String =
        listOf(
            PlatformUtils.normalizePath(song.path).lowercase(),
            song.title.trim().lowercase(),
            song.artist.trim().lowercase(),
            song.album.trim().lowercase(),
        ).joinToString("|")

    fun isProcessed(context: Context, song: Song): Boolean {
        val current = fingerprint(song)
        val legacy = legacyFingerprint(song)
        val snapshot = synchronized(lock) { loadLocked(context).toSet() }
        return current in snapshot || legacy in snapshot
    }

    fun hasRecords(context: Context): Boolean =
        synchronized(lock) { loadLocked(context).isNotEmpty() }

    /**
     * Forgets every reviewed fingerprint. Used by "Rescan & Fix All Tracks",
     * which is the explicit way to review the whole library again.
     */
    fun clear(context: Context) {
        synchronized(lock) {
            try {
                context.getExternalFilesDir(null)?.let { File(it, FILE_NAME).delete() }
            } catch (_: Exception) {}
            try {
                File(context.filesDir, FILE_NAME).delete()
            } catch (_: Exception) {}
            memoryCache = LinkedHashSet()
        }
    }

    /** Records fingerprints built from post-fix values (path + new metadata). */
    fun markProcessedFingerprints(context: Context, fingerprints: Collection<String>) {
        val valid = fingerprints.filter { it.isNotBlank() }
        if (valid.isEmpty()) return
        synchronized(lock) {
            val set = loadLocked(context)
            var changed = false
            for (fp in valid) {
                // Re-adding moves the fingerprint to the newest position.
                set.remove(fp)
                set.add(fp)
                changed = true
            }
            if (!changed) return
            while (set.size > MAX_ENTRIES) {
                val oldest = set.firstOrNull() ?: break
                set.remove(oldest)
            }
            saveLocked(context, set)
        }
    }

    fun markProcessed(context: Context, songs: Collection<Song>) {
        markProcessedFingerprints(context, songs.map { fingerprint(it) })
    }

    private fun saveLocked(context: Context, set: LinkedHashSet<String>) {
        val json = JSONArray()
        set.forEach { json.put(it) }
        val text = json.toString()
        var saved = false
        try {
            context.getExternalFilesDir(null)?.let { appDir ->
                if (!appDir.exists()) appDir.mkdirs()
                File(appDir, FILE_NAME).writeText(text)
                saved = true
            }
        } catch (_: Exception) {}
        if (!saved) {
            try {
                val appDir = context.filesDir
                if (!appDir.exists()) appDir.mkdirs()
                File(appDir, FILE_NAME).writeText(text)
            } catch (_: Exception) {}
        }
        memoryCache = set
    }

    private fun loadLocked(context: Context): LinkedHashSet<String> {
        memoryCache?.let { return it }
        val set = LinkedHashSet<String>()
        val externalFile = try {
            context.getExternalFilesDir(null)?.let { File(it, FILE_NAME) }
        } catch (_: Exception) { null }
        val internalFile = try {
            File(context.filesDir, FILE_NAME)
        } catch (_: Exception) { null }
        val appFile = listOfNotNull(externalFile, internalFile).firstOrNull {
            it.exists() && it.length() > 0
        }
        if (appFile != null) {
            try {
                val arr = JSONArray(LyricsText.read(appFile))
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let { set.add(it) }
                }
                while (set.size > MAX_ENTRIES) {
                    val oldest = set.firstOrNull() ?: break
                    set.remove(oldest)
                }
            } catch (_: Exception) {}
        }
        memoryCache = set
        return set
    }
}
