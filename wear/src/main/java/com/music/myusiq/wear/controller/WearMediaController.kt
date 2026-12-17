package com.music.myusiq.wear.controller

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.palette.graphics.Palette
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.music.myusiq.shared.WearCapabilities
import com.music.myusiq.wear.surface.WearNowPlayingSnapshot
import com.music.myusiq.wear.surface.WearStateCache
import com.music.myusiq.wear.surface.WearSurfaceUpdater
import java.util.concurrent.TimeUnit

/** One playback state as the watch shows it. Empty input keeps the empty screen. */
data class WearPlaybackState(
    val isPlaying: Boolean,
    val title: String,
    val artist: String,
    val queueTitles: List<String>,
    val queueArtists: List<String>,
)

/**
 * Local playback position between phone updates. The phone sends the position
 * only now and then, so the watch takes it, remembers when it arrived, and
 * adds the time since then while the state is playing. A new state re-anchors
 * the clock, which also moves the bar back when the phone position is smaller.
 * No Android types, so it is testable.
 */
class WearPositionTracker {
    private var baseMs = 0L
    private var anchorMs = 0L
    private var playing = false
    private var durationMs = 0L

    fun update(positionMs: Long, durationMs: Long, playing: Boolean, nowMs: Long) {
        baseMs = positionMs.coerceAtLeast(0L)
        this.durationMs = durationMs.coerceAtLeast(0L)
        this.playing = playing
        anchorMs = nowMs
    }

    fun positionAt(nowMs: Long): Long {
        val raw = if (playing) baseMs + (nowMs - anchorMs).coerceAtLeast(0L) else baseMs
        return if (durationMs > 0L) raw.coerceIn(0L, durationMs) else raw.coerceAtLeast(0L)
    }

    /** True when the bar has reached the end of a known duration. */
    fun atEnd(nowMs: Long): Boolean = durationMs > 0L && positionAt(nowMs) >= durationMs
}

/**
 * What one state event does to the album art. A repeated state for the same
 * track must keep the art it already has, or the art blinks off and comes back.
 */
object WearArtworkPolicy {
    enum class Action { LOAD, KEEP, CLEAR }

    fun action(hasAsset: Boolean, trackChanged: Boolean, hasArtwork: Boolean): Action = when {
        hasAsset && (trackChanged || !hasArtwork) -> Action.LOAD
        hasAsset -> Action.KEEP
        trackChanged -> Action.CLEAR
        else -> Action.KEEP
    }
}

/** Turns a DataMap of primitives into [WearPlaybackState]; no Android types, so it is testable. */
object WearStateParser {
    const val NO_TRACK = "No Track Playing"
    const val DEFAULT_ARTIST = "Myusiq"
    const val UNKNOWN_ARTIST = "Unknown"

    fun parse(
        isPlaying: Boolean,
        title: String?,
        artist: String?,
        queueTitles: List<String>?,
        queueArtists: List<String>?,
    ): WearPlaybackState {
        val titles = queueTitles ?: emptyList()
        val artists = titles.indices.map { index ->
            queueArtists?.getOrNull(index)?.takeIf { it.isNotBlank() } ?: UNKNOWN_ARTIST
        }
        return WearPlaybackState(
            isPlaying = isPlaying,
            title = title?.takeIf { it.isNotBlank() } ?: NO_TRACK,
            artist = artist?.takeIf { it.isNotBlank() } ?: DEFAULT_ARTIST,
            queueTitles = titles,
            queueArtists = artists,
        )
    }
}

class WearMediaController(private val context: Context) {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    // null = not checked yet, false = no phone node answered.
    private val _phoneReachable = MutableStateFlow<Boolean?>(null)
    val phoneReachable: StateFlow<Boolean?> = _phoneReachable.asStateFlow()

    private val _currentTitle = MutableStateFlow("No Track Playing")
    val currentTitle: StateFlow<String> = _currentTitle.asStateFlow()

    private val _currentArtist = MutableStateFlow("Myusiq Music Player")
    val currentArtist: StateFlow<String> = _currentArtist.asStateFlow()

    private val _queueItems = MutableStateFlow<List<MediaItem>>(emptyList())
    val queueItems: StateFlow<List<MediaItem>> = _queueItems.asStateFlow()

    private val _accentColor = MutableStateFlow<Color?>(null)
    val accentColor: StateFlow<Color?> = _accentColor.asStateFlow()

