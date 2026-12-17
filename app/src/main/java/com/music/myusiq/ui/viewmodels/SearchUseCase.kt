package com.music.myusiq.ui.viewmodels

import android.content.Context
import com.music.myusiq.DatabaseProvider
import com.music.myusiq.domain.models.SearchHistory
import com.music.myusiq.domain.models.Song
import com.music.myusiq.utils.TransliterationUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SearchUseCase(context: Context) {
    // The database is opened inside the IO blocks. A field initialiser ran on
    // the main thread and made the first search wait for a cold open (and any
    // pending migration).
    private val appContext = context.applicationContext

    private fun searchDao() = DatabaseProvider.getDatabase(appContext).searchHistoryDao()

    suspend fun getRecentSearches(limit: Int): List<String> = withContext(Dispatchers.IO) {
        searchDao().getRecentSearches(limit)
    }

    suspend fun saveSearchQuery(query: String) = withContext(Dispatchers.IO) {
        if (query.length >= 3) {
            searchDao().upsertSearch(SearchHistory(query))
            // Keep the table bounded: the newest 100 queries only.
            searchDao().trimToNewest(100)
        }
    }

    /**
     * [lyricPaths] holds the songs whose lyric text matched the query, already
     * lowercased. They are found in the database by the caller, because a
     * lyric scan is only worth doing for a real word.
     */
    fun filterSongs(
        songs: List<Song>,
        query: String,
        lyricPaths: Set<String> = emptySet(),
    ): List<Song> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return songs
        // A typed number can only mean a year here, so the check is one prefix
        // test per song: "199" finds 1990 to 1999, "1999" finds that year.
        val yearQuery = trimmed.takeIf { it.length in 1..4 && it.all(Char::isDigit) }
        val transliteratedQuery = TransliterationUtil.transliterate(trimmed)
        val hasTransliteration = TransliterationUtil.isAvailable()

        return songs.filter { song ->
            song.title.contains(trimmed, ignoreCase = true) ||
            song.artist.contains(trimmed, ignoreCase = true) ||
            song.album.contains(trimmed, ignoreCase = true) ||
            song.genre.contains(trimmed, ignoreCase = true) ||
            song.albumArtist.contains(trimmed, ignoreCase = true) ||
            song.extraArtists.contains(trimmed, ignoreCase = true) ||
            song.extraGenres.contains(trimmed, ignoreCase = true) ||
            song.composer.contains(trimmed, ignoreCase = true) ||
            (yearQuery != null && song.year?.startsWith(yearQuery) == true) ||
            // A line of the lyric is a match too: users remember the line, not
            // the title. song.path is already normalised by the repository.
            (lyricPaths.isNotEmpty() && lyricPaths.contains(song.path.lowercase())) ||
            (hasTransliteration && (
                TransliterationUtil.transliterate(song.title).contains(trimmed, ignoreCase = true) ||
                TransliterationUtil.transliterate(song.artist).contains(trimmed, ignoreCase = true) ||
                TransliterationUtil.transliterate(song.title).contains(transliteratedQuery, ignoreCase = true) ||
                TransliterationUtil.transliterate(song.artist).contains(transliteratedQuery, ignoreCase = true)
            ))
        }
    }

    companion object {
        /**
         * Escapes the LIKE wildcards so a query of "%" or "_" searches for
         * that character instead of matching every lyric.
         */
        fun escapeLikePattern(text: String): String = buildString {
            text.forEach { ch ->
                when (ch) {
                    '\\', '%', '_' -> {
                        append('\\')
                        append(ch)
                    }
                    else -> append(ch)
                }
            }
        }
    }
}
