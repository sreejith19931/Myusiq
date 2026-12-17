package com.music.myusiq.utils

import com.music.myusiq.domain.models.Song
import kotlin.math.abs

/** Chooses the real delete target for a track: file, SAF document or MediaStore row. */
object TrackDeleteResolver {
    enum class Kind { MEDIA_STORE, LOCAL_FILE, CONTENT_URI }

    fun kind(song: Song): Kind {
        val path = song.path
        if (path.startsWith("content://")) return Kind.CONTENT_URI
        if (path.startsWith("file://")) return Kind.LOCAL_FILE
        val normalized = PlatformUtils.normalizePath(path)
        val hashId = abs(normalized.hashCode().toLong())
        val rawHashId = runCatching { abs(path.hashCode().toLong()) }.getOrDefault(-1L)
        if (song.id == hashId || (rawHashId >= 0L && song.id == rawHashId)) return Kind.LOCAL_FILE
        // Folder-walk tracks with a hash id and no MediaStore row still have a plain path.
        return if (path.startsWith("/")) {
            if (song.id > Int.MAX_VALUE || song.id <= 0L) Kind.LOCAL_FILE else Kind.MEDIA_STORE
        } else Kind.MEDIA_STORE
    }

    fun localPath(song: Song): String =
        PlatformUtils.normalizePath(song.path.removePrefix("file://"))
}
