package com.music.myusiq.service

import android.content.Context
import com.music.myusiq.domain.models.Song

/**
 * The last state the widgets painted.
 *
 * A theme switch repaints the home screen widgets at once, without waiting for
 * the next playback update, and the music service may not be running at that
 * moment. The track, the play state, the position and the shuffle state are
 * kept here, so a repaint can draw the whole widget from what it already showed
 * and only change the theme.
 */
internal object WidgetSnapshotStore {

    private const val PREFS = "widget_state"

    private const val KEY_SAVED = "saved"
    private const val KEY_HAS_SONG = "has_song"
    private const val KEY_ID = "id"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"
    private const val KEY_PATH = "path"
    private const val KEY_DURATION = "duration"
    private const val KEY_ALBUM_ID = "album_id"
    private const val KEY_ALBUM = "album"
    private const val KEY_PLAYING = "is_playing"
    private const val KEY_POSITION = "position"
    private const val KEY_SHUFFLE = "shuffle"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** True after the widgets have painted at least one state. */
    fun isSaved(context: Context): Boolean = prefs(context).getBoolean(KEY_SAVED, false)

    fun save(
        context: Context,
        song: Song?,
        isPlaying: Boolean,
        position: Long,
        shuffleOn: Boolean,
    ) {
        val editor = prefs(context).edit()
            .putBoolean(KEY_SAVED, true)
            .putBoolean(KEY_HAS_SONG, song != null)
            .putBoolean(KEY_PLAYING, isPlaying)
            .putLong(KEY_POSITION, position)
            .putBoolean(KEY_SHUFFLE, shuffleOn)
        if (song != null) {
            editor.putLong(KEY_ID, song.id)
                .putString(KEY_TITLE, song.title)
                .putString(KEY_ARTIST, song.artist)
                .putString(KEY_PATH, song.path)
                .putInt(KEY_DURATION, song.duration)
                .putLong(KEY_ALBUM_ID, song.albumId)
                .putString(KEY_ALBUM, song.album)
        }
        editor.apply()
    }

    /** The track the widgets showed, or null when they showed the empty state. */
    fun song(context: Context): Song? {
        val prefs = prefs(context)
        if (!prefs.getBoolean(KEY_SAVED, false)) return null
        if (!prefs.getBoolean(KEY_HAS_SONG, false)) return null
        return Song(
            id = prefs.getLong(KEY_ID, 0L),
            title = prefs.getString(KEY_TITLE, "") ?: "",
            artist = prefs.getString(KEY_ARTIST, "") ?: "",
            path = prefs.getString(KEY_PATH, "") ?: "",
            duration = prefs.getInt(KEY_DURATION, 0),
            albumId = prefs.getLong(KEY_ALBUM_ID, 0L),
            album = prefs.getString(KEY_ALBUM, "") ?: "",
        )
    }

    fun isPlaying(context: Context): Boolean = prefs(context).getBoolean(KEY_PLAYING, false)

    fun position(context: Context): Long = prefs(context).getLong(KEY_POSITION, 0L)

    fun shuffleOn(context: Context): Boolean = prefs(context).getBoolean(KEY_SHUFFLE, false)
}
