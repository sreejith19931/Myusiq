package com.music.myusiq.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import com.music.myusiq.utils.AppLog as Log
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import com.google.common.collect.ImmutableList
import com.music.myusiq.R
import com.music.myusiq.ui.MainActivity
import java.io.InputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Builds the media notification: a transport card with artwork and the three
 * play controls.
 *
 * Media3's own provider makes its channel with LOW importance, which several
 * phone brands keep out of the shade. This provider owns its channel with
 * DEFAULT importance, so the card appears at a normal level.
 */
@OptIn(UnstableApi::class)
class MediaCardNotificationProvider(
    private val context: Context,
) : MediaNotification.Provider {

    /**
     * M12: owned by the service (not static), bounded, and only touched on
     * Main. Artwork is decoded on a single daemon thread so a slider drag or
     * notification refresh never decodes on the main thread.
     */
    private val artCache = object : LruCache<String, Bitmap>(MAX_ART_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val inFlight = HashSet<String>()
    private val failedKeys = object : LinkedHashSet<String>() {
        override fun add(element: String): Boolean {
            if (size >= MAX_FAILED_KEYS) remove(first())
            return super.add(element)
        }
    }
    private var decodeExecutor: ExecutorService? =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "myusiq-notif-art").apply { isDaemon = true }
        }
    @Volatile
    private var released = false

    /** Called from PlaybackService.onDestroy: drops cached bitmaps and stops the decoder. */
    fun release() {
        released = true
        mainHandler.removeCallbacksAndMessages(null)
        decodeExecutor?.shutdownNow()
        decodeExecutor = null
        inFlight.clear()
        failedKeys.clear()
        artCache.evictAll()
    }

    override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo =
        MediaNotification.Provider.NotificationChannelInfo(
            CHANNEL_ID,
            context.getString(R.string.playback_channel_name),
        )

    /** No custom buttons in the card, so nothing to handle here. */
    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean = false

    override fun createNotification(
        session: MediaSession,
        customLayout: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification {
        ensureChannel(context)
        if (released) {
            return MediaNotification(DEFAULT_ID, buildNotification(session, actionFactory, null))
        }
        val metadata = session.player.mediaMetadata
        val key = artworkKey(metadata)
        val cached = key?.let { artCache.get(it) }
        if (key != null && cached == null && !failedKeys.contains(key) && !inFlight.contains(key)) {
            requestArtwork(session, customLayout, actionFactory, onNotificationChangedCallback, metadata, key)
        }
        return MediaNotification(DEFAULT_ID, buildNotification(session, actionFactory, cached))
    }

    private fun buildNotification(
        session: MediaSession,
        actionFactory: MediaNotification.ActionFactory,
        largeIcon: Bitmap?,
    ) = run {
        val player = session.player
        val metadata = player.mediaMetadata
        val isPlaying = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        val title = metadata.title ?: context.getString(R.string.app_name)
        val artist = metadata.artist ?: ""
        val sleepLeft = SleepTimerState.secondsLeft.value
        val sleepLabel = sleepLeft?.let {
            context.getString(R.string.sleep_timer_badge, SleepTimerState.display(it))
        }
        val contentText = when {
            sleepLabel == null -> artist
            artist.isBlank() -> sleepLabel
            else -> "$artist · $sleepLabel"
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_note_2)
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(openAppIntent())
            .setDeleteIntent(notificationDismissedIntent())
            .setOnlyAlertOnce(true)
            .setOngoing(isPlaying)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .addAction(
                actionFactory.createMediaAction(
                    session,
                    icon(R.drawable.ic_prev),
                    context.getString(R.string.notif_previous),
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                )
            )
            .addAction(
                actionFactory.createMediaAction(
                    session,
                    icon(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                    context.getString(if (isPlaying) R.string.notif_pause else R.string.notif_play),
                    Player.COMMAND_PLAY_PAUSE,
                )
            )
            .addAction(
                actionFactory.createMediaAction(
                    session,
                    icon(R.drawable.ic_next),
                    context.getString(R.string.next),
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                )
            )
            .setStyle(
                MediaStyleNotificationHelper.MediaStyle(session)
                    .setShowActionsInCompactView(0, 1, 2)
            )

        largeIcon?.let { builder.setLargeIcon(it) }

        builder.build()
    }

    private fun icon(resId: Int) = IconCompat.createWithResource(context, resId)

    /**
     * Swiping the card away sends an explicit stop to the playback service.
     * Media3's own dismissal intent does not stop the service, so a silent
     * foreground service could stay alive after the card was gone.
     */
    private fun notificationDismissedIntent(): PendingIntent {
        val intent = com.music.myusiq.utils.InternalIntentGuard.sign(
            context,
            Intent(context, PlaybackService::class.java).apply {
                action = DismissAction.ACTION
            },
        )
        return PendingIntent.getService(
            context,
            1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureChannel() = ensureChannel(context)

    /** Stable cache key for the current artwork (bytes keyed by size + content hash). */
    private fun artworkKey(metadata: MediaMetadata): String? {
        val data = metadata.artworkData
        if (data != null && data.isNotEmpty()) {
            return "bytes:${data.size}:${data.contentHashCode()}"
        }
        val uri: Uri = metadata.artworkUri ?: return null
        return "uri:$uri"
    }

    private fun requestArtwork(
        session: MediaSession,
        customLayout: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
        metadata: MediaMetadata,
        key: String,
    ) {
        val executor = decodeExecutor ?: return
        inFlight.add(key)
        val appContext = context.applicationContext
        val data = metadata.artworkData
        val uri = metadata.artworkUri
        try {
            executor.execute {
                val bitmap = try {
                    decodeArtwork(appContext, data, uri)
                } catch (t: Throwable) {
                    Log.w(TAG, "Notification artwork could not be read", t)
                    null
                }
                mainHandler.post {
                    if (released) return@post
                    inFlight.remove(key)
                    if (bitmap != null) {
                        artCache.put(key, bitmap)
                    } else {
                        failedKeys.add(key)
                    }
                    // Only update the card if the track still wants this art.
                    val currentKey = artworkKey(session.player.mediaMetadata)
                    if (currentKey == key) {
                        try {
                            val notification = buildNotification(session, actionFactory, bitmap)
                            onNotificationChangedCallback.onNotificationChanged(
                                MediaNotification(DEFAULT_ID, notification)
                            )
                        } catch (t: Throwable) {
                            Log.w(TAG, "Could not refresh notification artwork", t)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            inFlight.remove(key)
            Log.w(TAG, "Notification artwork decode was rejected", t)
        }
    }

    private fun decodeArtwork(context: Context, data: ByteArray?, uri: Uri?): Bitmap? {
        if (data != null && data.isNotEmpty()) {
            return decode { BitmapFactory.decodeByteArray(data, 0, data.size, it) }
        }
        if (uri == null) return null
        return decode { options ->
            context.contentResolver.openInputStream(uri)?.use { stream -> decodeStream(stream, options) }
        }
    }

    private fun decode(reader: (BitmapFactory.Options) -> Bitmap?): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        reader(bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_ART_PX)
        }
        reader(options)
    } catch (e: Exception) {
        Log.w(TAG, "Notification artwork could not be read", e)
        null
    }

    private fun decodeStream(stream: InputStream, options: BitmapFactory.Options): Bitmap? =
        stream.use { BitmapFactory.decodeStream(it, null, options) }

    private fun sampleSize(width: Int, height: Int, max: Int): Int {
        var sample = 1
        var w = width
        var h = height
        while (w / 2 >= max && h / 2 >= max) {
            w /= 2
            h /= 2
            sample *= 2
        }
        return if (width <= 0 || height <= 0) 1 else sample
    }

    companion object {
        const val TAG = "MediaCard"
        const val CHANNEL_ID = "myusiq_playback"
        private const val MAX_ART_PX = 512
        /** Roughly three or four 512px covers. */
        private const val MAX_ART_CACHE_KB = 4 * 512 * 1024
        private const val MAX_FAILED_KEYS = 32

        /**
         * Creates the playback channel when it does not exist yet. Called
         * before startForeground() from anywhere, because a foreground
         * notification on a missing channel is rejected on Android 8+.
         */
        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.playback_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.playback_channel_description)
                setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
        }

        /** Same id Media3 uses, so the widget placeholder is replaced, not doubled. */
        val DEFAULT_ID = DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID
    }
}