    private val _artwork = MutableStateFlow<Bitmap?>(null)
    val artwork: StateFlow<Bitmap?> = _artwork.asStateFlow()

    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    // Interpolation anchor: the watch reads playback position from each state
    // event, then advances it locally from its own clock so the progress bar
    // moves without a per-second data sync from the phone.
    private val artworkGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    private val positionTracker = WearPositionTracker()
    private var positionTicker: Job? = null

    private val dataClientListener = DataClient.OnDataChangedListener { dataEvents ->
        for (event in dataEvents) {
            if (event.type == DataEvent.TYPE_CHANGED && event.dataItem.uri.path == "/myusiq/state") {
                val dataMap = DataMapItem.fromDataItem(event.dataItem).dataMap
                processStateDataMap(dataMap)
            }
        }
    }

    private fun processStateDataMap(dataMap: DataMap) {
        // The phone sends the queue only when it changes. When the keys are
        // absent, keep the queue already on the watch instead of clearing it.
        val hasQueue = dataMap.containsKey("queueTitles")
        val state = WearStateParser.parse(
            isPlaying = dataMap.getBoolean("isPlaying"),
            title = dataMap.getString("title"),
            artist = dataMap.getString("artist"),
            queueTitles = dataMap.getStringArrayList("queueTitles"),
            queueArtists = dataMap.getStringArrayList("queueArtists"),
        )
        val playing = state.isPlaying
        val title = state.title
        val artist = state.artist

        // State events also fire for play/pause toggles of the SAME track;
        // decoding the artwork asset again costs battery, so only refresh the
        // bitmap when the track actually changed (or we have none yet).
        val trackChanged = title != _currentTitle.value || artist != _currentArtist.value

        _isPlaying.value = playing
        _currentTitle.value = title
        _currentArtist.value = artist
        // Keep the small cache the tile and the complication read, and ask
        // the system to repaint both surfaces when the state changed.
        runCatching {
            WearStateCache.save(
                context,
                WearNowPlayingSnapshot(isPlaying = playing, title = title, artist = artist),
            )
            WearSurfaceUpdater.requestRefresh(context)
        }
        _currentIndex.value = dataMap.getInt("currentIndex", -1)
        _durationMs.value = dataMap.getLong("duration", 0L)
        positionTracker.update(
            positionMs = dataMap.getLong("position", 0L),
            durationMs = dataMap.getLong("duration", 0L),
            playing = playing,
            nowMs = SystemClock.elapsedRealtime()
        )
        restartPositionTicker(playing)

        if (hasQueue) {
            val items = mutableListOf<MediaItem>()
            for (i in state.queueTitles.indices) {
                val t = state.queueTitles[i]
                val a = state.queueArtists[i]
                val item = MediaItem.Builder()
                    .setMediaId("item_$i")
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(t)
                            .setArtist(a)
                            .build()
                    )
                    .build()
                items.add(item)
            }
            _queueItems.value = items
        }

