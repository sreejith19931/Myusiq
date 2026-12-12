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
