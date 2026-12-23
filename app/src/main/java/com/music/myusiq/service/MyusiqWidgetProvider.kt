package com.music.myusiq.service

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import com.music.myusiq.R
import com.music.myusiq.domain.models.Song
import com.music.myusiq.utils.AppLog as Log
import com.music.myusiq.utils.InternalIntentGuard

open class MyusiqWidgetProvider : AppWidgetProvider() {

    /** 4×2 registered variant — same rendering pipeline, larger default cells. */
    class MyusiqWidgetProvider4x2 : MyusiqWidgetProvider()

    private fun startServiceSafely(context: Context, intent: Intent) {
        try {
            context.startForegroundService(intent)
        } catch (e: Exception) {
            Log.e("MyusiqWidgetProvider", "Unable to start PlaybackService from widget broadcast", e)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        // A widget was added or re-added: the cached id list must change now.
        WidgetRendering.invalidateWidgetIds()
        // Paint the cached state with the current theme at once, before the
        // service answers, so a new or re-added widget never flashes dark.
        refreshAllWidgets(context)
        startServiceSafely(context, InternalIntentGuard.serviceIntent(context, "UPDATE_WIDGET"))
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { WidgetRendering.forgetWidget(it) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        refreshAllWidgets(context)
        startServiceSafely(context, InternalIntentGuard.serviceIntent(context, "UPDATE_WIDGET"))
    }

    override fun onReceive(context: Context, intent: Intent) {
        // Widget buttons use PendingIntent.getForegroundService with the signed
        // service intent. This exported receiver only handles system widget
        // broadcasts (APPWIDGET_UPDATE etc.), so it does not forward control
        // actions from other apps to the service.
        Log.d("MusicWidget", "onReceive: action=${intent.action}")
        super.onReceive(context, intent)
    }

    companion object {
        private const val TAG = "MusicWidget"

        fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            song: Song? = null,
            isPlaying: Boolean = false,
            currentPos: Long = 0,
            shuffleOn: Boolean = false,
        ) {
            Log.d(TAG, "updateAppWidget id: $appWidgetId, song: ${song?.title}, isPlaying: $isPlaying")
            // M13: every update invalidates artwork loads started by older ones.
            val snapshotToken = WidgetRendering.nextSnapshotToken(appWidgetId)

            val palette = WidgetRendering.paletteFor(context)
            val standardViews = RemoteViews(
                context.packageName,
                if (palette.isNight) R.layout.layout_widget_standard else R.layout.layout_widget_standard_light,
            )
            val expandedViews = RemoteViews(
                context.packageName,
                if (palette.isNight) R.layout.layout_widget_expanded else R.layout.layout_widget_expanded_light,
            )

            val views = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                RemoteViews(
                    mapOf(
                        SizeF(100f, 60f) to standardViews,
                        SizeF(250f, 80f) to expandedViews,
                        SizeF(250f, 200f) to expandedViews,
                    ),
                )
            } else {
                val options = appWidgetManager.getAppWidgetOptions(appWidgetId)
                val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
                if (minHeight >= 80) expandedViews else standardViews
            }

            setupIntents(context, standardViews)
            setupIntents(context, expandedViews)

            if (song != null) {
                updateViewsWithSong(context, standardViews, song, isPlaying, currentPos, palette, shuffleOn)
                updateViewsWithSong(context, expandedViews, song, isPlaying, currentPos, palette, shuffleOn)
                appWidgetManager.updateAppWidget(appWidgetId, views)
                val cachedArt = WidgetRendering.cachedArt(appWidgetId, song)
                if (cachedArt != null) {
                    // M27: unchanged track — reuse the bitmap without Glide.
                    paintArt(context, appWidgetManager, appWidgetId, standardViews, expandedViews, song, isPlaying, currentPos, shuffleOn, palette, cachedArt.bitmap)
                } else {
                    loadAlbumArt(context, appWidgetManager, appWidgetId, snapshotToken, standardViews, expandedViews, song, isPlaying, currentPos, shuffleOn, palette)
                }
            } else {
                updateViewsEmpty(context, standardViews, palette, shuffleOn)
                updateViewsEmpty(context, expandedViews, palette, shuffleOn)
                appWidgetManager.updateAppWidget(appWidgetId, views)
            }
        }

        private fun setupIntents(context: Context, views: RemoteViews) {
            val shuffleIntent = InternalIntentGuard.serviceIntent(context, "SHUFFLE")
            views.setOnClickPendingIntent(
                R.id.widgetBtnShuffle,
                PendingIntent.getForegroundService(
                    context, 103, shuffleIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )

            val playIntent = InternalIntentGuard.serviceIntent(context, "TOGGLE_PLAY_PAUSE")
            views.setOnClickPendingIntent(
                R.id.widgetBtnPlayPause,
                PendingIntent.getForegroundService(
                    context, 100, playIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )

            val nextIntent = InternalIntentGuard.serviceIntent(context, "NEXT")
            views.setOnClickPendingIntent(
                R.id.widgetBtnNext,
                PendingIntent.getForegroundService(
                    context, 101, nextIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )

            val prevIntent = InternalIntentGuard.serviceIntent(context, "PREV")
            views.setOnClickPendingIntent(
                R.id.widgetBtnPrev,
                PendingIntent.getForegroundService(
                    context, 102, prevIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )

            val appIntent = Intent(context, com.music.myusiq.ui.MainActivity::class.java)
            views.setOnClickPendingIntent(
                R.id.widgetRoot,
                PendingIntent.getActivity(
                    context, 13, appIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }

        private fun updateViewsWithSong(
            context: Context,
            views: RemoteViews,
            song: Song,
            isPlaying: Boolean,
            currentPos: Long,
            palette: WidgetPalette,
            shuffleOn: Boolean = false,
        ) {
            views.setTextViewText(R.id.widgetTitle, song.title)
            // M26: shared artist line keeps the sleep-timer badge consistent.
            views.setTextViewText(R.id.widgetArtist, WidgetRendering.artistLineWithSleep(context, song.artist))
            views.setImageViewResource(R.id.widgetBtnPlayPause, if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            views.setProgressBar(R.id.widgetProgressBar, song.duration.coerceAtLeast(1), currentPos.toInt(), false)
            // Theme colours last: the icon tint and the shuffle highlight win.
            WidgetRendering.applyTheme(views, palette, isGlass = true, shuffleOn = shuffleOn)
        }

        private fun updateViewsEmpty(
            context: Context,
            views: RemoteViews,
            palette: WidgetPalette,
            shuffleOn: Boolean,
        ) {
            views.setTextViewText(R.id.widgetTitle, context.getString(R.string.widget_no_song_playing))
            views.setTextViewText(R.id.widgetArtist, "")
            views.setImageViewResource(R.id.widgetAlbumArt, R.drawable.ic_music_note_2)
            views.setInt(R.id.widgetAlbumArt, "setColorFilter", palette.onSurfaceVariant)
            views.setImageViewResource(R.id.widgetBtnPlayPause, R.drawable.ic_play)
            views.setProgressBar(R.id.widgetProgressBar, 100, 0, false)
            WidgetRendering.applyTheme(views, palette, isGlass = true, shuffleOn = shuffleOn)
        }

        /** Average opaque cover colour, used only when adaptive colours are on. */
        private fun coverAccent(bitmap: android.graphics.Bitmap, fallback: Int): Int {
            if (bitmap.width <= 0 || bitmap.height <= 0) return fallback
            val grid = 8
            var red = 0L
            var green = 0L
            var blue = 0L
            var count = 0
            for (gy in 0 until grid) {
                val y = gy * (bitmap.height - 1) / (grid - 1)
                for (gx in 0 until grid) {
                    val x = gx * (bitmap.width - 1) / (grid - 1)
                    val pixel = bitmap.getPixel(x, y)
                    if (android.graphics.Color.alpha(pixel) < 128) continue
                    red += android.graphics.Color.red(pixel)
                    green += android.graphics.Color.green(pixel)
                    blue += android.graphics.Color.blue(pixel)
                    count++
                }
            }
            if (count == 0) return fallback
            return android.graphics.Color.rgb(
                (red / count).toInt(),
                (green / count).toInt(),
                (blue / count).toInt(),
            )
        }

        private fun loadAlbumArt(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            snapshotToken: Long,
            standardViews: RemoteViews,
            expandedViews: RemoteViews,
            song: Song,
            isPlaying: Boolean,
            currentPos: Long,
            shuffleOn: Boolean,
            palette: WidgetPalette,
        ) {
            WidgetRendering.loadAlbumArt(context, song, appWidgetId, snapshotToken) { bitmap ->
                // M13: drop callbacks from an update that has been superseded.
                if (!WidgetRendering.isCurrentSnapshot(appWidgetId, snapshotToken)) return@loadAlbumArt
                WidgetRendering.rememberArt(appWidgetId, song, bitmap)
                paintArt(context, appWidgetManager, appWidgetId, standardViews, expandedViews, song, isPlaying, currentPos, shuffleOn, palette, bitmap)
            }
        }

        private fun paintArt(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            standardViews: RemoteViews,
            expandedViews: RemoteViews,
            song: Song,
            isPlaying: Boolean,
            currentPos: Long,
            shuffleOn: Boolean,
            palette: WidgetPalette,
            bitmap: android.graphics.Bitmap?,
        ) {
            if (bitmap != null) {
                standardViews.setImageViewBitmap(R.id.widgetAlbumArt, bitmap)
                expandedViews.setImageViewBitmap(R.id.widgetAlbumArt, bitmap)
            } else {
                standardViews.setImageViewResource(R.id.widgetAlbumArt, R.drawable.ic_music_note_2)
                expandedViews.setImageViewResource(R.id.widgetAlbumArt, R.drawable.ic_music_note_2)
                standardViews.setInt(R.id.widgetAlbumArt, "setColorFilter", palette.onSurfaceVariant)
                expandedViews.setInt(R.id.widgetAlbumArt, "setColorFilter", palette.onSurfaceVariant)
            }
            val activePalette = if (bitmap != null &&
                com.music.myusiq.utils.AdaptiveColorPolicy.isAlbumArtThemingEnabled(context)
            ) {
                palette.copy(accent = coverAccent(bitmap, palette.accent))
            } else {
                palette
            }
            updateViewsWithSong(context, standardViews, song, isPlaying, currentPos, activePalette, shuffleOn)
            updateViewsWithSong(context, expandedViews, song, isPlaying, currentPos, activePalette, shuffleOn)

            val combinedViews = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                RemoteViews(
                    mapOf(
                        SizeF(100f, 60f) to standardViews,
                        SizeF(250f, 80f) to expandedViews,
                        SizeF(250f, 200f) to expandedViews,
                    ),
                )
            } else {
                val options = appWidgetManager.getAppWidgetOptions(appWidgetId)
                val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
                if (minHeight >= 80) expandedViews else standardViews
            }
            appWidgetManager.updateAppWidget(appWidgetId, combinedViews)
        }

        fun updateAllWidgets(
            context: Context,
            song: Song?,
            isPlaying: Boolean,
            currentPos: Long = 0,
            shuffleOn: Boolean = false,
        ) {
            // M27: use cached widget ids; do nothing when no glass widget exists.
            val app = context.applicationContext
            val ids = WidgetRendering.cachedWidgetIds(app, MyusiqWidgetProvider::class.java) +
                WidgetRendering.cachedWidgetIds(app, MyusiqWidgetProvider4x2::class.java)
            if (ids.isEmpty()) return
            // Remember what is on screen, so a theme change repaints the same
            // song even when no playback event is running.
            WidgetRendering.saveState(app, song, isPlaying, currentPos, shuffleOn)
            val appWidgetManager = AppWidgetManager.getInstance(app)
            for (id in ids) {
                updateAppWidget(app, appWidgetManager, id, song, isPlaying, currentPos, shuffleOn)
            }
        }

        /** Repaints every glass widget with the cached state and the active theme. */
        fun refreshAllWidgets(context: Context) {
            val snapshot = WidgetRendering.loadState(context)
            updateAllWidgets(
                context.applicationContext,
                WidgetRendering.snapshotToSong(snapshot),
                snapshot?.isPlaying ?: false,
                snapshot?.currentPos ?: 0L,
                snapshot?.shuffleOn ?: false,
            )
        }
    }
}