        val asset = dataMap.getAsset("artwork")
        when (WearArtworkPolicy.action(asset != null, trackChanged, _artwork.value != null)) {
            WearArtworkPolicy.Action.LOAD -> {
                // A later event may start a newer load; the newest one wins, so an
                // old decode cannot drop its bitmap over the current track's art.
                val generation = artworkGeneration.incrementAndGet()
                scope.launch {
                    try {
                        val fdTask = Wearable.getDataClient(context).getFdForAsset(asset!!)
                        val fd = Tasks.await(fdTask)
                        fd.inputStream.use { stream ->
                            val bitmap = BitmapFactory.decodeStream(stream)
                            if (bitmap != null && generation == artworkGeneration.get()) {
                                _artwork.value = bitmap
                                generatePalette(bitmap)
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("WearMediaController", "Failed to decode artwork asset", e)
                    }
                }
            }
            WearArtworkPolicy.Action.CLEAR -> _artwork.value = null
            WearArtworkPolicy.Action.KEEP -> Unit
        }
    }

    private fun restartPositionTicker(playing: Boolean) {
        positionTicker?.cancel()
        _positionMs.value = positionTracker.positionAt(SystemClock.elapsedRealtime())
        if (!playing) return
        positionTicker = scope.launch {
            while (true) {
                val now = SystemClock.elapsedRealtime()
                _positionMs.value = positionTracker.positionAt(now)
                // At the end of the track there is nothing left to advance.
                if (positionTracker.atEnd(now)) break
                delay(1000)
            }
        }
    }

    fun connect() {
        try {
            Wearable.getDataClient(context).addListener(dataClientListener)
            fetchInitialData()
            sendMessageToPhone("/myusiq/request_sync")
        } catch (e: Exception) {
            Log.e("WearMediaController", "Failed to register Wearable data listener", e)
        }
    }

    /** Asks again after the phone app was opened; the screen shows a Retry button meanwhile. */
    fun retry() {
        _phoneReachable.value = null
        fetchInitialData()
        sendMessageToPhone("/myusiq/request_sync")
    }

    private fun fetchInitialData() {
        scope.launch {
            try {
                val dataItemBuffer = Tasks.await(Wearable.getDataClient(context).dataItems)
                for (dataItem in dataItemBuffer) {
                    if (dataItem.uri.path == "/myusiq/state") {
                        val dataMap = DataMapItem.fromDataItem(dataItem).dataMap
                        processStateDataMap(dataMap)
                    }
                }
                dataItemBuffer.release()
            } catch (e: Exception) {
                Log.e("WearMediaController", "Failed to fetch initial data item", e)
            }
        }
    }

    private fun sendMessageToPhone(path: String, payload: ByteArray? = null) {
        scope.launch {
            try {
                val nodeSet = mutableSetOf<String>()

                // 1. Try NodeClient connectedNodes
                try {
                    // A timeout keeps the screen from waiting on Play services forever.
                    val connected = Tasks.await(Wearable.getNodeClient(context).connectedNodes, 5, TimeUnit.SECONDS)
                    for (node in connected) {
                        nodeSet.add(node.id)
                    }
                } catch (e: Exception) {
                    Log.e("WearMediaController", "Error fetching connectedNodes", e)
                }

                // 2. Try CapabilityClient
                try {
                    val capabilityClient = Wearable.getCapabilityClient(context)
                    val capInfoAll = Tasks.await(
                        capabilityClient.getCapability(WearCapabilities.PHONE_APP, CapabilityClient.FILTER_ALL),
                        5,
                        TimeUnit.SECONDS
                    )
                    for (node in capInfoAll.nodes) {
                        nodeSet.add(node.id)
                    }
                } catch (e: Exception) {
                    Log.e("WearMediaController", "Error fetching capability nodes", e)
                }

                _phoneReachable.value = nodeSet.isNotEmpty()
                if (nodeSet.isEmpty()) {
                    Log.w("WearMediaController", "No phone nodes found for message: $path")
                } else {
                    Log.d("WearMediaController", "Sending message $path to ${nodeSet.size} phone nodes: $nodeSet")
                }

                val messageClient = Wearable.getMessageClient(context)
                for (nodeId in nodeSet) {
                    messageClient.sendMessage(nodeId, path, payload ?: ByteArray(0))
                }
            } catch (e: Exception) {
                Log.e("WearMediaController", "Error sending message to phone: $path", e)
            }
        }
    }

    private fun generatePalette(bitmap: android.graphics.Bitmap) {
        Palette.from(bitmap).generate { palette ->
            if (palette != null) {
                val vibrant = palette.getVibrantColor(0)
                val lightVibrant = palette.getLightVibrantColor(0)
                val darkVibrant = palette.getDarkVibrantColor(0)
                val dominant = palette.getDominantColor(0)

                val selectedIntColor = listOf(vibrant, lightVibrant, darkVibrant, dominant)
                    .firstOrNull { it != 0 }

                if (selectedIntColor != null) {
                    _accentColor.value = Color(selectedIntColor)
                } else {
                    _accentColor.value = null
                }
            } else {
                _accentColor.value = null
            }
        }
    }

    fun playPause() {
        sendMessageToPhone("/myusiq/play_pause")
    }

    fun skipToNext() {
        sendMessageToPhone("/myusiq/next")
    }

    fun skipToPrevious() {
        sendMessageToPhone("/myusiq/prev")
    }

    fun skipToQueueItem(index: Int) {
        sendMessageToPhone("/myusiq/play_index", index.toString().toByteArray())
    }

    fun adjustVolume(delta: Int) {
        val path = if (delta > 0) "/myusiq/vol_up" else "/myusiq/vol_down"
        sendMessageToPhone(path)
    }

    fun disconnect() {
        positionTicker?.cancel()
        try {
            Wearable.getDataClient(context).removeListener(dataClientListener)
        } catch (e: Exception) {
            Log.e("WearMediaController", "Error unregistering Wearable data listener", e)
        }
        scope.cancel()
    }
}
