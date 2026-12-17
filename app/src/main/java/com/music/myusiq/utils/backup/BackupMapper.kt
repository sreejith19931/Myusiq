package com.music.myusiq.utils.backup

import com.music.myusiq.domain.models.CustomSmartPlaylist
import com.music.myusiq.domain.models.LyricsOverride
import com.music.myusiq.domain.models.MoodProfile
import com.music.myusiq.domain.models.PlaylistProfile
import com.music.myusiq.domain.models.SongHistory
import com.music.myusiq.domain.models.SongOverride
import com.music.myusiq.domain.models.TrackBookmark
import com.music.myusiq.domain.models.TrackEntity
import com.music.myusiq.domain.models.TrackRating

/** Converts database rows to the backup file shape and back. Pure Kotlin. */
object BackupMapper {

    fun track(entity: TrackEntity, path: String? = null) = BackupTrack(
        id = entity.id,
        path = path,
        title = entity.title,
        artist = entity.artist,
        isFavorite = entity.isFavorite,
        waveformAmplitudes = entity.waveformAmplitudes,
        energyScore = entity.energyScore,
    )

    /** Null id means the row cannot be restored, so it is dropped. */
    fun track(payload: BackupTrack): TrackEntity? =
        payload.id?.let { id ->
            TrackEntity(
                id = id,
                title = payload.title ?: "",
                artist = payload.artist ?: "",
                isFavorite = payload.isFavorite,
                waveformAmplitudes = payload.waveformAmplitudes,
                energyScore = payload.energyScore,
            )
        }

    fun history(entity: SongHistory, path: String? = null) = BackupHistory(
        songId = entity.songId,
        path = path,
        title = entity.title,
        artist = entity.artist,
        durationMs = entity.durationMs,
        timestamp = entity.timestamp,
    )

    fun history(payload: BackupHistory): SongHistory? =
        payload.songId?.let { songId ->
            SongHistory(
                songId = songId,
                title = payload.title ?: "",
                artist = payload.artist ?: "",
                durationMs = payload.durationMs,
                timestamp = payload.timestamp,
            )
        }

    fun override(entity: SongOverride) = BackupOverride(
        path = entity.path,
        title = entity.title,
        artist = entity.artist,
        album = entity.album,
        year = entity.year,
        genre = entity.genre,
        hasManualArtwork = entity.hasManualArtwork,
        albumArtist = entity.albumArtist,
        extraArtists = entity.extraArtists,
        extraGenres = entity.extraGenres,
        trackNumber = entity.trackNumber,
        discNumber = entity.discNumber,
        composer = entity.composer,
    )

    fun override(payload: BackupOverride): SongOverride? =
        payload.path?.let { path ->
            SongOverride(
                path = path,
                title = payload.title ?: "",
                artist = payload.artist ?: "",
                album = payload.album ?: "",
                year = payload.year ?: "",
                genre = payload.genre ?: "",
                hasManualArtwork = payload.hasManualArtwork,
                // Older backups left these null: no override for the new fields.
                albumArtist = payload.albumArtist ?: "",
                extraArtists = payload.extraArtists ?: "",
                extraGenres = payload.extraGenres ?: "",
                trackNumber = payload.trackNumber ?: 0,
                discNumber = payload.discNumber ?: 0,
                composer = payload.composer ?: "",
            )
        }

    fun lyrics(entity: LyricsOverride) = BackupLyrics(
        songPath = entity.songPath,
        rawLyrics = entity.rawLyrics,
    )

    fun lyrics(payload: BackupLyrics): LyricsOverride? =
        payload.songPath?.let { path ->
            LyricsOverride(songPath = path, rawLyrics = payload.rawLyrics ?: "")
        }

    fun smartPlaylist(entity: CustomSmartPlaylist) = BackupSmartPlaylist(
        name = entity.name,
        genrePattern = entity.genrePattern,
        artistPattern = entity.artistPattern,
        minPlayCount = entity.minPlayCount,
        addedWithinDays = entity.addedWithinDays,
        limitCount = entity.limitCount,
        sortMode = entity.sortMode,
        minRating = entity.minRating.coerceIn(0, 5),
    )

    fun smartPlaylist(payload: BackupSmartPlaylist): CustomSmartPlaylist? =
        payload.name?.takeIf { it.isNotBlank() }?.let { name ->
            CustomSmartPlaylist(
                name = name,
                genrePattern = payload.genrePattern ?: "",
                artistPattern = payload.artistPattern ?: "",
                minPlayCount = payload.minPlayCount,
                addedWithinDays = payload.addedWithinDays,
                limitCount = payload.limitCount,
                sortMode = payload.sortMode ?: "random",
                minRating = payload.minRating.coerceIn(0, 5),
            )
        }

