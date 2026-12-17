package com.music.myusiq.domain.models

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One user rating (1..5 stars) for one file, keyed by its normalised lowercased
 * path so it survives a MediaStore id change and a re-scan.
 */
@Entity(tableName = "track_ratings")
data class TrackRating(
    @PrimaryKey val path: String,
    val rating: Int,
    val updatedAt: Long = 0L,
)
