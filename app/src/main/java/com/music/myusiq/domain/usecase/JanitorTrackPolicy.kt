package com.music.myusiq.domain.usecase

import android.content.Context
import com.music.myusiq.domain.models.JanitorUpdateItem
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.SuggestedMetadataItem
import org.json.JSONArray

/**
 * One definition of what the Janitor considers a messy/unknown track, plus
 * the one key format used to remember a dismissed match. Every caller (scan,
 * review sheet, settings, background workers) shares these rules so a track
 * cannot be "messy" in one place and "clean" in another.
 */
object JanitorTrackPolicy {

    const val PREFS_NAME = "app_prefs"
    const val KEY_DISMISSED_MATCHES = "janitor_dismissed_matches"
    private const val KEY_DISMISSED_ORDER = "janitor_dismissed_matches_order"
    private const val MAX_DISMISSED = 500

    private val GENERIC_TITLE = Regex("(?i)^(track|audio|sound|recording|song)[_\\s\\-]*\\d*$")
    private val FILE_EXTENSION = Regex("(?i)\\.(mp3|m4a|flac|wav|aac|ogg|opus|wma)$")
    private val URL_CLUTTER = Regex("(?i)\\b(www\\.|https?://)?[a-z0-9\\-]+\\.(com|net|org|io|me|co|info|biz)\\b")
    private val VIDEO_CLUTTER = Regex(
        "(?i)[(\\[{].*?(official|music\\s+video|official\\s+audio|lyric\\s+video|hd\\s+1080p|4k|visualizer|y2mate|ytmp3).*?[)\\]}]"
    )

    private val UNKNOWN_VALUES = setOf(
        "", "<unknown>", "unknown", "unknown artist", "unknown album", "unknown title",
    )

    fun isMessyOrUnknownTrack(song: Song): Boolean {
        val title = song.title.trim().lowercase()
        val artist = song.artist.trim().lowercase()
        val album = song.album.trim().lowercase()
        return isUnknown(artist) || isUnknown(album) ||
            FILE_EXTENSION.containsMatchIn(title) ||
            GENERIC_TITLE.matches(title) ||
            title.contains("_") ||
            URL_CLUTTER.containsMatchIn(title) ||
            VIDEO_CLUTTER.containsMatchIn(title)
    }

    fun isUnknown(value: String?): Boolean =
        (value?.trim()?.lowercase() ?: "") in UNKNOWN_VALUES

    fun dismissalKey(songId: String, title: String, artist: String): String =
        "$songId|${title.trim().lowercase()}|${artist.trim().lowercase()}"

    fun dismissalKey(songId: String, match: SuggestedMetadataItem): String =
        dismissalKey(songId, match.suggestedTitle, match.suggestedArtist)

    fun dismissalKey(item: JanitorUpdateItem): String =
        item.dismissKey.ifBlank {
            dismissalKey(item.songId, item.proposedEdit.title, item.proposedEdit.artist)
        }

    fun loadDismissed(context: Context): Set<String> = try {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_DISMISSED_MATCHES, emptySet())
            ?.toSet() ?: emptySet()
    } catch (_: Exception) {
        emptySet()
    }

    fun addDismissed(context: Context, keys: Collection<String>) {
        val valid = keys.filter { it.isNotBlank() }
        if (valid.isEmpty()) return
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val existingSet = prefs.getStringSet(KEY_DISMISSED_MATCHES, emptySet())?.toSet() ?: emptySet()
            val ordered = LinkedHashSet<String>()
            // Preserve insertion order from the order array when available.
            val orderJson = prefs.getString(KEY_DISMISSED_ORDER, null)
            if (!orderJson.isNullOrBlank()) {
                runCatching {
                    val array = JSONArray(orderJson)
                    for (i in 0 until array.length()) {
                        val key = array.optString(i)
                        if (key.isNotBlank() && key in existingSet) ordered.add(key)
                    }
                }
            }
            existingSet.sorted().forEach { if (it !in ordered) ordered.add(it) }
            valid.forEach {
                ordered.remove(it)
                ordered.add(it)
            }
            while (ordered.size > MAX_DISMISSED) {
                val oldest = ordered.firstOrNull() ?: break
                ordered.remove(oldest)
            }
            prefs.edit()
                .putStringSet(KEY_DISMISSED_MATCHES, ordered.toSet())
                .putString(KEY_DISMISSED_ORDER, JSONArray(ordered.toList()).toString())
                .apply()
        } catch (_: Exception) {
            // Preferences failure must never break the review flow.
        }
    }
}
