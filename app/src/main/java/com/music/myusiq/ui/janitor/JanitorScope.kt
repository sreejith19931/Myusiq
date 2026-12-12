package com.music.myusiq.ui.janitor

import android.content.Context
import com.music.myusiq.domain.models.Song

/** One music folder the Janitor can be limited to. */
data class JanitorFolder(
    val path: String,
    val name: String,
    val trackCount: Int,
)

/** How much the Janitor will look at. */
data class JanitorScopeSummary(
    val folderCount: Int,
    val trackCount: Int,
    val isAll: Boolean,
)

/**
 * The folder scope of the Library Janitor.
 *
 * An empty choice means every folder, which is how the Janitor worked before
 * the scope existed. The choice is remembered, so the next pass starts on the
 * same folders.
 */
object JanitorScope {

    const val PREFS_NAME = "app_prefs"
    const val KEY_FOLDERS = "janitor_scope_folders"

    /** The folder a track sits in. */
    fun folderOf(path: String): String = path.substringBeforeLast('/', "")

    fun nameOf(folderPath: String): String =
        folderPath.substringAfterLast('/').ifEmpty { "Root" }

    /** Every folder in the library, with its track count, sorted by name. */
    fun folders(songs: List<Song>): List<JanitorFolder> =
        songs.groupBy { folderOf(it.path) }
            .map { (path, tracks) -> JanitorFolder(path, nameOf(path), tracks.size) }
            .sortedBy { it.name.lowercase() }

    /** The tracks in the chosen folders. An empty choice keeps every track. */
    fun filter(songs: List<Song>, chosen: Set<String>): List<Song> =
        if (chosen.isEmpty()) songs else songs.filter { folderOf(it.path) in chosen }

    /** The count to show before a pass starts. */
    fun summary(songs: List<Song>, chosen: Set<String>): JanitorScopeSummary {
        val scoped = filter(songs, chosen)
        val folders = scoped.map { folderOf(it.path) }.distinct().size
        return JanitorScopeSummary(
            folderCount = folders,
            trackCount = scoped.size,
            isAll = chosen.isEmpty(),
        )
    }

    fun load(store: JanitorScopeStore): Set<String> = store.read()

    fun save(store: JanitorScopeStore, chosen: Set<String>) = store.write(chosen)

    fun load(context: Context): Set<String> = load(PrefsJanitorScopeStore(context))

    fun save(context: Context, chosen: Set<String>) = save(PrefsJanitorScopeStore(context), chosen)
}

/** Where the remembered folder choice is kept. */
interface JanitorScopeStore {
    fun read(): Set<String>
    fun write(folders: Set<String>)
}

/** The remembered folder choice, in the app's own preferences. */
class PrefsJanitorScopeStore(private val context: Context) : JanitorScopeStore {

    override fun read(): Set<String> =
        context.getSharedPreferences(JanitorScope.PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(JanitorScope.KEY_FOLDERS, emptySet())
            ?.toSet()
            ?: emptySet()

    override fun write(folders: Set<String>) {
        context.getSharedPreferences(JanitorScope.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(JanitorScope.KEY_FOLDERS, folders)
            .apply()
    }
}
