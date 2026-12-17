package com.music.myusiq.service

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.widget.RemoteViews
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.music.myusiq.R
import com.music.myusiq.domain.models.Song
import java.io.File

/** Shared widget helpers: palette lookup, state cache, theme painting and artwork loading. */
object WidgetRendering {

    private const val STATE_PREFS = "myusiq_widget_state"
    private const val KEY_HAS_STATE = "has_state"
    private const val KEY_SONG = "song"
    private const val KEY_ID = "id"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"
    private const val KEY_PATH = "path"
    private const val KEY_DURATION = "duration"
    private const val KEY_ALBUM_ID = "album_id"
    private const val KEY_ALBUM = "album"
    private const val KEY_IS_PLAYING = "is_playing"
    private const val KEY_POSITION = "position"
    private const val KEY_SHUFFLE = "shuffle"

    /** Palette from the app's saved theme mode and palette; "System" follows the phone. */
    fun paletteFor(context: Context): WidgetPalette {
        val app = context.applicationContext
        val themeMode = com.music.myusiq.utils.MyusiqPrefs
            .cachedThemeMode(app, WidgetTheme.DEFAULT_THEME_MODE)
        val colorStyle = com.music.myusiq.utils.MyusiqPrefs
            .cachedColorStyle(app, WidgetTheme.DEFAULT_COLOR_STYLE)
        val systemNight = (context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        return WidgetTheme.resolve(themeMode, colorStyle, systemNight)
    }

    fun saveState(context: Context, song: Song?, isPlaying: Boolean, currentPos: Long, shuffleOn: Boolean) {
        val prefs = context.applicationContext
            .getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_HAS_STATE, true)
            .putBoolean(KEY_SONG, song != null)
            .putLong(KEY_ID, song?.id ?: 0L)
            .putString(KEY_TITLE, song?.title ?: "")
            .putString(KEY_ARTIST, song?.artist ?: "")
            .putString(KEY_PATH, song?.path ?: "")
            .putInt(KEY_DURATION, song?.duration ?: 0)
            .putLong(KEY_ALBUM_ID, song?.albumId ?: 0L)
            .putString(KEY_ALBUM, song?.album ?: "")
            .putBoolean(KEY_IS_PLAYING, isPlaying)
            .putLong(KEY_POSITION, currentPos)
            .putBoolean(KEY_SHUFFLE, shuffleOn)
            .apply()
    }

