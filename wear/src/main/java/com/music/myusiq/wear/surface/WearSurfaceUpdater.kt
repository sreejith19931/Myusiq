package com.music.myusiq.wear.surface

import android.content.ComponentName
import android.content.Context
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.music.myusiq.wear.complication.NowPlayingComplicationService
import com.music.myusiq.wear.tile.MyusiqTileService

/**
 * Asks the system to repaint the tile and all complications after the phone
 * pushes a new playback state. Failures are swallowed: a missing tile host or
 * watch face must never break playback sync.
 */
object WearSurfaceUpdater {

    fun requestRefresh(context: Context) {
        val appContext = context.applicationContext
        runCatching {
            TileService.getUpdater(appContext).requestUpdate(MyusiqTileService::class.java)
        }
        runCatching {
            ComplicationDataSourceUpdateRequester.create(
                appContext,
                ComponentName(appContext, NowPlayingComplicationService::class.java),
            ).requestUpdateAll()
        }
    }
}
