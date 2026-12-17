package com.music.myusiq.utils

import com.music.myusiq.data.RawSong

/**
 * How a scanned file is identified.
 *
 * The same file can be found twice: once by MediaStore and once by the folder
 * walk, or twice under two different media ids. The path plus the size is the
 * same for both, so it is used to keep one row.
 */
object SongIdentity {

    /** One key for one file: the normalised path and its size in bytes. */
    fun key(path: String, size: Long): String =
        PlatformUtils.normalizePath(path).lowercase() + "|" + size

    /** Keeps the first row of every file and drops the copies. */
    fun dedupe(songs: List<RawSong>): List<RawSong> = songs.distinctBy { key(it.path, it.size) }
}

/**
 * How deep the folder walk may go.
 *
 * A big card can hold thousands of folders, and a walk without a cap made a
 * refresh cost seconds. Six levels cover Music/Artist/Album/Disc/track.mp3
 * with room for one more folder, and stop a symlink loop.
 */
object ScanDepth {

    const val MAX_DEPTH = 6

    /** True while a folder at [depth] (the root is 0) may be entered. */
    fun mayEnter(depth: Int): Boolean = depth < MAX_DEPTH
}
