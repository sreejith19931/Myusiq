package com.music.myusiq.service

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import com.music.myusiq.utils.PlatformUtils

val Context.playbackDataStore: DataStore<Preferences> by preferencesDataStore(name = "player_prefs_v4")

/**
 * Encodes the saved queue as a small JSON array of strings, and reads the old
 * "a|b|c" form left by 1.8.x builds. A file name can contain a pipe, so the
 * old form split real paths in two (fix list item 14). Pure Kotlin, so a plain
 * JVM test covers it.
 */
object QueueCodec {

    fun encode(paths: List<String>): String = buildString {
        append('[')
        paths.forEachIndexed { index, path ->
            if (index > 0) append(',')
            append('"')
            path.forEach { ch ->
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    else -> append(ch)
                }
            }
            append('"')
        }
        append(']')
    }

    fun decode(raw: String): List<String> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()
        if (!text.startsWith("[")) {
            // The old form.
            return text.split("|").filter { it.isNotEmpty() }
        }
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var inString = false
        var escaped = false
        for (ch in text) {
            when {
                escaped -> {
                    current.append(ch)
                    escaped = false
                }
                ch == '\\' && inString -> escaped = true
                ch == '"' -> {
                    if (inString) {
                        out.add(current.toString())
                        current.setLength(0)
                    }
                    inString = !inString
                }
                inString -> current.append(ch)
            }
        }
        return out.filter { it.isNotEmpty() }
    }
}

/**
 * The per-track playback spots, as one small text block: `ms<TAB>path` per
 * line. A path can hold a tab or a newline, so both are escaped. Pure Kotlin,
 * so a plain JVM test covers it.
 *
 * One saved position per queue says nothing about where the listener is in a
 * 40 minute talk: every long track keeps its own spot.
 */
object ResumeCodec {

    private const val MAX_ENTRIES = 200
    private const val TAB = '\t'
    private const val NEWLINE = '\n'

    fun encode(positions: Map<String, Long>): String = buildString {
        // Keep the newest entries; a map that grows without a bound would make
        // the preference file grow with it.
        positions.entries.toList().takeLast(MAX_ENTRIES).forEachIndexed { index, entry ->
            if (index > 0) append(NEWLINE)
            append(entry.value).append(TAB).append(escape(entry.key))
        }
    }

    fun decode(raw: String): Map<String, Long> {
        if (raw.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, Long>()
        for (line in raw.split(NEWLINE)) {
            val tab = line.indexOf(TAB)
            if (tab <= 0) continue
            val ms = line.substring(0, tab).toLongOrNull() ?: continue
            val path = unescape(line.substring(tab + 1))
            if (path.isNotBlank() && ms > 0L) out[path] = ms
        }
        return out
    }

    /**
     * MERGE keeps the further spot for tracks present in both maps and adds
     * every track only one side knows. Pure Kotlin, so a JVM test covers it.
     */
    fun merge(existing: Map<String, Long>, incoming: Map<String, Long>): Map<String, Long> {
        val out = LinkedHashMap(existing)
        incoming.forEach { (path, ms) ->
            if (path.isNotBlank() && ms > 0L) {
                val old = out[path] ?: 0L
                if (ms > old) {
                    out.remove(path)
                    out[path] = ms
                }
            }
        }
        return out
    }

    private fun escape(path: String): String = buildString {
        path.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                TAB -> append("\\t")
                NEWLINE -> append("\\n")
                else -> append(ch)
            }
        }
    }

    private fun unescape(text: String): String = buildString {
        var index = 0
        while (index < text.length) {
            val ch = text[index]
            if (ch == '\\' && index + 1 < text.length) {
                when (val next = text[index + 1]) {
                    't' -> append(TAB)
                    'n' -> append(NEWLINE)
                    '\\' -> append('\\')
                    else -> append(next)
                }
                index += 2
            } else {
                append(ch)
                index++
            }
        }
    }
}

class PlaybackPersistence(private val context: Context) {

    companion object {
        val KEY_LAST_SONG_PATH = stringPreferencesKey("last_song_path_v4")
        val KEY_LAST_POSITION = longPreferencesKey("last_position_v4")
        val KEY_SAVED_QUEUE_PATHS = stringPreferencesKey("saved_queue_paths_v4")
        val KEY_RESUME_POSITIONS = stringPreferencesKey("resume_positions_v1")
        val KEY_BOOKMARKS = stringPreferencesKey("track_bookmarks_v1")
    }

    suspend fun saveLastSongPath(songPath: String) {
        val normalizedPath = PlatformUtils.normalizePath(songPath)
        context.playbackDataStore.edit { preferences ->
            preferences[KEY_LAST_SONG_PATH] = normalizedPath
        }
    }

    suspend fun saveLastPosition(position: Long) {
        if (position < 0) return
        context.playbackDataStore.edit { preferences ->
            preferences[KEY_LAST_POSITION] = position
        }
    }

    val lastSongPath: Flow<String?> = context.playbackDataStore.data.map { preferences ->
        preferences[KEY_LAST_SONG_PATH]
    }

    val lastPosition: Flow<Long> = context.playbackDataStore.data.map { preferences ->
        preferences[KEY_LAST_POSITION] ?: 0L
    }

