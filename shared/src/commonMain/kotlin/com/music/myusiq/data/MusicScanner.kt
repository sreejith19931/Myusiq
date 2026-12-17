package com.music.myusiq.data

interface MusicScanner {
    /**
     * Reads the library. The folder walk (plain files and document trees) runs
     * only when [deep] is true, which the manual rescan sets: a normal refresh
     * reads MediaStore alone, so a big card does not cost seconds each time.
     */
    suspend fun scanAllSongs(deep: Boolean = false): List<RawSong>
    fun getBlacklistedFolderPaths(): Set<String>
    fun getAllowedFolderUris(): Set<String>
    fun toggleFolderBlacklist(path: String, isIncluded: Boolean)
    fun addAllowedFolderUri(path: String)
}

data class RawSong(
    val id: Long,
    val title: String,
    val artist: String,
    val path: String,
    val duration: Int,
    val albumId: Long,
    val album: String,
    val genre: String,
    val dateAdded: Long,
    val size: Long,
    /** Four-digit year the store or the file gave, or null when the file has none. */
    val year: String? = null,
    val albumArtist: String = "",
    /** Extra artists beyond [artist], joined with "; ". */
    val extraArtists: String = "",
    /** Extra genres beyond [genre], joined with "; ". */
    val extraGenres: String = "",
    val trackNumber: Int = 0,
    val discNumber: Int = 0,
    val composer: String = "",
)
