package com.music.myusiq.wear.complication

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import com.music.myusiq.wear.R
import com.music.myusiq.wear.WearActivity
import com.music.myusiq.wear.surface.WearStateCache
import com.music.myusiq.wear.surface.WearNowPlayingSnapshot
import com.music.myusiq.wear.surface.WearSurfaceState

/**
 * Short-text complication with the play state and the current track title.
 * The state is read from the same cache the media controller writes whenever
 * the phone pushes a change, and tapping it opens the watch player.
 */
class NowPlayingComplicationService : ComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? {
        if (type != ComplicationType.SHORT_TEXT) return null
        return buildComplication(
            WearNowPlayingSnapshot(isPlaying = false, title = "Myusiq", artist = "Music on your phone")
        )
    }

    override fun onComplicationRequest(
        request: ComplicationRequest,
        listener: ComplicationRequestListener,
    ) {
        if (request.complicationType != ComplicationType.SHORT_TEXT) {
            listener.onComplicationData(null)
            return
        }
        listener.onComplicationData(buildComplication(WearStateCache.read(this)))
    }

    private fun buildComplication(snapshot: WearNowPlayingSnapshot): ShortTextComplicationData {
        val status = PlainComplicationText.Builder(WearSurfaceState.complicationStatus(snapshot)).build()
        val description = PlainComplicationText.Builder(
            WearSurfaceState.complicationDescription(snapshot)
        ).build()
        val title = PlainComplicationText.Builder(
            WearSurfaceState.complicationTitle(snapshot)
        ).build()
        val iconRes = if (snapshot.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        val mono = MonochromaticImage.Builder(Icon.createWithResource(this, iconRes)).build()

        val tapIntent = Intent(this, WearActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val tapAction = PendingIntent.getActivity(
            this,
            0,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return ShortTextComplicationData.Builder(status, description)
            .setTitle(title)
            .setMonochromaticImage(mono)
            .setTapAction(tapAction)
            .build()
    }
}