    fun rating(entity: TrackRating) = BackupRating(
        path = entity.path,
        rating = entity.rating,
        updatedAt = entity.updatedAt,
    )

    /** Blank paths and zero ratings are dropped; 6+ is clamped to 5. */
    fun rating(payload: BackupRating): TrackRating? {
        val path = payload.path?.trim().orEmpty()
        if (path.isEmpty()) return null
        val value = payload.rating.coerceIn(0, 5)
        if (value <= 0) return null
        return TrackRating(path = path, rating = value, updatedAt = payload.updatedAt)
    }

    /**
     * MERGE keeps the newest copy of each rating: rows whose updatedAt is older
     * than the stored row are skipped.
     */
    fun newerRatings(existing: List<TrackRating>, incoming: List<TrackRating>): List<TrackRating> {
        val byPath = existing.associateBy { it.path }
        return incoming.filter { row ->
            val stored = byPath[row.path]
            stored == null || row.updatedAt >= stored.updatedAt
        }
    }

    fun bookmark(entity: TrackBookmark) = BackupBookmark(
        path = entity.path,
        positionMs = entity.positionMs,
        label = entity.label,
        createdAt = entity.createdAt,
    )

    /** Blank paths and non-positive positions are dropped; labels are capped. */
    fun bookmark(payload: BackupBookmark): TrackBookmark? {
        val path = payload.path?.trim()?.lowercase().orEmpty()
        if (path.isEmpty() || payload.positionMs <= 0L) return null
        return TrackBookmark(
            path = path,
            positionMs = payload.positionMs,
            label = payload.label.orEmpty().trim().take(TrackBookmark.MAX_LABEL_LENGTH),
            createdAt = payload.createdAt,
        )
    }

    /** MERGE skips a bookmark already stored at the same path and position. */
    fun newBookmarks(existing: List<TrackBookmark>, incoming: List<TrackBookmark>): List<TrackBookmark> {
        val seen = existing.map { it.path to it.positionMs }.toMutableSet()
        return incoming.filter { seen.add(it.path to it.positionMs) }
    }

    /** Null path or non-positive position cannot be restored, so it is dropped. */
    fun resumePosition(payload: BackupResumePosition): Pair<String, Long>? {
        val path = payload.path?.trim().orEmpty()
        if (path.isEmpty() || payload.positionMs <= 0L) return null
        return path to payload.positionMs
    }

    fun moodProfile(entity: MoodProfile, path: String? = null) = BackupMoodProfile(
        trackId = entity.trackId,
        path = path,
        energyScore = entity.energyScore,
        bpm = entity.bpm,
        primaryMood = entity.primaryMood,
        moodScores = entity.moodScores,
        genreTags = entity.genreTags,
        keywords = entity.keywords,
        sources = entity.sources,
        listenFeedback = entity.listenFeedback,
        listenSamples = entity.listenSamples,
        updatedAt = entity.updatedAt,
    )

    fun moodProfile(payload: BackupMoodProfile): MoodProfile? =
        payload.trackId?.let { trackId ->
            MoodProfile(
                trackId = trackId,
                energyScore = payload.energyScore,
                bpm = payload.bpm,
                primaryMood = payload.primaryMood ?: "",
                moodScores = payload.moodScores ?: "",
                genreTags = payload.genreTags ?: "",
                keywords = payload.keywords ?: "",
                sources = payload.sources ?: "",
                listenFeedback = payload.listenFeedback,
                listenSamples = payload.listenSamples,
                updatedAt = payload.updatedAt,
            )
        }

    fun playlistProfile(entity: PlaylistProfile) = BackupPlaylistProfile(
        profileKey = entity.profileKey,
        meanEnergy = entity.meanEnergy,
        meanBpm = entity.meanBpm,
        genreTokens = entity.genreTokens,
        keywordTokens = entity.keywordTokens,
        sampleSize = entity.sampleSize,
        updatedAt = entity.updatedAt,
    )

    fun playlistProfile(payload: BackupPlaylistProfile): PlaylistProfile? =
        payload.profileKey?.let { key ->
            PlaylistProfile(
                profileKey = key,
                meanEnergy = payload.meanEnergy,
                meanBpm = payload.meanBpm,
                genreTokens = payload.genreTokens ?: "",
                keywordTokens = payload.keywordTokens ?: "",
                sampleSize = payload.sampleSize,
                updatedAt = payload.updatedAt,
            )
        }
}
