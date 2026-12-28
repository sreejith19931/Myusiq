package com.music.myusiq.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.music.myusiq.utils.AppLog as Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.music.myusiq.R
import com.music.myusiq.data.platform.AndroidMusicScanner
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.usecase.AudioFingerprintingUseCase
import com.music.myusiq.domain.usecase.JanitorScanUseCase
import com.music.myusiq.domain.usecase.MatchSearchUseCase
import com.music.myusiq.domain.usecase.MetadataSanitizerUseCase
import com.music.myusiq.domain.usecase.ScanState
import com.music.myusiq.ui.MainActivity
import com.music.myusiq.ui.janitor.JanitorScope
import com.music.myusiq.utils.JanitorProcessedCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class JanitorBackgroundWorker(
    private val context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): ListenableWorker.Result {
        // WorkManager can keep an old job after the switch is turned off or a
        // backup is restored. The setting is the authority.
        if (!JanitorAutoImprove.isEnabled(context)) {
            return ListenableWorker.Result.success()
        }
        return try {
            removeStaleTempArt()
            val rawSongs = AndroidMusicScanner(context).scanAllSongs()
            val songs = rawSongs.map { raw ->
                Song(
                    id = raw.id,
                    title = raw.title,
                    artist = raw.artist,
                    path = raw.path,
                    duration = raw.duration,
                    albumId = raw.albumId,
                    album = raw.album,
                    genre = raw.genre,
                    year = raw.year,
                    dateAdded = raw.dateAdded,
                    size = raw.size
                )
            }

            if (songs.isEmpty()) return ListenableWorker.Result.success()

            // Same scope the screen uses: the folder choice the user made is
            // remembered, and an empty choice means every folder.
            val scopedSongs = JanitorScope.filter(songs, JanitorScope.load(context))
            if (scopedSongs.isEmpty()) {
                Log.i(TAG, "The chosen Janitor folders hold no tracks; nothing to scan")
                return ListenableWorker.Result.success()
            }

            val sanitizer = MetadataSanitizerUseCase()
            val fingerprinting = AudioFingerprintingUseCase()
            val matchSearch = MatchSearchUseCase()
            // The same three inputs the in-app screen passes: the stored
            // waveforms, and the record of tracks the user already reviewed or
            // fixed. Without them a nightly pass re-fingerprints and re-proposes
            // work the user has done.
            val scanUseCase = JanitorScanUseCase(
                downloadImage = { ctx, url -> downloadAndCacheImage(ctx, url) },
                metadataSanitizerUseCase = sanitizer,
                fingerprintingUseCase = fingerprinting,
                matchSearchUseCase = matchSearch,
                waveformProvider = { loadStoredWaveforms() },
                isTrackProcessed = { song ->
                    runCatching { JanitorProcessedCache.isProcessed(context, song) }
                        .getOrDefault(false)
                },
            )

            val scanState = scanUseCase.scanTracks(scopedSongs, context)
                .filterIsInstance<ScanState.ScanCompleted>()
                .firstOrNull()

            val results = scanState?.results ?: emptyList()
            if (results.isNotEmpty()) {
                // Persist so tapping the notification opens the review sheet
                // directly instead of re-running the entire network scan.
                com.music.myusiq.utils.JanitorResultsCache.save(
                    context,
                    results,
                    scopedSongs.map { it.id.toString() }.toSet(),
                )
                showJanitorNotification(results.size)
            } else {
                Log.i(TAG, "Background janitor scan finished with nothing to review")
            }

            // The background scan is read-only: it proposes fixes and never
            // deletes rows, so it must not pay for a full database VACUUM.
            ListenableWorker.Result.success()
        } catch (e: Exception) {
            // A failure used to vanish without a trace; log it so the reason
            // (no network, unreadable folder, full disk) can be found.
            Log.e(TAG, "Background janitor scan failed", e)
            ListenableWorker.Result.failure()
        }
    }

    /**
     * The waveforms the app already stored, keyed by track id, so the nightly
     * pass does not decode every audio file a second time.
     */
    private suspend fun loadStoredWaveforms(): Map<String, String> = withContext(Dispatchers.IO) {
        try {
            com.music.myusiq.DatabaseProvider.getDatabase(context)
                .playlistDao()
                .getAllLibraryTracksSync()
                .associate { it.id to (it.waveformAmplitudes ?: "") }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the stored waveforms", e)
            emptyMap()
        }
    }

    /** Deletes artwork files left behind by older versions or a killed run. */
    private fun removeStaleTempArt() {
        try {
            // Keep fresh temp art: an open review sheet may still show it.
            com.music.myusiq.domain.usecase.ArtworkDownloader.cleanupStaleTempArt(context)
            val legacy = File(context.cacheDir, TEMP_ART_NAME)
            if (legacy.isFile && legacy.lastModified() < System.currentTimeMillis() - 24L * 60 * 60 * 1000) {
                legacy.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not clean the artwork cache", e)
        }
    }

    private suspend fun downloadAndCacheImage(context: Context, imageUrl: String): Uri? =
        com.music.myusiq.domain.usecase.ArtworkDownloader.download(context, imageUrl)

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun showJanitorNotification(count: Int) {
        // Without the permission the post is dropped by the system, so the
        // result would be lost without a trace. The results are already in
        // JanitorResultsCache, which the Library Janitor screen reads, so
        // skipping the notification is safe; log it so the case is visible.
        if (!canPostNotifications()) {
            Log.i(
                TAG,
                "POST_NOTIFICATIONS not granted; $count janitor results kept in the cache for the in-app review sheet",
            )
            return
        }

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = CHANNEL_ID

        val channel = NotificationChannel(
            channelId,
            context.getString(R.string.janitor_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.janitor_channel_desc)
        }
        notificationManager.createNotificationChannel(channel)

        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra("auto_start_janitor", true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_music_note_2)
            .setContentTitle(context.getString(R.string.janitor_notification_title))
            .setContentText(context.getString(R.string.janitor_notification_body, count))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        notificationManager.notify(JANITOR_NOTIFICATION_ID, notification)
    }

    private companion object {
        const val TAG = "JanitorWorker"
        const val CHANNEL_ID = "janitor_background_channel"
        const val TEMP_ART_NAME = "janitor_temp_art.jpg"
        const val TEMP_ART_PREFIX = "temp_art_"
        const val JANITOR_NOTIFICATION_ID = 1001
    }
}
