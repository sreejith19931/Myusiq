package com.music.myusiq.service

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Player
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.music.myusiq.DatabaseProvider
import com.music.myusiq.utils.AppLog as Log
import com.music.myusiq.utils.ArtworkUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Wear OS bridge: pushes the current playback state (track, queue, artwork)
 * and the playlist list to paired wearables, and interprets the commands the
 * wearable app sends back. Playback actions are delegated to [Bridge] so the
 * service keeps its focus/audio-focus rules in one place.
 *
 * The phone pushes only when something visible changes, plus a slow position
 * resync. The watch advances its progress bar from its own clock, so a
 * per-second full state with queue and artwork was wasted battery and
 * Bluetooth bandwidth (R16 / I7).
 */
class WearSyncDelegate(
    private val context: Context,
    private val scope: CoroutineScope,
    private val bridge: Bridge,
) {
    interface Bridge {
        fun player(): Player
        fun playOrPause()
        fun next()
        fun prev()
        fun playIndex(index: Int)
        /** Sleep timer in minutes; 0 cancels it. */
        fun setSleepTimer(minutes: Int) {}
        /** End mode: "off", "track" or "queue". */
        fun setSleepEndMode(mode: String) {}
        fun cancelSleep() {}
    }

    /** One read of the player, taken on Main. */
    private data class PlayerState(
        val isPlaying: Boolean,
        val title: String,
        val artist: String,
        val currentIndex: Int,
        val queueCount: Int,
        val positionMs: Long,
        val durationMs: Long,
        val queue: WearSyncPolicy.QueueSlice,
        val trackKey: String,
        val artworkData: ByteArray?,
        val artworkUri: Uri?,
        val songId: Long,
        val songPath: String,
        val songAlbum: String,
        val songAlbumArtist: String,
    )

    private val lock = Any()
    private var lastSignature: String? = null
    private var lastSentAt = 0L
    private var lastQueueSignature: String? = null
    private var lastArtworkTrackKey: String? = null
    private var lastArtworkSentTrackKey: String? = null

    fun handleCommand(path: String, payload: ByteArray? = null) {
        scope.launch(Dispatchers.Main) {
            handleCommandImmediate(path, payload)
        }
    }

    /**
     * H8: runs the command synchronously on the calling thread. The caller
     * must be on Main (PlaybackService.onStartCommand is). Applying the
     * command before the service decides whether to stop for being idle keeps
     * a cold Wear command from being dropped.
     */
    fun handleCommandImmediate(path: String, payload: ByteArray? = null) {
        when (path) {
            "/myusiq/play_pause", "/play_pause" -> bridge.playOrPause()
            "/myusiq/next", "/next" -> bridge.next()
            "/myusiq/prev", "/prev" -> bridge.prev()
            // No FLAG_SHOW_UI: a volume press on the watch must not pop a
            // panel on the phone. The step is applied silently.
            "/myusiq/vol_up", "/vol_up" -> context.getSystemService(AudioManager::class.java)?.adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, VolumeFlags
            )
            "/myusiq/vol_down", "/vol_down" -> context.getSystemService(AudioManager::class.java)?.adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, VolumeFlags
            )
            "/myusiq/play_index", "/play_index" -> {
                payload?.let { bytes ->
                    String(bytes).toIntOrNull()?.let { bridge.playIndex(it) }
                }
            }
            "/myusiq/sleep_timer", "/sleep_timer" -> {
                payload?.let { bytes ->
                    String(bytes).trim().toIntOrNull()?.let { bridge.setSleepTimer(it) }
                }
            }
            "/myusiq/sleep_end", "/sleep_end" -> {
                bridge.setSleepEndMode(payload?.let { String(it).trim() } ?: "off")
            }
            "/myusiq/sleep_cancel", "/sleep_cancel" -> bridge.cancelSleep()
            "/myusiq/request_sync", "/request_sync" -> {
                lastArtworkTrackKey = null
                lastArtworkSentTrackKey = null
                syncState(force = true, urgent = true)
            }
        }
        // A command reply is a direct answer to the watch: send it now.
        syncState(force = true, urgent = true)
    }

    /** Reads the current player fields on Main and returns a plain snapshot. */
    private suspend fun readPlayerState(): PlayerState = withContext(Dispatchers.Main) {
        val player = bridge.player()
        val isPlaying = (player.isPlaying || player.playWhenReady) &&
            player.playbackState != Player.STATE_ENDED &&
            player.playbackState != Player.STATE_IDLE
        val currentItem = player.currentMediaItem
        val metadata = currentItem?.mediaMetadata
        val title = metadata?.title?.toString() ?: "No Track Playing"
        val artist = metadata?.artist?.toString() ?: "Myusiq"

        val queueCount = player.mediaItemCount
        val currentIndex = player.currentMediaItemIndex
        val positionMs = player.currentPosition
        val rawDuration = player.duration
        val durationMs = if (rawDuration == C.TIME_UNSET) 0L else rawDuration.coerceAtLeast(0L)

        val titles = ArrayList<String>()
        val artists = ArrayList<String>()
        val capped = minOf(queueCount, WearSyncPolicy.MAX_QUEUE_ITEMS)
        for (i in 0 until capped) {
            val item = player.getMediaItemAt(i)
            titles.add(item.mediaMetadata.title?.toString() ?: "Track $i")
            artists.add(item.mediaMetadata.artist?.toString() ?: "")
        }
        val queue = WearSyncPolicy.QueueSlice(titles, artists)

        val extras = metadata?.extras
        PlayerState(
            isPlaying = isPlaying,
            title = title,
            artist = artist,
            currentIndex = currentIndex,
            queueCount = queueCount,
            positionMs = positionMs,
            durationMs = durationMs,
            queue = queue,
            trackKey = currentItem?.mediaId ?: "$title|$artist",
            artworkData = metadata?.artworkData,
            artworkUri = metadata?.artworkUri,
            songId = extras?.getLong("id") ?: -1L,
            songPath = extras?.getString("path") ?: "",
            songAlbum = extras?.getString("album") ?: "",
            songAlbumArtist = extras?.getString("albumArtist") ?: "",
        )
    }

    /** Reads artwork bytes only when a track needs its cover sent. */
    private fun readArtwork(state: PlayerState): ByteArray? {
        val artworkData = state.artworkData
        if (artworkData != null && artworkData.isNotEmpty()) return artworkData
        val artworkUri = state.artworkUri
        if (artworkUri != null) {
            try {
                val bytes = context.contentResolver.openInputStream(artworkUri)?.use { stream -> stream.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) return bytes
            } catch (e: Exception) {
                Log.e("PlaybackService", "Error reading artwork uri for wear", e)
            }
        }
        if (state.songId != -1L || state.songPath.isNotEmpty()) {
            val artFile = ArtworkUtils.getArtworkFile(
                context, state.songId, state.songPath, state.songAlbum, state.songAlbumArtist,
            )
            if (artFile != null && artFile.exists()) {
                try {
                    return artFile.readBytes()
                } catch (e: Exception) {
                    Log.e("PlaybackService", "Error reading artwork file for wear", e)
                }
            }
        }
        return null
    }

    /**
     * Pushes the state to the watch when it changed, or when the resync
     * interval has passed. [force] sends now (a watch request or command);
     * [urgent] marks only those direct replies as urgent.
     */
    fun syncState(force: Boolean = false, urgent: Boolean = false) {
        scope.launch(Dispatchers.IO) {
            try {
                val state = readPlayerState()
                val signature = WearSyncPolicy.stateSignature(
                    isPlaying = state.isPlaying,
                    title = state.title,
                    artist = state.artist,
                    currentIndex = state.currentIndex,
                    durationMs = state.durationMs,
                    queue = state.queue,
                    queueCount = state.queueCount,
                )
                val now = System.currentTimeMillis()
                synchronized(lock) {
                    if (!WearSyncPolicy.shouldSend(lastSignature, lastSentAt, now, signature, force = force)) {
                        return@launch
                    }
                    val queueSignature = state.queueCount.toString() + "|" + state.queue.signature()
                    val sendQueue = lastQueueSignature == null || queueSignature != lastQueueSignature
                    val trackChanged = state.trackKey != lastArtworkTrackKey
                    val artworkNotYetSent = lastArtworkSentTrackKey != state.trackKey

                    var artBytes: ByteArray? = null
                    if (trackChanged || artworkNotYetSent) {
                        artBytes = readArtwork(state)
                    }
                    // Artwork can resolve a moment after the track change; keep
                    // sending it on later syncs until the watch has the cover.
                    val sendArtwork = (trackChanged || artworkNotYetSent) && artBytes != null &&
                        WearSyncPolicy.artworkAllowed(artBytes.size)

                    val putDataMapReq = PutDataMapRequest.create("/myusiq/state").apply {
                        dataMap.putBoolean("isPlaying", state.isPlaying)
                        dataMap.putString("title", state.title)
                        dataMap.putString("artist", state.artist)
                        dataMap.putLong("timestamp", now)
                        dataMap.putInt("currentIndex", state.currentIndex)
                        dataMap.putLong("position", state.positionMs)
                        dataMap.putLong("duration", state.durationMs)
                        // Queue only when it changed; the watch keeps its last
                        // queue when these keys are absent.
                        if (sendQueue) {
                            dataMap.putStringArrayList("queueTitles", ArrayList(state.queue.titles))
                            dataMap.putStringArrayList("queueArtists", ArrayList(state.queue.artists))
                        }
                        // Artwork only on track change, and only when it fits.
                        if (sendArtwork && artBytes != null) {
                            dataMap.putAsset("artwork", Asset.createFromBytes(artBytes))
                        }
                    }
                    val request = putDataMapReq.asPutDataRequest()
                    if (urgent) request.setUrgent()
                    Wearable.getDataClient(context).putDataItem(request)

                    lastSignature = signature
                    lastSentAt = now
                    if (sendQueue) lastQueueSignature = queueSignature
                    if (trackChanged) lastArtworkTrackKey = state.trackKey
                    if (sendArtwork) lastArtworkSentTrackKey = state.trackKey
                }
            } catch (e: Exception) {
                Log.e("PlaybackService", "Error syncing state to wearables", e)
            }
        }
    }

    fun syncPlaylists() {
        scope.launch(Dispatchers.IO) {
            try {
                val db = DatabaseProvider.getDatabase(context)
                val playlists = db.playlistDao().getAllPlaylistsWithTracksSync()
                val playlistNames = ArrayList<String>()
                val playlistSizes = ArrayList<Int>()
                playlists.forEach { pwt ->
                    playlistNames.add(pwt.playlist.name)
                    playlistSizes.add(pwt.tracks.size)
                }

                val putDataMapReq = PutDataMapRequest.create("/myusiq/playlists_sync").apply {
                    dataMap.putStringArrayList("playlistNames", playlistNames)
                    dataMap.putIntegerArrayList("playlistSizes", playlistSizes)
                    dataMap.putLong("timestamp", System.currentTimeMillis())
                }
                Wearable.getDataClient(context).putDataItem(putDataMapReq.asPutDataRequest())
            } catch (e: Exception) {
                Log.e("PlaybackService", "Error syncing playlists to wearables", e)
            }
        }
    }

    private companion object {
        /** No panel or sound on the phone for a volume press on the watch. */
        val VolumeFlags = AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE
    }
}
