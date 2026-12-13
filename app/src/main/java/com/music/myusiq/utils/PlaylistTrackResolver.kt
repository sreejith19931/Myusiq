package com.music.myusiq.utils

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import com.music.myusiq.utils.AppLog as Log
import kotlin.math.abs

/**
 * Turns a track path into the id this device uses for it, and back.
 *
 * A backup used to store only the MediaStore id of each playlist row. Those
 * ids are local to one phone: after a restore on a new device every row joined
 * nothing and the playlists opened empty. The path is the stable part, so the
 * backup carries it and the restore resolves it here.
 *
 * The scanner gives a song one of two ids: the MediaStore id, or the absolute
 * hash of its normalised path for a file the media database does not index.
 * Both cases are handled, so a playlist of files in an unindexed folder also
 * resolves.
 */
object PlaylistTrackResolver {

    private const val TAG = "PlaylistTrackResolver"

    /** MediaStore stops accepting more than about 999 arguments in one query. */
    private const val CHUNK = 500

    /** Path the scanner would give this song when MediaStore does not know it. */
    fun hashedIdFor(path: String): String = abs(normalised(path).hashCode().toLong()).toString()

    /**
     * The storage-normalised path. Falls back to the raw path when the platform
     * helper cannot answer (no storage, or a plain JVM test).
     */
    private fun normalised(path: String): String =
        runCatching { PlatformUtils.normalizePath(path) }.getOrDefault(path)

    /**
     * The id to store in a playlist for a backup row: the path first, because
     * it survives a new phone, then the id the backup was written with.
     */
    fun resolveTrackId(
        path: String?,
        legacyTrackId: String?,
        mediaIdsByPath: Map<String, String>,
    ): String? {
        val trimmed = path?.takeIf { it.isNotBlank() }
        if (trimmed != null) {
            val key = normalised(trimmed).lowercase()
            mediaIdsByPath[key]?.let { return it }
            return hashedIdFor(trimmed)
        }
        return legacyTrackId?.takeIf { it.isNotBlank() }
    }

    /** File paths for the given MediaStore ids, for writing a backup. */
    fun mediaStorePathsById(context: Context, ids: Collection<String>): Map<String, String> {
        val numeric = ids.mapNotNull { it.toLongOrNull() }.distinct()
        if (numeric.isEmpty()) return emptyMap()
        val result = HashMap<String, String>(numeric.size)
        numeric.chunked(CHUNK).forEach { chunk ->
            val selection = "${MediaStore.Audio.Media._ID} IN (${chunk.joinToString(",")})"
            try {
                context.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA),
                    selection,
                    null,
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val path = cursor.getString(1) ?: continue
                        result[cursor.getLong(0).toString()] = path
                    }
                }
            } catch (e: Exception) {
                // A refused or missing media store is not fatal: those rows go
                // into the backup without a path and fall back to their id.
                Log.w(TAG, "Could not read the path of ${chunk.size} track(s)", e)
            }
        }
        return result
    }

    /** Every indexed audio file, keyed by its normalised lowercase path. */
    fun mediaStoreIdsByPath(context: Context): Map<String, String> {
        val result = HashMap<String, String>()
        try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA),
                null,
                null,
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val path = cursor.getString(1) ?: continue
                    result[PlatformUtils.normalizePath(path).lowercase()] = cursor.getLong(0).toString()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the library paths from the media store", e)
        }
        return result
    }

    /** Content uri for a track id, used when a resolved row needs artwork. */
    fun contentUriFor(trackId: String): android.net.Uri? =
        trackId.toLongOrNull()?.let { ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it) }
}