    /** Null when no state was ever saved, so a new widget shows the empty state. */
    fun loadState(context: Context): WidgetSnapshot? {
        val prefs = context.applicationContext
            .getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_HAS_STATE, false)) return null
        return WidgetSnapshot(
            hasSong = prefs.getBoolean(KEY_SONG, false),
            id = prefs.getLong(KEY_ID, 0L),
            title = prefs.getString(KEY_TITLE, "").orEmpty(),
            artist = prefs.getString(KEY_ARTIST, "").orEmpty(),
            path = prefs.getString(KEY_PATH, "").orEmpty(),
            duration = prefs.getInt(KEY_DURATION, 0),
            albumId = prefs.getLong(KEY_ALBUM_ID, 0L),
            album = prefs.getString(KEY_ALBUM, "").orEmpty(),
            isPlaying = prefs.getBoolean(KEY_IS_PLAYING, false),
            currentPos = prefs.getLong(KEY_POSITION, 0L),
            shuffleOn = prefs.getBoolean(KEY_SHUFFLE, false),
        )
    }

    fun snapshotToSong(snapshot: WidgetSnapshot?): Song? {
        if (snapshot == null || !snapshot.hasSong) return null
        return Song(
            id = snapshot.id,
            title = snapshot.title,
            artist = snapshot.artist,
            path = snapshot.path,
            duration = snapshot.duration,
            albumId = snapshot.albumId,
            album = snapshot.album,
        )
    }

    private fun solidBackground(surfaceKey: String): Int = when (surfaceKey) {
        "light" -> R.drawable.widget_solid_bg_light
        "midnight" -> R.drawable.widget_solid_bg_midnight
        "slate" -> R.drawable.widget_solid_bg_slate
        "forest" -> R.drawable.widget_solid_bg_forest
        "charcoal" -> R.drawable.widget_solid_bg_charcoal
        "royal" -> R.drawable.widget_solid_bg_royal
        "red" -> R.drawable.widget_solid_bg_red
        "orange" -> R.drawable.widget_solid_bg_orange
        "yellow" -> R.drawable.widget_solid_bg_yellow
        "green" -> R.drawable.widget_solid_bg_green
        "blue" -> R.drawable.widget_solid_bg_blue
        "indigo" -> R.drawable.widget_solid_bg_indigo
        "violet" -> R.drawable.widget_solid_bg_violet
        else -> R.drawable.widget_solid_bg_dark
    }

    /**
     * Paints the theme colours into both the compact and the expanded views.
     * Call this last, after text, icons and shuffle state are set, so the
     * shuffle highlight always wins over the normal icon tint.
     */
    fun applyTheme(
        views: RemoteViews,
        palette: WidgetPalette,
        isGlass: Boolean,
        shuffleOn: Boolean,
    ) {
        views.setInt(
            R.id.widgetRoot,
            "setBackgroundResource",
            if (isGlass) {
                if (palette.isNight) R.drawable.bg_premium_glass_panel else R.drawable.widget_glass_light
            } else {
                solidBackground(palette.surfaceKey)
            },
        )

        val titleColor: Int
        val artistColor: Int
        val iconColor: Int
        if (isGlass) {
            val glass = WidgetTheme.glassColors(palette)
            titleColor = glass.textPrimary
            artistColor = glass.textSecondary
            iconColor = glass.icon
        } else {
            titleColor = palette.onSurface
            artistColor = palette.onSurfaceVariant
            iconColor = palette.accent
        }

        views.setTextColor(R.id.widgetTitle, titleColor)
        views.setTextColor(R.id.widgetArtist, artistColor)

        views.setInt(R.id.widgetBtnPrev, "setColorFilter", iconColor)
        views.setInt(R.id.widgetBtnPlayPause, "setColorFilter", iconColor)
        views.setInt(R.id.widgetBtnNext, "setColorFilter", iconColor)
        views.setInt(
            R.id.widgetBtnShuffle,
            "setColorFilter",
            WidgetTheme.shuffleColor(palette, isGlass, shuffleOn),
        )

        val controlBackground =
            if (palette.isNight) R.drawable.bg_widget_button_control else R.drawable.bg_widget_button_control_light
        val playBackground =
            if (palette.isNight) R.drawable.bg_widget_button_play else R.drawable.bg_widget_button_play_light
        views.setInt(R.id.widgetBtnShuffle, "setBackgroundResource", controlBackground)
        views.setInt(R.id.widgetBtnPrev, "setBackgroundResource", controlBackground)
        views.setInt(R.id.widgetBtnPlayPause, "setBackgroundResource", playBackground)
        views.setInt(R.id.widgetBtnNext, "setBackgroundResource", controlBackground)
    }

    /** Loads the song artwork with the same three fallbacks both widgets use. */
    fun loadAlbumArt(context: Context, song: Song, onResult: (Bitmap?) -> Unit) {
        val trackUri = android.content.ContentUris.withAppendedId(
            android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            song.id,
        )
        val albumArtUri = android.content.ContentUris.withAppendedId(
            android.net.Uri.parse("content://media/external/audio/albumart"),
            song.albumId,
        )
        val target = object : CustomTarget<Bitmap>() {
            override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                onResult(resource)
            }

            override fun onLoadCleared(placeholder: Drawable?) {
                // The widget owns the bitmap copy after onResourceReady.
            }

            override fun onLoadFailed(errorDrawable: Drawable?) {
                onResult(null)
            }
        }
        Glide.with(context.applicationContext)
            .asBitmap()
            .load(trackUri)
            .transform(RoundedCorners(24))
            .placeholder(R.drawable.ic_music_note_2)
            .error(
                Glide.with(context.applicationContext)
                    .asBitmap()
                    .load(File(song.path))
                    .transform(RoundedCorners(24))
                    .error(
                        Glide.with(context.applicationContext)
                            .asBitmap()
                            .load(albumArtUri)
                            .transform(RoundedCorners(24))
                            .error(R.drawable.ic_music_note_2)
                    ),
            )
            .into(target)
    }
}
