package com.music.myusiq.utils

import com.music.myusiq.domain.models.Song
import java.util.Locale

/** How the Tracks page splits its list into sections. [NONE] keeps one flat list. */
enum class TrackGrouping {
    NONE,
    YEAR_NEWEST,
    YEAR_OLDEST,
    GENRE,
    ARTIST,
    ALBUM,
    ;

    val isGrouped: Boolean get() = this != NONE
}

/**
 * One section of the Tracks page: [label] is what the header shows, and
 * [isUnknown] marks the single section that collects tracks with no value.
 */
data class TrackGroup(
    val label: String,
    val songs: List<Song>,
    val isUnknown: Boolean = false,
) {
    val count: Int get() = songs.size
}

/**
 * Splits an already loaded song list into sections. Pure and cheap: one pass to
 * bucket, one sort of the buckets, one sort inside each bucket. The list that
 * comes in is never changed.
 *
 * Tracks with no usable value always land in one last section, so they are
 * never mixed into a real group and never shown first.
 */
object LibraryGrouping {

    /** Header text for tracks without a value, resolved by the caller's strings. */
    const val UNKNOWN_KEY = ""

    fun group(songs: List<Song>, mode: TrackGrouping): List<TrackGroup> {
        if (!mode.isGrouped || songs.isEmpty()) return emptyList()

        val buckets = LinkedHashMap<String, MutableList<Song>>()
        val labels = HashMap<String, String>()

        for (song in songs) {
            val key = keyOf(song, mode)
            buckets.getOrPut(key) { ArrayList() }.add(song)
            // Years stay the four stored digits, so the header reads "1999".
            if (key.isNotEmpty()) labels.getOrPut(key) { key }
        }

        val known = buckets.filterKeys { it.isNotEmpty() }
        val sortedKeys = when (mode) {
            TrackGrouping.YEAR_NEWEST -> known.keys.sortedByDescending { it.toIntOrNull() ?: 0 }
            TrackGrouping.YEAR_OLDEST -> known.keys.sortedBy { it.toIntOrNull() ?: 0 }
            else -> known.keys.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it })
        }

        val result = ArrayList<TrackGroup>(sortedKeys.size + 1)
        for (key in sortedKeys) {
            val groupSongs = known.getValue(key).sortedBy { it.title.lowercase(Locale.ROOT) }
            result.add(TrackGroup(label = labels[key] ?: key, songs = groupSongs))
        }
        // Tracks without a value: exactly one section, always at the end.
        buckets[UNKNOWN_KEY]?.let { missing ->
            result.add(
                TrackGroup(
                    label = "",
                    songs = missing.sortedBy { it.title.lowercase(Locale.ROOT) },
                    isUnknown = true,
                ),
            )
        }
        return result
    }

    /** Grouping key for one song; an empty string means "no value". */
    fun keyOf(song: Song, mode: TrackGrouping): String = when (mode) {
        TrackGrouping.NONE -> song.id.toString()
        TrackGrouping.YEAR_NEWEST, TrackGrouping.YEAR_OLDEST ->
            YearParser.parse(song.year)?.toString().orEmpty()
        TrackGrouping.GENRE -> GenreNormalizer.normalize(song.genre).orEmpty()
        TrackGrouping.ARTIST -> song.artist.trim().takeUnless { isPlaceholder(it) }.orEmpty()
        TrackGrouping.ALBUM -> song.album.trim().takeUnless { isPlaceholder(it) }.orEmpty()
    }

    private fun isPlaceholder(value: String): Boolean {
        if (value.isEmpty()) return true
        val lower = value.lowercase(Locale.ROOT)
        return lower == "unknown" || lower == "<unknown>" || lower == "unknown artist" ||
            lower == "unknown album" || lower == "null" || value == "-"
    }
}
