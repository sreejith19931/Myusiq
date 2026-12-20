package com.music.myusiq.utils.backup

/**
 * What the user chose to put in an export file.
 *
 * Every section is on by default, so an old caller or a test that does not
 * pass sections gets the full backup. Settings covers the app preferences,
 * the folder list and the equalizer settings; history also covers mood
 * profiles, bookmarks and resume positions.
 */
data class BackupSections(
    val playlists: Boolean = true,
    val favorites: Boolean = true,
    val history: Boolean = true,
    val edits: Boolean = true,
    val lyrics: Boolean = true,
    val settings: Boolean = true,
) {
    /** True when nothing at all is selected; the export must then stop. */
    val isEmpty: Boolean
        get() = !playlists && !favorites && !history && !edits && !lyrics && !settings

    /** Compact form for an Intent extra: letters of the sections that are on. */
    fun encode(): String = buildString {
        if (playlists) append('p')
        if (favorites) append('f')
        if (history) append('h')
        if (edits) append('e')
        if (lyrics) append('l')
        if (settings) append('s')
    }

    companion object {
        val ALL = BackupSections()

        /** Missing or blank extra means the old full backup. */
        fun decode(raw: String?): BackupSections {
            if (raw == null) return ALL
            if (raw.isBlank()) return BackupSections(
                playlists = false, favorites = false, history = false,
                edits = false, lyrics = false, settings = false,
            )
            return BackupSections(
                playlists = 'p' in raw,
                favorites = 'f' in raw,
                history = 'h' in raw,
                edits = 'e' in raw,
                lyrics = 'l' in raw,
                settings = 's' in raw,
            )
        }
    }
}
