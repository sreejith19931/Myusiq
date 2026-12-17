package com.music.myusiq.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.music.myusiq.domain.models.TrackBookmark

@Dao
interface TrackBookmarkDao {
    @Query("SELECT * FROM track_bookmarks WHERE path = :path ORDER BY positionMs ASC, id ASC")
    suspend fun getForPath(path: String): List<TrackBookmark>

    @Query("SELECT * FROM track_bookmarks ORDER BY path ASC, positionMs ASC, id ASC")
    suspend fun getAll(): List<TrackBookmark>

    @Query("SELECT * FROM track_bookmarks ORDER BY path ASC, positionMs ASC, id ASC")
    fun getAllSync(): List<TrackBookmark>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(bookmark: TrackBookmark): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(bookmarks: List<TrackBookmark>)

    @Query("DELETE FROM track_bookmarks WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM track_bookmarks")
    suspend fun deleteAll()
}
