package com.music.myusiq.service

import android.appwidget.AppWidgetManager
import android.content.ComponentName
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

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
    private const val WIDGET_ID_CACHE_TTL_MS = 30_000L

    // M13: each updateAppWidget takes a new token; an album-art callback from
    // an older update is ignored so it cannot overwrite newer state.
    private val snapshotTokens = ConcurrentHashMap<Int, AtomicLong>()
    private val tokenCounter = AtomicLong(0L)

    fun nextSnapshotToken(appWidgetId: Int): Long {
        val token = tokenCounter.incrementAndGet()
        snapshotTokens[appWidgetId] = AtomicLong(token)
        return token
    }

    fun isCurrentSnapshot(appWidgetId: Int, token: Long): Boolean =
        snapshotTokens[appWidgetId]?.get() == token

    /** Called from onDeleted: drops the token, cached art and id-cache entry. */
    fun forgetWidget(appWidgetId: Int) {
        snapshotTokens.remove(appWidgetId)
        artCache.remove(appWidgetId)
        invalidateWidgetIds()
    }

    // M27: installed widget ids are enumerated at most every 30 s per provider.
    private data class IdCacheEntry(val ids: IntArray, val expiresAtMs: Long)
    private val widgetIdCache = ConcurrentHashMap<String, IdCacheEntry>()

    fun cachedWidgetIds(context: Context, providerClass: Class<*>): IntArray {
        val app = context.applicationContext
        val key = providerClass.name
        val now = System.currentTimeMillis()
        widgetIdCache[key]?.let { entry ->
            if (now < entry.expiresAtMs) return entry.ids
        }
        val manager = AppWidgetManager.getInstance(app)
        val ids = manager.getAppWidgetIds(ComponentName(app, providerClass))
        widgetIdCache[key] = IdCacheEntry(ids, now + WIDGET_ID_CACHE_TTL_MS)
        return ids
    }

    fun invalidateWidgetIds() {
        widgetIdCache.clear()
    }

    // M27: per-widget artwork cache so an unchanged track does not restart Glide.
    data class CachedArt(val key: String, val bitmap: Bitmap?)
    private val artCache = ConcurrentHashMap<Int, CachedArt>()

    private fun artKey(song: Song): String =
        "${song.id}|${song.albumId}|${song.path}|${com.music.myusiq.utils.ArtworkUtils.refreshStampFor(song.path, song.id)}"

    fun cachedArt(appWidgetId: Int, song: Song): CachedArt? {
        val entry = artCache[appWidgetId] ?: return null
        return if (entry.key == artKey(song)) entry else null
    }

    fun rememberArt(appWidgetId: Int, song: Song, bitmap: Bitmap?) {
        artCache[appWidgetId] = CachedArt(artKey(song), bitmap)
    }

    // M26: one artist line for both widgets so the Solid widget shows the sleep badge too.
    fun artistLine(artist: String, sleepLabel: String?): String = when {
        sleepLabel == null -> artist
        artist.isBlank() -> sleepLabel
        else -> "$artist · $sleepLabel"
    }

    fun artistLineWithSleep(context: Context, artist: String): String {
        val sleepLeft = SleepTimerState.secondsLeft.value
        val sleepLabel = sleepLeft?.let {
            context.getString(R.string.sleep_timer_badge, SleepTimerState.display(it))
        }
        return artistLine(artist, sleepLabel)
    }

    private var lastSavedStateSignature: String? = null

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
        // M27: a 1-second seekbar tick should not rewrite SharedPreferences.
        val signature = buildString {
            append(song?.id).append('|').append(song?.title).append('|').append(song?.artist)
            append('|').append(song?.path).append('|').append(song?.duration)
            append('|').append(song?.albumId).append('|').append(song?.album)
            append('|').append(isPlaying).append('|').append(currentPos).append('|').append(shuffleOn)
        }
        if (signature == lastSavedStateSignature) return
        lastSavedStateSignature = signature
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

    /**
     * Loads the song artwork with the same three fallbacks both widgets use.
     * When [appWidgetId] and [token] are supplied (M13), a result that arrives
     * after the widget moved on to a newer update is dropped.
     */
    fun loadAlbumArt(
        context: Context,
        song: Song,
        appWidgetId: Int = -1,
        token: Long = -1L,
        onResult: (Bitmap?) -> Unit,
    ) {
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
                if (appWidgetId != -1 && !isCurrentSnapshot(appWidgetId, token)) return
                onResult(resource)
            }

            override fun onLoadCleared(placeholder: Drawable?) {
                // The widget owns the bitmap copy after onResourceReady.
            }

            override fun onLoadFailed(errorDrawable: Drawable?) {
                if (appWidgetId != -1 && !isCurrentSnapshot(appWidgetId, token)) return
                onResult(null)
            }
        }
        val appContext = context.applicationContext
        val cached = com.music.myusiq.utils.ArtworkUtils.getQuickArtworkFile(
            appContext, song.id, song.path, song.album, song.albumArtist
        )
        val signature = com.bumptech.glide.signature.ObjectKey(
            com.music.myusiq.utils.ArtworkUtils.artworkSignature(cached, song.path, song.id)
        )
        Glide.with(appContext)
            .asBitmap()
            .load(cached ?: trackUri)
            .signature(signature)
            .transform(RoundedCorners(24))
            .placeholder(R.drawable.ic_music_note_2)
            .error(
                Glide.with(appContext)
                    .asBitmap()
                    .load(if (song.path.isNotBlank()) File(song.path) else albumArtUri)
                    .signature(signature)
                    .transform(RoundedCorners(24))
                    .error(
                        Glide.with(appContext)
                            .asBitmap()
                            .load(albumArtUri)
                            .signature(signature)
                            .transform(RoundedCorners(24))
                            .error(R.drawable.ic_music_note_2)
                    ),
            )
            .into(target)
    }
}
