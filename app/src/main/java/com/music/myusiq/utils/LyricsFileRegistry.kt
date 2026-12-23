package com.music.myusiq.utils

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/**
 * The record of the `.lrc` files this app wrote.
 *
 * The app may only delete files it created. Sidecar lyrics that the user made,
 * and every `.txt` file, are never in this record and are never deleted.
 */
class LyricsFileRegistry(private val store: Store) {

    interface Store {
        fun read(): Set<String>
        fun write(paths: Set<String>)
    }

    /** Records one file the app just wrote. Non-`.lrc` paths are ignored. */
    fun record(path: String) {
        if (path.isBlank() || !isLyricFile(path)) return
        val current = store.read().toMutableSet()
        if (current.add(path)) store.write(current)
    }

    fun forget(path: String) {
        val current = store.read().toMutableSet()
        if (current.remove(path)) store.write(current)
    }

    fun forgetAll(paths: Collection<String>) {
        val current = store.read().toMutableSet()
        if (current.removeAll(paths.toSet())) store.write(current)
    }

    fun recorded(): Set<String> = store.read()

    /**
     * The recorded files that still exist. Only `.lrc` files are ever returned,
     * so a `.txt` lyrics file of the user's own is safe even if it is recorded.
     */
    fun removableFiles(exists: (String) -> Boolean = { File(it).isFile }): List<String> =
        recorded()
            .filter { isLyricFile(it) }
            .filter { exists(it) }
            .sorted()

    class PrefsStore(private val prefs: SharedPreferences) : Store {
        override fun read(): Set<String> =
            prefs.getStringSet(KEY_WRITTEN, emptySet()).orEmpty().toSet()

        override fun write(paths: Set<String>) {
            prefs.edit().putStringSet(KEY_WRITTEN, paths).apply()
        }
    }

    companion object {
        const val PREFS = "lyrics_files"
        const val KEY_WRITTEN = "written_lrc"

        fun isLyricFile(path: String): Boolean = path.endsWith(".lrc", ignoreCase = true)

        fun forApp(context: Context): LyricsFileRegistry = LyricsFileRegistry(
            PrefsStore(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)),
        )
    }
}

/**
 * File names for the app-private lyric copies.
 *
 * Copies used to be stored as `<baseName>.lrc`, so `/A/Intro.mp3` and
 * `/B/Intro.mp3` shared one file. The name now carries a short hash of the
 * full normalised track path. [legacyFileName] is only kept so copies made by
 * older versions can still be found, migrated and deleted.
 */
object LyricsCopyKey {
    private const val HASH_BYTES = 8
    private val INVALID = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

    /** Hash of the full normalised path, 16 lowercase hex characters. */
    fun pathHash(normalizedPath: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(normalizedPath.toByteArray(Charsets.UTF_8))
        val out = StringBuilder(HASH_BYTES * 2)
        for (i in 0 until HASH_BYTES) {
            val b = digest[i].toInt() and 0xFF
            out.append("0123456789abcdef"[b ushr 4])
            out.append("0123456789abcdef"[b and 0x0F])
        }
        return out.toString()
    }

    /** Per-track name: readable base name plus the path hash. */
    fun fileName(normalizedPath: String, baseName: String): String {
        val safeBase = baseName.trim().replace(INVALID, "_").ifBlank { "lyrics" }
        return "$safeBase.${pathHash(normalizedPath)}.lrc"
    }

    /** Basename-only name written before copies were keyed per track. */
    fun legacyFileName(baseName: String): String = "$baseName.lrc"
}

/** What a "clear all lyrics" run will delete, shown before it starts. */
data class LyricsCleanupPlan(
    val files: List<String>,
    val folders: List<String>,
) {
    val count: Int get() = files.size

    /** Folder names for the dialog, for example "Music, Downloads". */
    fun folderLabel(): String = folders.joinToString(", ")

    companion object {
        fun fromFiles(files: List<String>): LyricsCleanupPlan = LyricsCleanupPlan(
            files = files,
            folders = files
                .mapNotNull { File(it).parentFile?.name?.takeIf { name -> name.isNotBlank() } }
                .distinct()
                .sorted(),
        )
    }
}
