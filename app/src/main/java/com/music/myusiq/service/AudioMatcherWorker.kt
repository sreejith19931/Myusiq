package com.music.myusiq.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.music.myusiq.data.platform.AndroidMusicScanner
import com.music.myusiq.domain.usecase.AudioMatcherUseCase
import com.music.myusiq.domain.usecase.JanitorTrackPolicy
import com.music.myusiq.domain.models.Song
import com.music.myusiq.utils.ArtworkUtils

class AudioMatcherWorker(
    private val context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): ListenableWorker.Result {
        // The settings switch is the authority for any background auto-write.
        if (!JanitorAutoImprove.isEnabled(context)) {
            return ListenableWorker.Result.success()
        }
        return try {
            val rawSongs = AndroidMusicScanner(context).scanAllSongs()
            val matcher = AudioMatcherUseCase(context)

            val messySongs = rawSongs.map { raw ->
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
            }.filter { song ->
                val art = ArtworkUtils.getArtworkFile(context, song.id, song.path, song.album, song.albumArtist)
                val missingArt = art == null || !art.exists() || art.length() == 0L
                JanitorTrackPolicy.isMessyOrUnknownTrack(song) || missingArt
            }.take(20) // process in batches

            for (song in messySongs) {
                matcher.matchAndHealSong(song)
            }

            ListenableWorker.Result.success()
        } catch (e: Exception) {
            com.music.myusiq.utils.AppLog.e("AudioMatcherWorker", "Audio match run failed", e)
            ListenableWorker.Result.failure()
        }
    }
}
