package com.music.myusiq.utils.backup

import com.music.myusiq.domain.models.MoodProfile
import com.music.myusiq.domain.models.SongHistory
import com.music.myusiq.domain.models.TrackEntity
import com.music.myusiq.utils.PathNormalizer

/**
 * Turns backup rows into rows for this phone.
 *
 * MediaStore ids are local to one device: a row written on an old phone points
 * at a missing or wrong song after a restore. Every row now carries the file
 * path, so the path is resolved against this phone's MediaStore first and the
 * scanner's path hash is used when the file is not indexed. The id from the
 * file is used only when the file has no path (a backup from an older build).
 *
 * The planning is pure Kotlin so a JVM test covers it without a phone.
 */
object BackupRestorePlanner {

    /** How many rows found a track id and how many were dropped. */
    data class Counts(val resolved: Int = 0, val skipped: Int = 0) {
        operator fun plus(other: Counts) = Counts(resolved + other.resolved, skipped + other.skipped)
    }

    /** A playlist row resolved for this phone, with the library_tracks row it needs. */
    data class PlaylistTrackTarget(
        val trackId: String,
        val position: Int,
        val track: TrackEntity,
    )

    /**
     * Path first, then the scanner's path hash only when the file exists in
     * this phone's library ([existingPaths], lowercased normalised paths), then
     * the old id only when no path was stored. A missing file is unresolved
     * instead of becoming a ghost hash-id row.
     */
    fun resolveId(
        path: String?,
        legacyId: String?,
        mediaIdsByPath: Map<String, String>,
        normalize: (String) -> String = { it },
        existingPaths: Set<String> = emptySet(),
    ): String? {
        val cleanPath = path?.takeIf { it.isNotBlank() }
        if (cleanPath != null) {
            val normalised = normalize(cleanPath)
            val key = normalised.lowercase()
            mediaIdsByPath[key]?.let { return it }
            if (key in existingPaths) return PathNormalizer.canonicalId(normalised).toString()
            return null
        }
        return legacyId?.takeIf { it.isNotBlank() }
    }

    /** Favourite (and other library_tracks) rows with ids resolved for this phone. */
    fun resolveFavorites(
        entries: List<BackupTrack>,
        mediaIdsByPath: Map<String, String>,
        normalize: (String) -> String = { it },
        existingPaths: Set<String> = emptySet(),
    ): Pair<List<TrackEntity>, Counts> {
        val resolved = ArrayList<TrackEntity>(entries.size)
        val seen = HashSet<String>()
        var skipped = 0
        for (entry in entries) {
            val id = resolveId(entry.path, entry.id, mediaIdsByPath, normalize, existingPaths)
            if (id == null) {
                skipped++
                continue
            }
            if (!seen.add(id)) continue
            resolved.add(
                TrackEntity(
                    id = id,
                    title = entry.title ?: "",
                    artist = entry.artist ?: "",
                    isFavorite = entry.isFavorite,
                    waveformAmplitudes = entry.waveformAmplitudes,
                    energyScore = entry.energyScore,
                )
            )
        }
        return resolved to Counts(resolved = resolved.size, skipped = skipped)
    }

    /** Play-history rows with song ids resolved for this phone. */
    fun resolveHistory(
        entries: List<BackupHistory>,
        mediaIdsByPath: Map<String, String>,
        normalize: (String) -> String = { it },
        existingPaths: Set<String> = emptySet(),
    ): Pair<List<SongHistory>, Counts> {
        val resolved = ArrayList<SongHistory>(entries.size)
        var skipped = 0
        for (entry in entries) {
            val id = resolveId(entry.path, entry.songId, mediaIdsByPath, normalize, existingPaths)
            if (id == null) {
                skipped++
                continue
            }
            resolved.add(
                SongHistory(
                    id = 0L,
                    songId = id,
                    title = entry.title ?: "",
                    artist = entry.artist ?: "",
                    durationMs = entry.durationMs,
                    timestamp = entry.timestamp,
                )
            )
        }
        return resolved to Counts(resolved = resolved.size, skipped = skipped)
    }

    /** Mood profiles with track ids resolved for this phone. */
    fun resolveMoodProfiles(
        entries: List<BackupMoodProfile>,
        mediaIdsByPath: Map<String, String>,
        normalize: (String) -> String = { it },
        existingPaths: Set<String> = emptySet(),
    ): Pair<List<MoodProfile>, Counts> {
        val resolved = ArrayList<MoodProfile>(entries.size)
        var skipped = 0
        for (entry in entries) {
            val id = resolveId(entry.path, entry.trackId, mediaIdsByPath, normalize, existingPaths)
            if (id == null) {
                skipped++
                continue
            }
            val profile = BackupMapper.moodProfile(entry.copy(trackId = id))
            if (profile == null) {
                skipped++
                continue
            }
            resolved.add(profile)
        }
        return resolved to Counts(resolved = resolved.size, skipped = skipped)
    }

    /**
     * Playlist rows resolved for this phone. Each target carries a
     * [TrackEntity] so a song that is only in a playlist (not a favourite)
     * gets a library_tracks row; otherwise the Room relation joins nothing
     * and the restored playlist opens empty.
     */
    fun resolvePlaylistTracks(
        entries: List<BackupPlaylistTrack>,
        mediaIdsByPath: Map<String, String>,
        normalize: (String) -> String = { it },
        existingPaths: Set<String> = emptySet(),
    ): Pair<List<PlaylistTrackTarget>, Counts> {
        val resolved = ArrayList<PlaylistTrackTarget>(entries.size)
        var skipped = 0
        for (entry in entries) {
            val id = resolveId(entry.path, entry.trackId, mediaIdsByPath, normalize, existingPaths)
            if (id == null) {
                skipped++
                continue
            }
            val title = entry.title?.takeIf { it.isNotBlank() }
                ?: fallbackTitle(entry.path)
            val artist = entry.artist?.takeIf { it.isNotBlank() } ?: UNKNOWN_ARTIST
            resolved.add(
                PlaylistTrackTarget(
                    trackId = id,
                    position = entry.position,
                    track = TrackEntity(id = id, title = title, artist = artist),
                )
            )
        }
        return resolved to Counts(resolved = resolved.size, skipped = skipped)
    }

    private const val UNKNOWN_ARTIST = "Unknown Artist"

    /** File name without extension, so a path-only row still has a readable title. */
    private fun fallbackTitle(path: String?): String {
        val name = path?.substringBefore('?')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: return "Unknown Title"
        return name.substringBeforeLast('.').ifBlank { name }
    }
}
