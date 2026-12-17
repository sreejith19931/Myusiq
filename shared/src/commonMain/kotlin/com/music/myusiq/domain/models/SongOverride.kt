package com.music.myusiq.domain.models

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "song_overrides")
data class SongOverride(
    @PrimaryKey val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val year: String = "",
    val genre: String = "",
    val hasManualArtwork: Boolean = false,
    /** Empty means "no override": the scanned value still shows. */
    @ColumnInfo(defaultValue = "''")
    val albumArtist: String = "",
    @ColumnInfo(defaultValue = "''")
    val extraArtists: String = "",
    @ColumnInfo(defaultValue = "''")
    val extraGenres: String = "",
    @ColumnInfo(defaultValue = "0")
    val trackNumber: Int = 0,
    @ColumnInfo(defaultValue = "0")
    val discNumber: Int = 0,
    @ColumnInfo(defaultValue = "''")
    val composer: String = "",
)
