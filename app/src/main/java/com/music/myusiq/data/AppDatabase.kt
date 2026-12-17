package com.music.myusiq.data

import androidx.room.Database
import androidx.room.RoomDatabase
import com.music.myusiq.domain.models.*
import com.music.myusiq.data.dao.*

@Database(
    entities = [
        Playlist::class,
        SongHistory::class,
        TrackEntity::class,
        PlaylistTrackCrossRef::class,
        SongOverride::class,
        LyricsOverride::class,
        SearchHistory::class,
        MoodProfile::class,
        PlaylistProfile::class,
        com.music.myusiq.domain.models.CustomSmartPlaylist::class,
        com.music.myusiq.domain.models.TrackRating::class,
        com.music.myusiq.domain.models.TrackBookmark::class,
    ],
    version = 22,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun songHistoryDao(): SongHistoryDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun songDao(): SongDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun moodDao(): MoodDao
    abstract fun customSmartPlaylistDao(): com.music.myusiq.data.dao.CustomSmartPlaylistDao
    abstract fun trackRatingDao(): com.music.myusiq.data.dao.TrackRatingDao
    abstract fun trackBookmarkDao(): com.music.myusiq.data.dao.TrackBookmarkDao
}
