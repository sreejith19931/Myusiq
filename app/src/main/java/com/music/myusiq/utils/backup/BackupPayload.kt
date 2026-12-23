package com.music.myusiq.utils.backup

/**
 * Wire format of a Myusiq backup file.
 *
 * Every field is nullable: Gson fills fields by reflection, so a field that an
 * older backup does not have stays null instead of crashing the reader. Always
 * read these values through the null-safe helpers in the mapper.
 */
data class BackupPayload(
    var format: String? = FORMAT_NAME,
    var formatVersion: Int = FORMAT_VERSION,
    var appVersion: String? = null,
    var createdAt: Long = 0L,
    var playlists: List<BackupPlaylist>? = null,
    var tracks: List<BackupTrack>? = null,
    var history: List<BackupHistory>? = null,
    var overrides: List<BackupOverride>? = null,
    var lyrics: List<BackupLyrics>? = null,
    var smartPlaylists: List<BackupSmartPlaylist>? = null,
    var moodProfiles: List<BackupMoodProfile>? = null,
    var playlistProfiles: List<BackupPlaylistProfile>? = null,
    var prefs: List<BackupPref>? = null,
    var folders: List<BackupPref>? = null,
    /** Hardware equaliser profiles (music_player_equalizer_settings). Version 3. */
    var eqPrefs: List<BackupPref>? = null,
    /** Star ratings keyed by file path. Version 3, optional. */
    var ratings: List<BackupRating>? = null,
    /** Manual track bookmarks. Version 3, optional. */
    var bookmarks: List<BackupBookmark>? = null,
    /** Long-track resume spots (PlaybackPersistence). Version 3, optional. */
    var resumePositions: List<BackupResumePosition>? = null,
    /**
     * Encoded [BackupSections] chosen for this export. Null in files written
     * before the marker existed; [BackupSections.presentIn] then infers the
     * sections from the lists that are present.
     */
    var sections: String? = null,
) {
    companion object {
        const val FORMAT_NAME = "myusiq-backup"
        /** 3 adds the hardware EQ file and track ratings; older files still read. */
        const val FORMAT_VERSION = 3

        /** Backup written by 1.8.2 and older: no format tag, no version. */
        const val LEGACY_FORMAT_VERSION = 1
    }
}

data class BackupPlaylist(
    var name: String? = null,
    var createdAt: Long = 0L,
    var tracks: List<BackupPlaylistTrack>? = null,
)

data class BackupPlaylistTrack(
    /** MediaStore id on the phone that wrote the file. Not stable across devices. */
    var trackId: String? = null,
    var position: Int = 0,
    /**
     * File path of the row, which IS stable across devices. A restore on a new
     * phone resolves this to the id that phone uses.
     */
    var path: String? = null,
    /** Title and artist, so a playlist-only track gets a library_tracks row back. */
    var title: String? = null,
    var artist: String? = null,
)

data class BackupTrack(
    var id: String? = null,
    var title: String? = null,
    var artist: String? = null,
    var isFavorite: Boolean = false,
    var waveformAmplitudes: String? = null,
    var energyScore: Int = -1,
    /** Stable file path of the row; resolves the id on a new phone. */
    var path: String? = null,
)

data class BackupHistory(
    var songId: String? = null,
    var title: String? = null,
    var artist: String? = null,
    var durationMs: Long = 0L,
    var timestamp: Long = 0L,
    /** Stable file path of the played track; resolves the id on a new phone. */
    var path: String? = null,
)

data class BackupOverride(
    var path: String? = null,
    var title: String? = null,
    var artist: String? = null,
    var album: String? = null,
    var year: String? = null,
    var genre: String? = null,
    var hasManualArtwork: Boolean = false,
    var albumArtist: String? = null,
    var extraArtists: String? = null,
    var extraGenres: String? = null,
    var trackNumber: Int? = null,
    var discNumber: Int? = null,
    var composer: String? = null,
)

data class BackupLyrics(
    var songPath: String? = null,
    var rawLyrics: String? = null,
)

data class BackupSmartPlaylist(
    var name: String? = null,
    var genrePattern: String? = null,
    var artistPattern: String? = null,
    var minPlayCount: Int = 0,
    var addedWithinDays: Int = 0,
    var limitCount: Int = 0,
    var sortMode: String? = null,
    /** 0 = any rating; missing in older backups, which reads as 0. */
    var minRating: Int = 0,
)

data class BackupRating(
    var path: String? = null,
    var rating: Int = 0,
    var updatedAt: Long = 0L,
)

data class BackupBookmark(
    var path: String? = null,
    var positionMs: Long = 0L,
    var label: String? = null,
    var createdAt: Long = 0L,
)

data class BackupResumePosition(
    var path: String? = null,
    var positionMs: Long = 0L,
)

data class BackupMoodProfile(
    var trackId: String? = null,
    var energyScore: Int = -1,
    var bpm: Int = -1,
    var primaryMood: String? = null,
    var moodScores: String? = null,
    var genreTags: String? = null,
    var keywords: String? = null,
    var sources: String? = null,
    var listenFeedback: Double = 0.0,
    var listenSamples: Int = 0,
    var updatedAt: Long = 0L,
    /** Stable file path of the track; resolves the id on a new phone. */
    var path: String? = null,
)

data class BackupPlaylistProfile(
    var profileKey: String? = null,
    var meanEnergy: Double = 0.0,
    var meanBpm: Double = 0.0,
    var genreTokens: String? = null,
    var keywordTokens: String? = null,
    var sampleSize: Int = 0,
    var updatedAt: Long = 0L,
)

/**
 * One stored preference value, kept as text plus its type name so it can go
 * back into SharedPreferences with the same type.
 */
data class BackupPref(
    var key: String? = null,
    var type: String? = null,
    var value: String? = null,
) {
    companion object {
        const val TYPE_BOOLEAN = "boolean"
        const val TYPE_INT = "int"
        const val TYPE_LONG = "long"
        const val TYPE_FLOAT = "float"
        const val TYPE_STRING = "string"
        const val TYPE_STRING_SET = "stringSet"
    }
}
