package com.music.myusiq.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.music.myusiq.domain.models.TrackRating

@Dao
interface TrackRatingDao {
    @Query("SELECT * FROM track_ratings")
    suspend fun getAll(): List<TrackRating>

    @Query("SELECT * FROM track_ratings")
    fun getAllSync(): List<TrackRating>

    @Query("SELECT rating FROM track_ratings WHERE path = :path")
    suspend fun getRating(path: String): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rating: TrackRating)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(ratings: List<TrackRating>)

    @Query("DELETE FROM track_ratings WHERE path = :path")
    suspend fun delete(path: String)

    @Query("DELETE FROM track_ratings")
    suspend fun deleteAll()
}
