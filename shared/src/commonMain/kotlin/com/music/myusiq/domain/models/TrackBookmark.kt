package com.music.myusiq.domain.models

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A manual spot in a track: a timestamp plus an optional label. The path is
 * the normalised lowercased path, the same key the rating table uses.
 */
@Entity(tableName = "track_bookmarks", indices = [Index(value = ["path"])])
data class TrackBookmark(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val path: String,
    val positionMs: Long,
    val label: String = "",
    val createdAt: Long = 0L,
) {
    companion object {
        const val MAX_LABEL_LENGTH = 80
    }
}
