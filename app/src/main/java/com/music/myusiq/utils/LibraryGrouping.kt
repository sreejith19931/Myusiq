package com.music.myusiq.utils

import com.music.myusiq.domain.models.Song
import java.util.Locale

/**
 * How the Tracks page splits its list into sections. [NONE] keeps one flat list.
 * The sort arrow next to the sort button decides the direction of each one.
 */
enum class TrackGrouping {
    NONE,
    YEAR,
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
 * [descending] is the sort arrow: for the year it means newest first, for genre,
 * artist and album it means Z to A. It also flips the tracks inside a section.
 * Tracks with no usable value always land in one last section, so they are
 * never mixed into a real group, never shown first, and never flipped.
 */
object LibraryGrouping {

    /** Key of the single section that holds the tracks without a value. */
    const val UNKNOWN_KEY = ""

    fun group(
        songs: List<Song>,
        mode: TrackGrouping,
        descending: Boolean = false,
    ): List<TrackGroup> {
        if (!mode.isGrouped || songs.isEmpty()) return emptyList()

        val buckets = LinkedHashMap<String, MutableList<Song>>()
        for (song in songs) {
            buckets.getOrPut(keyOf(song, mode)) { ArrayList() }.add(song)
        }

        val known = buckets.filterKeys { it.isNotEmpty() }
        val sortedKeys = when (mode) {
            TrackGrouping.YEAR -> known.keys.sortedBy { it.toIntOrNull() ?: 0 }
            else -> known.keys.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it })
        }.let { if (descending) it.reversed() else it }

        val result = ArrayList<TrackGroup>(sortedKeys.size + 1)
        for (key in sortedKeys) {
            result.add(TrackGroup(label = key, songs = ordered(known.getValue(key), descending)))
        }
        // Tracks without a value: exactly one section, always at the end.
        buckets[UNKNOWN_KEY]?.let { missing ->
            result.add(
                TrackGroup(
                    label = "",
                    songs = ordered(missing, descending = false),
                    isUnknown = true,
                ),
            )
        }
        return result
    }

    /**
     * Order inside a section: title (case-insensitive), then artist, then path,
     * then id. The extra keys make the order deterministic when two tracks in
     * an album share a title, so a rescan does not shuffle them. The arrow
     * flips the whole list.
     */
    private fun ordered(songs: List<Song>, descending: Boolean): List<Song> {
        val base = songs.sortedWith(
            compareBy<Song> { it.title.lowercase(Locale.ROOT) }
                .thenBy { it.artist.lowercase(Locale.ROOT) }
                .thenBy { it.path.lowercase(Locale.ROOT) }
                .thenBy { it.id }
        )
        return if (descending) base.reversed() else base
    }

    /** Grouping key for one song; an empty string means "no value". */
    fun keyOf(song: Song, mode: TrackGrouping): String = when (mode) {
        TrackGrouping.NONE -> song.id.toString()
        TrackGrouping.YEAR -> YearParser.parse(song.year)?.toString().orEmpty()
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
