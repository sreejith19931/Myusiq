package com.music.myusiq.domain.usecase

import com.music.myusiq.domain.models.Song
import com.music.myusiq.utils.rating.RatingRules
import java.io.File

/**
 * Built-in smart collections that need no rules, no network and no schema
 * change: they are evaluated locally from the library, play history and the
 * local star ratings.
 */
enum class CollectionPreset(val key: String) {
    NEVER_PLAYED("never_played"),
    UNPLAYED_SIX_MONTHS("unplayed_6_months"),
    RECENTLY_ADDED("recently_added_preset"),
    LOSSLESS_ONLY("lossless_only"),
    FAVOURITE_ARTISTS("favourite_artists"),
    TOP_RATED("top_rated");

    companion object {
        fun fromKey(key: String?): CollectionPreset? =
            entries.firstOrNull { it.key == key }
    }
}

object SmartCollectionPresets {

    /** How far back "Recently added" looks. */
    const val RECENTLY_ADDED_DAYS = 30

    /** How long a track must have been quiet to count as "Unplayed". */
    const val UNPLAYED_DAYS = 180

    /** How many artists make the "Favourite artists" collection. */
    const val TOP_ARTIST_COUNT = 5

    private const val DAY_MS = 24L * 60 * 60 * 1000

    private val LOSSLESS_EXTENSIONS = setOf(
        "flac", "wav", "wave", "aiff", "aif", "aifc", "alac", "ape", "wv", "wavpack", "dsf", "dff", "tta",
    )

    /**
     * Evaluates one preset.
     *
     * - [playCounts] and [lastPlayed] are keyed by the song id string, the
     *   same keys the history tables use.
     * - [ratings] is keyed by the normalised lowercase path (see
     *   [RatingRules.keyFor]).
     */
    fun evaluate(
        preset: CollectionPreset,
        library: List<Song>,
        playCounts: Map<String, Int> = emptyMap(),
        lastPlayed: Map<String, Long> = emptyMap(),
        ratings: Map<String, Int> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
        normalize: (String) -> String = { it },
    ): List<Song> {
        if (library.isEmpty()) return emptyList()
        return when (preset) {
            CollectionPreset.NEVER_PLAYED ->
                library.filter { (playCounts[it.id.toString()] ?: 0) <= 0 }
                    .sortedBy { it.title.lowercase() }

            CollectionPreset.UNPLAYED_SIX_MONTHS -> {
                val cutoff = nowMs - UNPLAYED_DAYS * DAY_MS
                library.filter { song ->
                    val last = lastPlayed[song.id.toString()] ?: 0L
                    last in 1L..cutoff
                }.sortedBy { lastPlayed[it.id.toString()] ?: 0L }
            }

            CollectionPreset.RECENTLY_ADDED -> {
                val cutoff = nowMs - RECENTLY_ADDED_DAYS * DAY_MS
                library.filter { song ->
                    val added = addedAtMs(song.dateAdded)
                    added > 0L && added >= cutoff
                }.sortedByDescending { addedAtMs(it.dateAdded) }
            }

            CollectionPreset.LOSSLESS_ONLY ->
                library.filter { isLossless(it.path) }
                    .sortedBy { it.title.lowercase() }

            CollectionPreset.FAVOURITE_ARTISTS -> favouriteArtists(library, playCounts)

            CollectionPreset.TOP_RATED -> library.filter { song ->
                val rating = ratings[RatingRules.keyFor(song.path, normalize)] ?: 0
                rating >= RatingRules.TOP_RATED_MIN
            }.sortedWith(
                compareByDescending<Song> { ratings[RatingRules.keyFor(it.path, normalize)] ?: 0 }
                    .thenBy { it.title.lowercase() }
            )
        }
    }

    /** Albums sometimes store seconds, sometimes milliseconds; normalise to ms. */
    fun addedAtMs(dateAdded: Long): Long =
        if (dateAdded <= 0L) 0L
        else if (dateAdded < 100_000_000_000L) dateAdded * 1000L
        else dateAdded

    fun isLossless(path: String): Boolean {
        if (path.isBlank()) return false
        val clean = path.substringBefore('?').trim()
        val ext = clean.substringAfterLast('.', "").lowercase()
        if (ext in LOSSLESS_EXTENSIONS) return true
        return File(clean).extension.lowercase() in LOSSLESS_EXTENSIONS
    }

    private fun favouriteArtists(library: List<Song>, playCounts: Map<String, Int>): List<Song> {
        val artistPlays = HashMap<String, Int>()
        var hasPlays = false
        for (song in library) {
            val plays = playCounts[song.id.toString()] ?: 0
            if (plays > 0) hasPlays = true
            artistPlays[song.artist] = (artistPlays[song.artist] ?: 0) + plays
        }
        val topArtists: List<String> = if (hasPlays) {
            artistPlays.entries.filter { it.value > 0 }
                .sortedByDescending { it.value }
                .take(TOP_ARTIST_COUNT)
                .map { it.key }
        } else {
            // No history yet: fall back to the artists with the most tracks.
            library.groupBy { it.artist }
                .entries.sortedByDescending { it.value.size }
                .take(TOP_ARTIST_COUNT)
                .map { it.key }
        }
        val topSet = topArtists.toSet()
        return library.filter { it.artist in topSet }
            .sortedWith(compareBy({ topArtists.indexOf(it.artist) }, { it.album.lowercase() }, { it.title.lowercase() }))
    }
}
