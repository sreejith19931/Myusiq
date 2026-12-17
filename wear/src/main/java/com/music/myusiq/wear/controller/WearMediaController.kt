package com.music.myusiq.wear.controller

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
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
import com.music.myusiq.wear.R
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

/**
 * The text the watch shows when the phone sends nothing. The strings come from
 * the watch resources, so Hindi, Tamil and Malayalam readers see their own
 * words instead of an English fallback.
 */
data class WearFallbackStrings(
    val noTrack: String = WearStateParser.NO_TRACK,
    val defaultArtist: String = WearStateParser.DEFAULT_ARTIST,
    val unknownArtist: String = WearStateParser.UNKNOWN_ARTIST,
)

/**
 * One volume step on the watch. The step goes to the watch's own media stream
 * and to the phone; neither shows a volume panel.
 */
object WearVolume {
    /** No system UI: a watch press must not pop a panel on either device. */
    const val FLAGS = 0

    fun deltaFor(up: Boolean): Int = if (up) 1 else -1

    fun pathFor(delta: Int): String = if (delta > 0) "/myusiq/vol_up" else "/myusiq/vol_down"

    fun adjustDirection(delta: Int): Int =
        if (delta > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
}

/**
 * Maps a row of the short queue on the watch to the real queue position.
 * The phone sends the current track and 25 neighbours, so row 0 is not track 0.
 */
object WearQueuePosition {
    fun absoluteIndex(windowStart: Int, rowIndex: Int): Int = windowStart + rowIndex

    fun isActive(windowStart: Int, rowIndex: Int, currentIndex: Int): Boolean =
        absoluteIndex(windowStart, rowIndex) == currentIndex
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
        strings: WearFallbackStrings = WearFallbackStrings(),
    ): WearPlaybackState {
        val titles = queueTitles ?: emptyList()
        val artists = titles.indices.map { index ->
            queueArtists?.getOrNull(index)?.takeIf { it.isNotBlank() } ?: strings.unknownArtist
        }
        return WearPlaybackState(
            isPlaying = isPlaying,
            title = title?.takeIf { it.isNotBlank() } ?: strings.noTrack,
            artist = artist?.takeIf { it.isNotBlank() } ?: strings.defaultArtist,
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

    private val fallbackStrings = WearFallbackStrings(
        noTrack = context.getString(R.string.no_track_playing),
        defaultArtist = context.getString(R.string.default_artist),
        unknownArtist = context.getString(R.string.unknown),
    )

    private val _currentTitle = MutableStateFlow(fallbackStrings.noTrack)
    val currentTitle: StateFlow<String> = _currentTitle.asStateFlow()

    private val _currentArtist = MutableStateFlow(fallbackStrings.defaultArtist)
    val currentArtist: StateFlow<String> = _currentArtist.asStateFlow()

    private val _queueItems = MutableStateFlow<List<MediaItem>>(emptyList())
    val queueItems: StateFlow<List<MediaItem>> = _queueItems.asStateFlow()

    private val _accentColor = MutableStateFlow<Color?>(null)
    val accentColor: StateFlow<Color?> = _accentColor.asStateFlow()

    private val _artwork = MutableStateFlow<Bitmap?>(null)
    val artwork: StateFlow<Bitmap?> = _artwork.asStateFlow()

    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    /** The real queue position of the first row the phone sent. */
    private val _queueStartIndex = MutableStateFlow(0)
    val queueStartIndex: StateFlow<Int> = _queueStartIndex.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    // Interpolation anchor: the watch reads playback position from each state
    // event, then advances it locally from its own clock so the progress bar
    // moves without a per-second data sync from the phone.
    private val artworkGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    /** The track key of the last state, so a same-title track still counts. */
    private var lastTrackKey: String? = null
    private var lastUseAdaptive = true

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
            strings = fallbackStrings,
        )
        val queueStart = dataMap.getInt("queueStartIndex", 0)
        val playing = state.isPlaying
        val title = state.title
        val artist = state.artist

        // State events also fire for play/pause toggles of the SAME track;
        // decoding the artwork asset again costs battery, so only refresh the
        // bitmap when the track actually changed (or we have none yet).
        // The phone's track key wins: two tracks can share a title and artist.
        val trackKey = dataMap.getString("trackKey").orEmpty()
        val trackChanged = if (trackKey.isNotEmpty()) {
            trackKey != lastTrackKey
        } else {
            title != _currentTitle.value || artist != _currentArtist.value
        }
        if (trackKey.isNotEmpty()) lastTrackKey = trackKey
        val useAdaptive = if (dataMap.containsKey("useAdaptive")) {
            dataMap.getBoolean("useAdaptive")
        } else true
        lastUseAdaptive = useAdaptive
        if (!useAdaptive) _accentColor.value = null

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
        _queueStartIndex.value = queueStart
        _currentIndex.value = dataMap.getInt("currentIndex", -1)
        _durationMs.value = dataMap.getLong("duration", 0L)
        positionTracker.update(
            positionMs = dataMap.getLong("position", 0L),
            durationMs = dataMap.getLong("duration", 0L),
            playing = playing,
            nowMs = SystemClock.elapsedRealtime()
        )
        restartPositionTicker(playing)

        val items = mutableListOf<MediaItem>()
        for (i in state.queueTitles.indices) {
            // The phone sends the real title, or nothing. The watch fills a
            // missing one with its own words, so "Track 3" is localised.
            val t = state.queueTitles[i].takeIf { it.isNotBlank() }
                ?: context.getString(R.string.track_number, queueStart + i)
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

        val asset = dataMap.getAsset("artwork")
        if (trackChanged) {
            // Never keep the previous track's cover colour while the new cover
            // loads or when the new track has no cover.
            _artwork.value = null
            _accentColor.value = null
            artworkGeneration.incrementAndGet()
        }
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
                                if (lastUseAdaptive) generatePalette(bitmap, generation) else _accentColor.value = null
                            } else if (generation == artworkGeneration.get()) {
                                _artwork.value = null
                                _accentColor.value = null
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("WearMediaController", "Failed to decode artwork asset", e)
                        if (generation == artworkGeneration.get()) {
                            _artwork.value = null
                            _accentColor.value = null
                        }
                    }
                }
            }
            WearArtworkPolicy.Action.CLEAR -> {
                artworkGeneration.incrementAndGet()
                _artwork.value = null
                _accentColor.value = null
            }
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

    private fun generatePalette(bitmap: android.graphics.Bitmap, generation: Int) {
        Palette.from(bitmap).generate { palette ->
            if (generation != artworkGeneration.get()) return@generate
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
        // The queue on the watch starts at the window offset, so a row index is
        // not the real queue position.
        val absolute = WearQueuePosition.absoluteIndex(_queueStartIndex.value, index)
        sendMessageToPhone("/myusiq/play_index", absolute.toString().toByteArray())
    }

    @SuppressLint("WrongConstant") // FLAGS = 0 on purpose: no sound, vibration or panel.
    fun adjustVolume(delta: Int) {
        // The watch's own media volume, with no system panel. The phone applies
        // the same step to its stream, also with no panel.
        try {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audio?.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                WearVolume.adjustDirection(delta),
                WearVolume.FLAGS,
            )
        } catch (e: Exception) {
            Log.w("WearMediaController", "Watch volume could not be changed", e)
        }
        sendMessageToPhone(WearVolume.pathFor(delta))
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
