package com.music.myusiq.utils

import android.content.Context

/** Persists the lyric offset for each song path. */
object LyricsOffsetStore {
    private const val PREFS = "lyrics_offsets"

    private fun key(path: String): String =
        "offset_" + PlatformUtils.normalizePath(path).lowercase()

    fun load(context: Context, path: String): Long {
        if (path.isBlank()) return 0L
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(key(path), 0L)
    }

    fun save(context: Context, path: String, offsetMs: Long) {
        if (path.isBlank()) return
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong(key(path), offsetMs).apply()
    }
}