    /**
     * The queue is stored as a JSON array. A file name can contain a pipe, so
     * the old "a|b|c" form split real paths in two.
     */
    suspend fun saveCurrentQueue(queuePaths: List<String>) {
        val normalizedPaths = queuePaths.map { PlatformUtils.normalizePath(it) }
        val encoded = QueueCodec.encode(normalizedPaths)
        context.playbackDataStore.edit { preferences ->
            preferences[KEY_SAVED_QUEUE_PATHS] = encoded
        }
    }

    suspend fun getSavedQueuePaths(): List<String> {
        val prefs = context.playbackDataStore.data.firstOrNull() ?: return emptyList()
        val raw = prefs[KEY_SAVED_QUEUE_PATHS] ?: return emptyList()
        if (raw.isEmpty()) return emptyList()
        return QueueCodec.decode(raw)
    }

    // ---------------------------------------------------- per-track resume

    /** Every saved long-track spot, keyed by normalised path. */
    suspend fun getResumePositions(): Map<String, Long> {
        val prefs = context.playbackDataStore.data.firstOrNull() ?: return emptyMap()
        val raw = prefs[KEY_RESUME_POSITIONS] ?: return emptyMap()
        return ResumeCodec.decode(raw)
    }

    suspend fun saveResumePosition(songPath: String, positionMs: Long) {
        if (positionMs <= 0L) return
        val normalized = PlatformUtils.normalizePath(songPath)
        context.playbackDataStore.edit { preferences ->
            val current = ResumeCodec.decode(preferences[KEY_RESUME_POSITIONS].orEmpty())
                .toMutableMap()
            // Remove first so the map keeps the newest entry at the end, which
            // is what the size cap drops from.
            current.remove(normalized)
            current[normalized] = positionMs
            preferences[KEY_RESUME_POSITIONS] = ResumeCodec.encode(current)
        }
    }

    suspend fun clearResumePosition(songPath: String) {
        val normalized = PlatformUtils.normalizePath(songPath)
        context.playbackDataStore.edit { preferences ->
            val current = ResumeCodec.decode(preferences[KEY_RESUME_POSITIONS].orEmpty())
                .toMutableMap()
            if (current.remove(normalized) != null) {
                preferences[KEY_RESUME_POSITIONS] = ResumeCodec.encode(current)
            }
        }
    }

    // ---------------------------------------------------- track bookmarks

    /** Every saved bookmark, keyed by normalised path. */
    suspend fun getBookmarks(): Map<String, List<TrackBookmark>> {
        val prefs = context.playbackDataStore.data.firstOrNull() ?: return emptyMap()
        return BookmarkCodec.decode(prefs[KEY_BOOKMARKS].orEmpty())
    }

    suspend fun bookmarksFor(songPath: String): List<TrackBookmark> {
        val normalized = PlatformUtils.normalizePath(songPath)
        return getBookmarks()[normalized].orEmpty()
    }

    suspend fun addBookmark(songPath: String, positionMs: Long): List<TrackBookmark> {
        if (positionMs <= 0L) return emptyList()
        val normalized = PlatformUtils.normalizePath(songPath)
        var updated: List<TrackBookmark> = emptyList()
        context.playbackDataStore.edit { preferences ->
            val current = BookmarkCodec.decode(preferences[KEY_BOOKMARKS].orEmpty()).toMutableMap()
            val list = BookmarkCodec.add(current[normalized].orEmpty(), positionMs)
            current[normalized] = list
            updated = list
            preferences[KEY_BOOKMARKS] = BookmarkCodec.encode(current)
        }
        return updated
    }

    suspend fun removeBookmark(songPath: String, positionMs: Long): List<TrackBookmark> {
        val normalized = PlatformUtils.normalizePath(songPath)
        var updated: List<TrackBookmark> = emptyList()
        context.playbackDataStore.edit { preferences ->
            val current = BookmarkCodec.decode(preferences[KEY_BOOKMARKS].orEmpty()).toMutableMap()
            val list = BookmarkCodec.remove(current[normalized].orEmpty(), positionMs)
            if (list.isEmpty()) current.remove(normalized) else current[normalized] = list
            updated = list
            preferences[KEY_BOOKMARKS] = BookmarkCodec.encode(current)
        }
        return updated
    }

    /** REPLACE restore: the saved spots become exactly [positions]. */
    suspend fun replaceResumePositions(positions: Map<String, Long>) {
        val clean = positions.entries
            .filter { it.key.isNotBlank() && it.value > 0L }
            .associate { PlatformUtils.normalizePath(it.key) to it.value }
        context.playbackDataStore.edit { preferences ->
            if (clean.isEmpty()) {
                preferences.remove(KEY_RESUME_POSITIONS)
            } else {
                preferences[KEY_RESUME_POSITIONS] = ResumeCodec.encode(clean)
            }
        }
    }

    /** MERGE restore: keeps the further saved spot for each track. */
    suspend fun mergeResumePositions(positions: Map<String, Long>) {
        val incoming = positions.entries
            .filter { it.key.isNotBlank() && it.value > 0L }
            .associate { PlatformUtils.normalizePath(it.key) to it.value }
        if (incoming.isEmpty()) return
        context.playbackDataStore.edit { preferences ->
            val current = ResumeCodec.decode(preferences[KEY_RESUME_POSITIONS].orEmpty())
            preferences[KEY_RESUME_POSITIONS] = ResumeCodec.encode(ResumeCodec.merge(current, incoming))
        }
    }

}
