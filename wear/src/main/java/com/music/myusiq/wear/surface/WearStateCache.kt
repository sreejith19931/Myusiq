package com.music.myusiq.wear.surface

import android.content.Context

/**
 * Last playback state the phone pushed to the watch, kept in a small private
 * preference file so a tile or a complication can read it without binding to
 * the media controller or waiting for the Wear data layer.
 */
object WearStateCache {

    private const val PREFS = "wear_surface_cache"
    private const val KEY_PLAYING = "isPlaying"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"

    fun save(context: Context, snapshot: WearNowPlayingSnapshot) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PLAYING, snapshot.isPlaying)
            .putString(KEY_TITLE, snapshot.title)
            .putString(KEY_ARTIST, snapshot.artist)
            .apply()
    }

    fun read(context: Context): WearNowPlayingSnapshot {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return WearSurfaceState.snapshot(
            isPlaying = prefs.getBoolean(KEY_PLAYING, false),
            title = prefs.getString(KEY_TITLE, null),
            artist = prefs.getString(KEY_ARTIST, null),
        )
    }
}
