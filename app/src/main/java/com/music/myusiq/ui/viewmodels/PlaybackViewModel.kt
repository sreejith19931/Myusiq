package com.music.myusiq.ui.viewmodels

import com.music.myusiq.data.MusicRepository
import com.music.myusiq.data.platform.AndroidMusicScanner
import com.music.myusiq.service.PlaybackService
import com.music.myusiq.service.EqualizerManager
import com.music.myusiq.service.PlaybackSessionCommands
import com.music.myusiq.utils.LyricsCleanupPlan
import com.music.myusiq.utils.*

import android.app.Application
import android.app.PendingIntent
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.database.ContentObserver
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaScannerConnection
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.music.myusiq.utils.AppLog as Log
import android.provider.MediaStore
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.core.net.toUri
import androidx.activity.result.IntentSenderRequest
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.music.myusiq.utils.CloudMetadataResolver
import com.music.myusiq.domain.usecase.MoodEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.music.myusiq.R
import com.music.myusiq.audio.PlaybackTuning
import com.music.myusiq.DatabaseProvider
import com.music.myusiq.MainApplication
// LyricsResponse is now in the same package
import com.music.myusiq.domain.models.*
import com.music.myusiq.domain.usecase.AudioFingerprintingUseCase
import com.music.myusiq.domain.usecase.MatchSearchUseCase
import com.music.myusiq.domain.usecase.MetadataSanitizerUseCase
import kotlin.math.abs

class PlaybackViewModel(application: Application) : AndroidViewModel(application) {
    enum class TrackSortOrder {
        ALPHABETICAL, LAST_ADDED, SIZE, MOST_POPULAR, RECENTLY_PLAYED, ARTIST, ALBUM,
        YEAR_NEWEST, YEAR_OLDEST, GENRE,
    }
    enum class AlbumSortOrder { ALPHABETICAL, ARTIST, TRACK_COUNT, LAST_ADDED }
    enum class SortDirection { ASCENDING, DESCENDING }

    private val musicRepository = MusicRepository(
        songDao = DatabaseProvider.getDatabase(application).songDao(),
        playlistDao = DatabaseProvider.getDatabase(application).playlistDao(),
        songHistoryDao = DatabaseProvider.getDatabase(application).songHistoryDao(),
        musicScanner = AndroidMusicScanner(application)
    )
    private val searchUseCase = SearchUseCase(application)

    private val lyricsUseCase = LyricsUseCase(musicRepository, application, viewModelScope)
    private val smartPlaylistUseCase = SmartPlaylistUseCase(musicRepository)

    // Mood Auto-DJ: endless mood queues, extracted to MoodAutoDjManager
    private val moodAutoDj = MoodAutoDjManager(
        scope = viewModelScope,
        getMoodMix = { mood -> getMoodMix(mood) },
        penalizedIds = { moodEngine.penalizedTrackIds() },
        isEnabled = { com.music.myusiq.utils.MyusiqPrefs.isAutoDjEnabled(getApplication()) },
    )

    // Mood Engine: classifies tracks (audio + tags + online genre) and learns
    // from the user's playlists to organize mood mixes and suggestions.
    private val moodEngine by lazy {
        MoodEngine(
            repository = musicRepository,
            moodDao = DatabaseProvider.getDatabase(getApplication()).moodDao(),
            metadataResolver = CloudMetadataResolver,
        )
    }

    private val metadataUpdateUseCase = MetadataUpdateUseCase(musicRepository, application, viewModelScope)
    private val customSmartPlaylistDao = DatabaseProvider.getDatabase(application).customSmartPlaylistDao()
    private val trackRatingDao by lazy { DatabaseProvider.getDatabase(application).trackRatingDao() }
    private val trackBookmarkDao by lazy { DatabaseProvider.getDatabase(application).trackBookmarkDao() }

    // User-defined smart playlists (saved rule sets, evaluated live)
    private val _customSmartPlaylists = MutableStateFlow<List<com.music.myusiq.domain.models.CustomSmartPlaylist>>(emptyList())
    val customSmartPlaylists: StateFlow<List<com.music.myusiq.domain.models.CustomSmartPlaylist>> = _customSmartPlaylists.asStateFlow()

    fun refreshCustomSmartPlaylists() {
        viewModelScope.launch(Dispatchers.IO) {
            _customSmartPlaylists.value = runCatching { customSmartPlaylistDao.getAll() }.getOrDefault(emptyList())
        }
    }

    fun saveCustomSmartPlaylist(playlist: com.music.myusiq.domain.models.CustomSmartPlaylist) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { customSmartPlaylistDao.insert(playlist) }
            refreshCustomSmartPlaylists()
        }
    }

    fun deleteCustomSmartPlaylist(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { customSmartPlaylistDao.deleteById(id) }
            refreshCustomSmartPlaylists()
        }
    }

    /** Saves a 1..5 star rating, or deletes it when the value is 0. */
    fun setTrackRating(path: String, rating: Int) {
        val key = RatingPaths.key(path)
        if (key.isBlank()) return
        val safe = RatingPaths.clamp(rating)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                if (safe <= 0) {
                    trackRatingDao.delete(key)
                } else {
                    trackRatingDao.upsert(
                        TrackRating(path = key, rating = safe, updatedAt = System.currentTimeMillis()),
                    )
                }
            }
        }
    }

    /** The stored rating for [path], or 0 when the track is not rated. */
    suspend fun getTrackRating(path: String): Int = withContext(Dispatchers.IO) {
        val key = RatingPaths.key(path)
        if (key.isBlank()) return@withContext 0
        runCatching { trackRatingDao.getRating(key) ?: 0 }.getOrDefault(0)
    }

    /** Every stored rating keyed by its normalised path. */
    suspend fun getRatingsByPath(): Map<String, Int> = withContext(Dispatchers.IO) {
        runCatching {
            trackRatingDao.getAll().associate { it.path to it.rating }
        }.getOrDefault(emptyMap())
    }

    /** Every saved bookmark for [path], sorted by position. */
    suspend fun getBookmarks(path: String): List<TrackBookmark> = withContext(Dispatchers.IO) {
        val key = RatingPaths.key(path)
        if (key.isBlank()) {
            emptyList()
        } else {
            runCatching { trackBookmarkDao.getForPath(key) }.getOrDefault(emptyList())
        }
    }

    /** Saves a bookmark at [positionMs] with an optional label. */
    suspend fun addBookmark(
        path: String,
        positionMs: Long,
        label: String = "",
    ): Boolean = withContext(Dispatchers.IO) {
        val key = RatingPaths.key(path)
        if (key.isBlank() || positionMs < 0L) return@withContext false
        runCatching {
            trackBookmarkDao.upsert(
                TrackBookmark(
                    path = key,
                    positionMs = positionMs,
                    label = label.trim().take(TrackBookmark.MAX_LABEL_LENGTH),
                    createdAt = System.currentTimeMillis(),
                ),
            )
        }.isSuccess
    }

    suspend fun deleteBookmark(id: Long) {
        withContext(Dispatchers.IO) {
            runCatching { trackBookmarkDao.deleteById(id) }
        }
    }

    /** Seeks to a bookmark if this track is playing, else plays the track there. */
    fun jumpToBookmark(song: Song, positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        if (_currentPlayingSong.value?.id == song.id) {
            seekTo(target.toInt())
            return
        }
        val queue = _currentQueue.value
        val index = queue.indexOfFirst { it.id == song.id }
        if (index >= 0) {
            playSong(queue, index)
            applyRestoredPosition(index, target)
        } else {
            playSong(listOf(song), 0)
            applyRestoredPosition(0, target)
        }
    }

    /** Evaluates a custom smart playlist's rules against the current library. */
    suspend fun evaluateCustomSmartPlaylist(id: Long): List<Song> {
        val rules = withContext(Dispatchers.IO) { runCatching { customSmartPlaylistDao.getById(id) }.getOrNull() }
            ?: return emptyList()
        val library = originalTrackList
        val plays = runCatching { musicRepository.getAllPlayCounts().associateBy({ it.songId }, { it.playCount }) }.getOrDefault(emptyMap())
        val ratings = getRatingsByPath()
        return com.music.myusiq.domain.usecase.SmartPlaylistEvaluator.evaluate(rules, library, plays, ratings)
    }
    private val metadataSanitizerUseCase = MetadataSanitizerUseCase()
    private val audioFingerprintUseCase = AudioFingerprintingUseCase()
    private val matchSearchUseCase = MatchSearchUseCase()
    private val janitorScanUseCase = com.music.myusiq.domain.usecase.JanitorScanUseCase(
        downloadImage = { ctx, url -> downloadImageToCache(ctx, url) },
        metadataSanitizerUseCase = metadataSanitizerUseCase,
        fingerprintingUseCase = audioFingerprintUseCase,
        matchSearchUseCase = matchSearchUseCase,
        waveformProvider = {
            try {
                musicRepository.getAllLibraryTracksSync()
                    .associate { it.id to (it.waveformAmplitudes ?: "") }
            } catch (_: Exception) {
                emptyMap()
            }
        },
        isTrackProcessed = { song ->
            try {
                com.music.myusiq.utils.JanitorProcessedCache.isProcessed(application, song)
            } catch (_: Exception) {
                false
            }
        }
    )
    private val _janitorScanState = MutableStateFlow<com.music.myusiq.domain.usecase.ScanState?>(null)
    val janitorScanState: StateFlow<com.music.myusiq.domain.usecase.ScanState?> = _janitorScanState.asStateFlow()

    private val _isJanitorScanning = MutableStateFlow(false)
    val isJanitorScanning: StateFlow<Boolean> = _isJanitorScanning.asStateFlow()

    private var activeJanitorJob: Job? = null
    private var lastJanitorScannedIds: Set<String> = emptySet()

    fun startJanitorScan(tracks: List<Song>, context: Context) {
        activeJanitorJob?.cancel()
        _isJanitorScanning.value = true
        _janitorScanState.value = null
        lastJanitorScannedIds = tracks.map { it.id.toString() }.toSet()

        activeJanitorJob = viewModelScope.launch {
            janitorScanUseCase.scanTracks(tracks, context.applicationContext)
                .collect { state ->
                    _janitorScanState.value = state
                    if (state is com.music.myusiq.domain.usecase.ScanState.ScanCompleted) {
                        _isJanitorScanning.value = false
                        // A manual scan is persisted just like the background
                        // pass so dismissing the review sheet does not lose it.
                        persistJanitorResults(state.results)
                    }
                }
        }
    }

    /**
     * Writes the current review rows to the Janitor cache so the review sheet
     * can be reopened after a dismissal (including selection and online edits).
     */
    fun persistJanitorResults(results: List<com.music.myusiq.domain.models.JanitorUpdateItem>) {
        val snapshot = results.toList()
        val scannedIds = lastJanitorScannedIds
        viewModelScope.launch(Dispatchers.IO) {
            try {
                com.music.myusiq.utils.JanitorResultsCache.save(
                    getApplication(), snapshot, scannedIds
                )
            } catch (_: Exception) {
            }
        }
    }

    fun clearJanitorScanState() {
        _janitorScanState.value = null
    }

    /** Shows previously persisted scan results without re-scanning. */
    fun showCachedJanitorResults(
        results: List<com.music.myusiq.domain.models.JanitorUpdateItem>,
        scannedIds: Set<String> = emptySet(),
    ) {
        if (scannedIds.isNotEmpty()) lastJanitorScannedIds = scannedIds
        _janitorScanState.value = com.music.myusiq.domain.usecase.ScanState.ScanCompleted(results)
        _isJanitorScanning.value = false
    }

    /** Drops mood profiles for tracks removed from the library (duplicates deleted). */
    fun invalidateMoodProfilesFor(songIds: List<Long>) {
        if (songIds.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            for (id in songIds) {
                try { moodEngine.invalidateProfile(id.toString()) } catch (_: Exception) {}
            }
        }
    }

    fun cancelJanitorScan() {
        activeJanitorJob?.cancel()
        activeJanitorJob = null
        _isJanitorScanning.value = false
        _janitorScanState.value = null
    }

    private val metadataUpdateListener = object : MetadataUpdateUseCase.MetadataUpdateListener {
        override fun onPendingWriteIntent(intent: IntentSenderRequest, data: PendingTrackEdit) {
            _pendingWriteIntent.value = intent
            pendingTrackEditData = data
        }

        override fun onUpdateStarted() {
            isPerformingManualUpdate = true
            mediaController?.let { controller ->
                try {
                    val startBundle = Bundle().apply { putBoolean("ENABLED", true) }
                    controller.sendCustomCommand(SessionCommand("SET_METADATA_UPDATING", Bundle.EMPTY), startBundle)
                } catch (e: Exception) {
                    Log.e("MetadataUpdate", "Failed to send update start command", e)
                }
            }
        }

        override fun onUpdateProgress(songId: Long, title: String, artist: String, album: String) {
            // Update local lists immediately in memory
            originalTrackList = originalTrackList.map { song ->
                if (song.id == songId) {
                    song.copy(title = title, artist = artist, album = album)
                } else song
            }

            currentSortedList = currentSortedList?.map { song ->
                if (song.id == songId) {
                    song.copy(title = title, artist = artist, album = album)
                } else song
            }

            _currentQueue.value = _currentQueue.value.map { song ->
                if (song.id == songId) {
                    song.copy(title = title, artist = artist, album = album)
                } else song
            }

            if (_currentPlayingSong.value?.id == songId) {
                _currentPlayingSong.value = _currentPlayingSong.value?.copy(
                    title = title, artist = artist, album = album
                )
            }

            refreshLibraryDisplay()
        }

        override fun onBulkProgress(current: Int, total: Int, title: String) {
            setBulkUpdateProgress(current, total, title)
        }

        override fun onBulkFinished() {
            finishBulkUpdate()
            forceScanMediaLibrary()
        }

        override fun onBulkReport(report: com.music.myusiq.domain.usecase.FixReport) {
            _bulkFixReport.value = report
        }

        override fun onArtworkUpdated(path: String, songId: Long) {
            notifyArtworkUpdated(path, songId)
        }

        override fun onPendingRevertWriteIntent(
            intent: IntentSenderRequest,
            snapshots: List<PendingTrackEdit>,
            onComplete: (Int) -> Unit,
        ) {
            pendingTrackEditData = null
            pendingBulkTrackEditData = null
            pendingRevertSnapshots = snapshots
            pendingRevertOnComplete = onComplete
            _pendingWriteIntent.value = intent
        }

        override fun onUpdateFinished(data: PendingTrackEdit, refreshLibrary: Boolean, success: Boolean) {
            if (!success) {
                // The tags did not reach the disk. Do not put the proposed
                // values into the in-memory library or queue; only end the
                // updating state and resync if the caller asked for it.
                finishFailedMetadataUpdate(refreshLibrary)
                return
            }
            // Corrected metadata invalidates the old mood classification
            viewModelScope.launch(Dispatchers.IO) {
                try { moodEngine.invalidateProfile(data.songId.toString()) } catch (_: Exception) {}
            }
            // Remember the actual post-write path/metadata for this track, so
            // the review sheet fingerprints the file that really changed.
            _bulkFixedEdits.value = _bulkFixedEdits.value + (data.songId to data)
            // Record the FIXED fingerprint so a future reinstall (data clear)
            // recognizes this track as already healed.
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    com.music.myusiq.utils.JanitorProcessedCache.markProcessedFingerprints(
                        application,
                        listOf(
                            com.music.myusiq.utils.JanitorProcessedCache.fingerprintOfFile(
                                data.path, data.title, data.artist, data.album,
                                data.year, data.genre
                            )
                        )
                    )
                } catch (_: Exception) {}
            }
            finishMetadataUpdate(data, refreshLibrary)
        }

        override fun getOriginalTrackList(): List<Song> = originalTrackList
        override fun getCurrentPlayingSong(): Song? = _currentPlayingSong.value
    }

    private val _expandPlayerSignal = MutableStateFlow(value = false)
    val expandPlayerSignal: StateFlow<Boolean> = _expandPlayerSignal.asStateFlow()
    fun expandPlayer() { _expandPlayerSignal.value = true }
    fun consumeExpandPlayerSignal() { _expandPlayerSignal.value = false }

    private val _currentSongIndex = MutableStateFlow(-1)
    val currentSongIndex: StateFlow<Int> = _currentSongIndex.asStateFlow()
    
    private var mediaController: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controllerRetryJob: Job? = null
    private var controllerRetryAttempt: Int = 0
    private var controllerContext: Context? = null
    private var isCleared: Boolean = false
    private var progressJob: Job? = null
    @Volatile
    private var uiVisible: Boolean = true
    private var sleepTimerJob: Job? = null
    private var restoreJob: Job? = null
    private var hasUserStartedPlayback = false
    private var isUserChangingTrack = false
    /** H6: only the newest playSong/rebuild request may touch the controller. */
    private var playRequestToken: Long = 0L
    private var playMappingJob: Job? = null
    internal var playMappingDispatcher: CoroutineDispatcher = Dispatchers.Default
    /** M14: "Play" shortcut pressed before the controller was connected. */
    private var pendingShortcutPlay: Boolean = false
    /** M14: start playing once cold-start restoration has loaded the queue. */
    private var playAfterRestore: Boolean = false
    private var isPerformingManualUpdate = false
    private var mediaStoreObserver: ContentObserver? = null
    private var waveformJob: Job? = null
    
    private val _navigateToTab = MutableStateFlow<Int?>(null)
    val navigateToTab: StateFlow<Int?> = _navigateToTab.asStateFlow()
    
    private val _pendingDeleteIntent = MutableStateFlow<IntentSenderRequest?>(null)
    val pendingDeleteIntent: StateFlow<IntentSenderRequest?> = _pendingDeleteIntent.asStateFlow()
    
    private val _shuffleModeEnabled = MutableStateFlow(false)
    val shuffleModeEnabled: StateFlow<Boolean> = _shuffleModeEnabled.asStateFlow()
    
    private val _songsLibrary = MutableStateFlow<List<Song>>(emptyList())
    val songsLibrary: StateFlow<List<Song>> = _songsLibrary.asStateFlow()
    
    private val _currentQueue = MutableStateFlow<List<Song>>(emptyList())
    val currentQueue: StateFlow<List<Song>> = _currentQueue.asStateFlow()
    /** Index in the logical queue where the controller window starts. */
    private var queueWindowStart: Int = 0
    
    private val _currentPlayingSong = MutableStateFlow<Song?>(null)
    val currentPlayingSong: StateFlow<Song?> = _currentPlayingSong.asStateFlow()
    
    private val _currentPosition = MutableStateFlow(0)
    val currentPosition: StateFlow<Int> = _currentPosition.asStateFlow()
    
    private val _currentPositionThrottled = MutableStateFlow(0)
    val currentPositionThrottled: StateFlow<Int> = _currentPositionThrottled.asStateFlow()
    
    private val _playbackProgressPct = MutableStateFlow(0)
    val playbackProgressPct: StateFlow<Int> = _playbackProgressPct.asStateFlow()
    
    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()
    
    private val _allFolderItems = MutableStateFlow<List<FolderItem>>(emptyList())
    private val _uiFolderItems = MutableStateFlow<List<FolderItem>>(emptyList())
    val uiFolderItems: StateFlow<List<FolderItem>> = _uiFolderItems.asStateFlow()
    
    private val _recentSearches = MutableStateFlow<List<String>>(emptyList())
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()

    private val _isLibraryLoading = MutableStateFlow(false)
    val isLibraryLoading: StateFlow<Boolean> = _isLibraryLoading.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _stopAfterCurrentTrack = MutableStateFlow(false)
    val stopAfterCurrentTrack: StateFlow<Boolean> = _stopAfterCurrentTrack.asStateFlow()

    private val _isCurrentTrackFavorite = MutableStateFlow(false)
    val isCurrentTrackFavorite: StateFlow<Boolean> = _isCurrentTrackFavorite.asStateFlow()

    private val _favoriteTrackIds = MutableStateFlow<Set<String>>(emptySet())
    val favoriteTrackIds: StateFlow<Set<String>> = _favoriteTrackIds.asStateFlow()

    private val _audioSessionId = MutableStateFlow(-1)
    val audioSessionId: StateFlow<Int> = _audioSessionId.asStateFlow()

    private val _sleepTimerTimeLeft = MutableStateFlow("")
    val sleepTimerTimeLeft: StateFlow<String> = _sleepTimerTimeLeft.asStateFlow()

    /** Minutes of the currently running countdown sleep timer (0 = none). */
    private val _sleepTimerMinutes = MutableStateFlow(0)
    val sleepTimerMinutes: StateFlow<Int> = _sleepTimerMinutes.asStateFlow()

    private val _isSleepTimerActive = MutableStateFlow(false)
    val isSleepTimerActive: StateFlow<Boolean> = _isSleepTimerActive.asStateFlow()

    /** Sleep timer end mode: off, end of current track or end of the queue/album. */
    private val _sleepEndMode = MutableStateFlow(SleepEndMode.OFF)
    val sleepEndMode: StateFlow<SleepEndMode> = _sleepEndMode.asStateFlow()

    // Focus/session playlists (F10): local work/break timer on the current queue.
    private val _focusSessionActive = MutableStateFlow(false)
    val focusSessionActive: StateFlow<Boolean> = _focusSessionActive.asStateFlow()
    private val _focusSessionLabel = MutableStateFlow("")
    val focusSessionLabel: StateFlow<String> = _focusSessionLabel.asStateFlow()
    private val _focusSessionTimeLeft = MutableStateFlow("")
    val focusSessionTimeLeft: StateFlow<String> = _focusSessionTimeLeft.asStateFlow()
    private var focusSessionJob: Job? = null

    private val _currentTrackWaveform = MutableStateFlow<String?>(null)
    val currentTrackWaveform: StateFlow<String?> = _currentTrackWaveform.asStateFlow()

    private val _artworkRefreshSignatures = MutableStateFlow<Map<String, Long>>(emptyMap())
    val artworkRefreshSignatures: StateFlow<Map<String, Long>> = _artworkRefreshSignatures.asStateFlow()

    private val _displayedSongs = MutableStateFlow<List<Song>>(emptyList())
    val displayedSongs: StateFlow<List<Song>> = _displayedSongs.asStateFlow()

    private val _isBulkUpdating = MutableStateFlow(false)
    val isBulkUpdating: StateFlow<Boolean> = _isBulkUpdating.asStateFlow()

    private val _bulkUpdateProgress = MutableStateFlow(0 to 0)
    val bulkUpdateProgress: StateFlow<Pair<Int, Int>> = _bulkUpdateProgress.asStateFlow()

    private val _bulkUpdateCurrentTitle = MutableStateFlow("")
    val bulkUpdateCurrentTitle: StateFlow<String> = _bulkUpdateCurrentTitle.asStateFlow()

    /** What the last bulk fix did, or null while it runs. */
    private val _bulkFixReport = MutableStateFlow<com.music.myusiq.domain.usecase.FixReport?>(null)
    val bulkFixReport: StateFlow<com.music.myusiq.domain.usecase.FixReport?> = _bulkFixReport.asStateFlow()

    /** Tracks whose tags actually reached disk in the current bulk run. */
    private val _bulkFixedEdits = MutableStateFlow<Map<Long, PendingTrackEdit>>(emptyMap())
    val bulkFixedEdits: StateFlow<Map<Long, PendingTrackEdit>> = _bulkFixedEdits.asStateFlow()

    fun setBulkUpdateProgress(current: Int, total: Int, title: String) {
        if (current == 0) _bulkFixReport.value = null
        _isBulkUpdating.value = true
        _bulkUpdateProgress.value = current to total
        _bulkUpdateCurrentTitle.value = title
    }

    fun finishBulkUpdate() {
        _isBulkUpdating.value = false
        _bulkUpdateProgress.value = 0 to 0
        _bulkUpdateCurrentTitle.value = ""
    }

    @Synchronized
    fun notifyArtworkUpdated(songPath: String, songId: Long = 0L) {
        val newTimestamp = com.music.myusiq.utils.ArtworkUtils.recordArtworkRefresh(songPath, songId)
        val map = _artworkRefreshSignatures.value.toMutableMap()
        if (songPath.isNotBlank()) {
            val normPath = PlatformUtils.normalizePath(songPath)
            map[normPath] = newTimestamp
        }
        if (songId > 0) {
            map[songId.toString()] = newTimestamp
        }
        _artworkRefreshSignatures.value = map
    }

    private val _pendingWriteIntent = MutableStateFlow<IntentSenderRequest?>(null)
    val pendingWriteIntent: StateFlow<IntentSenderRequest?> = _pendingWriteIntent.asStateFlow()

    val allPlaylists = musicRepository.getAllPlaylists()
    val playlistsWithTracks = musicRepository.getPlaylistsWithTracks()

    init {
        refreshCustomSmartPlaylists()
    }

    var lastSearchQuery: String = ""
    private var isSongsLoaded = false

    private val _trackSortOrder = MutableStateFlow(TrackSortOrder.ALPHABETICAL)
    val trackSortOrder: StateFlow<TrackSortOrder> = _trackSortOrder.asStateFlow()

    private val _trackSortDirection = MutableStateFlow(SortDirection.ASCENDING)
    val trackSortDirection: StateFlow<SortDirection> = _trackSortDirection.asStateFlow()

    private val _albumSortOrder = MutableStateFlow(AlbumSortOrder.ALPHABETICAL)
    val albumSortOrder: StateFlow<AlbumSortOrder> = _albumSortOrder.asStateFlow()

    private val _albumSortDirection = MutableStateFlow(SortDirection.ASCENDING)
    val albumSortDirection: StateFlow<SortDirection> = _albumSortDirection.asStateFlow()

    var currentSortOrder: TrackSortOrder
        get() = _trackSortOrder.value
        set(value) { _trackSortOrder.value = value }

    var currentSortDirection: SortDirection
        get() = _trackSortDirection.value
        set(value) { _trackSortDirection.value = value }

    var currentAlbumSortOrder: AlbumSortOrder
        get() = _albumSortOrder.value
        set(value) { _albumSortOrder.value = value }

    var currentAlbumSortDirection: SortDirection
        get() = _albumSortDirection.value
        set(value) { _albumSortDirection.value = value }

    init {
        val savedTrackOrder = com.music.myusiq.utils.MyusiqPrefs
            .trackSortOrder(application, TrackSortOrder.ALPHABETICAL.name)
        val trackOrder = runCatching { TrackSortOrder.valueOf(savedTrackOrder) }.getOrDefault(TrackSortOrder.ALPHABETICAL)

        val savedTrackDir = com.music.myusiq.utils.MyusiqPrefs
            .trackSortDirection(application, SortDirection.ASCENDING.name)
        val trackDir = runCatching { SortDirection.valueOf(savedTrackDir) }.getOrDefault(SortDirection.ASCENDING)

        val savedAlbumOrder = com.music.myusiq.utils.MyusiqPrefs
            .albumSortOrder(application, AlbumSortOrder.ALPHABETICAL.name)
        val albumOrder = runCatching { AlbumSortOrder.valueOf(savedAlbumOrder) }.getOrDefault(AlbumSortOrder.ALPHABETICAL)

        val savedAlbumDir = com.music.myusiq.utils.MyusiqPrefs
            .albumSortDirection(application, SortDirection.ASCENDING.name)
        val albumDir = runCatching { SortDirection.valueOf(savedAlbumDir) }.getOrDefault(SortDirection.ASCENDING)

        _trackSortOrder.value = trackOrder
        _trackSortDirection.value = trackDir
        _albumSortOrder.value = albumOrder
        _albumSortDirection.value = albumDir

        // A long track keeps its own listening spot, separate from the queue
        // position. Pick it up whenever the player moves onto such a track.
        viewModelScope.launch {
            var lastPath: String? = null
            currentPlayingSong.collect { song ->
                val path = song?.path ?: return@collect
                if (path == lastPath) return@collect
                lastPath = path
                resumeLongTrack(song)
            }
        }
    }

    // ---------------------------------------------------- long-track resume

    /** Only a talk, podcast or DJ set is long enough to be worth a spot. */
    private val resumeMinDurationMs = 10 * 60 * 1000L

    /** Below this the track counts as being at the start, so no spot is kept. */
    private val resumeMinPositionMs = 5_000L

    /** A track is resumed once per session, so a seek back does not jump away. */
    private val resumedThisSession = mutableSetOf<String>()

    /**
     * Seeks to the saved spot of a long track when it starts again.
     *
     * The queue's saved position is a single number, so a 40 minute talk used
     * to start from 0:00 every time the queue moved on. Nothing is done when
     * the listener has already moved the position themselves.
     */
    private fun resumeLongTrack(song: Song) {
        if (song.duration < resumeMinDurationMs) return
        if (!resumedThisSession.add(song.path)) return
        viewModelScope.launch {
            val savedSpot = withContext(Dispatchers.IO) {
                persistence.getResumePositions()[song.path] ?: 0L
            }
            if (savedSpot <= resumeMinPositionMs) return@launch
            val controller = mediaController ?: return@launch
            // The item needs a moment to prepare; a seek sent too early is lost.
            delay(700)
            if (_currentPlayingSong.value?.path != song.path) return@launch
            if (controller.currentPosition > resumeMinPositionMs) return@launch
            val index = controller.currentMediaItemIndex
            if (index < 0) return@launch
            controller.seekTo(index, savedSpot)
            Log.d("PlaybackViewModel", "Resumed ${song.title} at $savedSpot ms")
        }
    }

    var originalTrackList: List<Song> = emptyList()
    private val persistence = (application as MainApplication).playbackPersistence
    private var pendingDeleteSongId: Long? = null
    private var pendingDeleteSongs: List<Song> = emptyList()
    private val audioManager = application.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var pendingTrackEditData: PendingTrackEdit? = null
    private var pendingBulkTrackEditData: List<PendingTrackEdit>? = null
    private var pendingRevertSnapshots: List<PendingTrackEdit>? = null
    private var pendingRevertOnComplete: ((Int) -> Unit)? = null
    /** Set when the audio trimmer asks for a MediaStore write grant and retries its own save. */
    private var pendingTrimmerRetry: (() -> Unit)? = null
    
    /**
     * Player page state that must survive a rotation: the face, the lyric
     * offset and the two toggles. The view model outlives the activity, so a
     * rotation cannot send the user back to the artwork at offset 0.
     */
    var playerUiState: PlayerUiState = PlayerUiState()

    val currentVibrantColor = MutableStateFlow<Int?>(null)
    val currentOnBgColor = MutableStateFlow<Int?>(null)
    val currentBgColor = MutableStateFlow<Int?>(null)
    /** The player surface really painted (theme page or dark blurred cover). */
    val currentPlayerSurfaceColor = MutableStateFlow<Int?>(null)
    private var pendingPlayback: Pair<List<Song>, Int>? = null

    private val _repeatMode = MutableStateFlow(PlaybackService.RepeatState.OFF)
    val repeatMode = _repeatMode.asStateFlow()

    val currentRepeatState: PlaybackService.RepeatState
        get() = _repeatMode.value

    fun loadRecentSearches() { viewModelScope.launch { _recentSearches.value = searchUseCase.getRecentSearches(10) } }
    fun saveSearchQuery(query: String) { viewModelScope.launch { searchUseCase.saveSearchQuery(query); loadRecentSearches() } }

    suspend fun getLyricsForSong(path: String): String? = lyricsUseCase.getLyricsForSong(path)

    /** Fire-and-forget save for callers that only need the lyrics shown now. */
    fun saveLyrics(path: String, lyrics: String) {
        viewModelScope.launch { lyricsUseCase.saveLyrics(path, lyrics) }
    }

    /** Awaits the save and returns what really reached the disk, for the editor. */
    suspend fun saveLyricsWithOutcome(path: String, lyrics: String): LyricsSaveOutcome =
        lyricsUseCase.saveLyrics(path, lyrics)

    suspend fun deleteLyrics(path: String) = lyricsUseCase.deleteLyrics(path)

    /** Deletes the lyrics files the app wrote and returns how many it removed. */
    suspend fun clearAllLyrics(): Int {
        val songs = if (originalTrackList.isNotEmpty()) originalTrackList else musicRepository.getSongs(false)
        return lyricsUseCase.deleteAllLyrics(songs)
    }

    /** The files and folders the clear-all dialog shows before anything is deleted. */
    suspend fun lyricsCleanupPlan(): LyricsCleanupPlan = lyricsUseCase.cleanupPlan()

    suspend fun getSongsWithLyrics(): List<Song> {
        val songs = if (originalTrackList.isNotEmpty()) originalTrackList else musicRepository.getSongs(false)
        return lyricsUseCase.getSongsWithLyrics(songs)
    }

    suspend fun deleteLyricsForSongs(songs: List<Song>) = lyricsUseCase.deleteLyricsForSongs(songs)

    suspend fun searchLyricsOnline(title: String, artist: String): List<LyricsResponse> = lyricsUseCase.searchLyricsOnline(title, artist)

    suspend fun fetchLyricsOnline(title: String, artist: String): LyricsResponse? = lyricsUseCase.fetchLyricsOnline(title, artist)

    fun getPlaylistWithTracks(id: Long) = musicRepository.getPlaylistWithTracks(id)
    fun getOrderedPlaylistTracks(id: Long) = musicRepository.getOrderedPlaylistTracks(id)

    /** Persists a drag-reorder of a playlist's manual track order. */
    fun reorderPlaylistTracks(playlistId: Long, trackIds: List<String>) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                musicRepository.reorderPlaylistTracks(playlistId, trackIds)
            } catch (t: Throwable) {
                Log.w("PlaybackViewModel", "Playlist reorder failed", t)
            }
        }
    }
    fun getRecentlyAddedTracks() = originalTrackList.asSequence().sortedByDescending { it.dateAdded }.take(50).toList()
    suspend fun getMostPopularTracks(): List<Song> {
        val counts = musicRepository.getAllPlayCounts().associateBy { it.songId }
        return originalTrackList.asSequence()
            .filter { (counts[it.id.toString()]?.playCount ?: 0) > 0 }
            .sortedByDescending { counts[it.id.toString()]?.playCount ?: 0 }
            .take(50)
            .toList()
    }

    fun navigateToTab(tabId: Int) { _navigateToTab.value = tabId }
    fun consumeNavigateToTab() { _navigateToTab.value = null }
    fun clearPendingWriteIntent() {
        val bulkPendingCount = pendingBulkTrackEditData?.size ?: 0
        val hadPendingWrite = pendingTrackEditData != null || pendingBulkTrackEditData != null
        val revertCallback = pendingRevertOnComplete
        _pendingWriteIntent.value = null
        pendingTrackEditData = null
        pendingBulkTrackEditData = null
        pendingTrimmerRetry = null
        pendingRevertSnapshots = null
        pendingRevertOnComplete = null
        finishBulkUpdate()
        if (revertCallback != null) {
            // The user declined the revert prompt: keep the undo snapshots.
            revertCallback(0)
        } else if (hadPendingWrite) {
            // A declined bulk/single write still reports a result. Snapshots
            // are only saved after consent, so any that already exist belong
            // to an earlier successful fix and must be kept for Revert.
            if (bulkPendingCount > 0) {
                _bulkFixReport.value = com.music.myusiq.domain.usecase.FixReport(skipped = bulkPendingCount)
            } else {
                _bulkFixReport.value = com.music.myusiq.domain.usecase.FixReport()
            }
        }
    }

    fun clearPlaybackHistory() {
        viewModelScope.launch {
            musicRepository.clearHistory()
        }
    }

    fun toggleStopAfterCurrentTrack() {
        val next = _sleepEndMode.value != SleepEndMode.TRACK
        setSleepEndMode(if (next) SleepEndMode.TRACK else SleepEndMode.OFF)
    }

    /**
     * Stops playback at the end of the current track or at the end of the
     * queue/album, with a slow fade-out before the stop. A countdown timer and
     * an end mode are mutually exclusive, so starting one cancels the other.
     */
    fun setSleepEndMode(mode: SleepEndMode) {
        if (mode != SleepEndMode.OFF) {
            // Cancel a running countdown, if any, without clearing the mode we
            // are about to set.
            sleepTimerJob?.cancel()
            _isSleepTimerActive.value = false
            _sleepTimerMinutes.value = 0
            _sleepTimerTimeLeft.value = ""
            mediaController?.sendCustomCommand(SessionCommand("CANCEL_SLEEP_FADE", Bundle.EMPTY), Bundle.EMPTY)
        }
        _sleepEndMode.value = mode
        _stopAfterCurrentTrack.value = mode == SleepEndMode.TRACK
        val bundle = Bundle().apply { putString("MODE", SleepTimerPolicy.modeName(mode)) }
        mediaController?.sendCustomCommand(SessionCommand("SET_SLEEP_END_MODE", Bundle.EMPTY), bundle)
    }

    fun toggleFavoriteForCurrentTrack() {
        val song = _currentPlayingSong.value ?: return
        val trackId = song.id.toString()
        val next = !_isCurrentTrackFavorite.value
        viewModelScope.launch(Dispatchers.IO) {
            // 1. Sync with Library Tracks (for waveform/meta)
            val existing = musicRepository.getTrackByIdSync(trackId)
            if (existing == null) {
                musicRepository.upsertTrack(TrackEntity(trackId, song.title, song.artist, next))
            } else {
                musicRepository.updateFavoriteStatus(trackId, next)
            }

            // 2. Manage the "Favorites" Playlist
            val allWithTracks = musicRepository.getPlaylistsWithTracks().first()
            val favPlaylist = allWithTracks.find { it.playlist.name == "Favorites" }

            if (next) {
                val pId = favPlaylist?.playlist?.id ?: musicRepository.createPlaylist(Playlist(name = "Favorites"))
                musicRepository.addTrackToPlaylist(PlaylistTrackCrossRef(pId, trackId))
            } else {
                favPlaylist?.let { musicRepository.removeTrackFromPlaylist(it.playlist.id, trackId) }
            }

            withContext(Dispatchers.Main) { _isCurrentTrackFavorite.value = next }
        }
    }

    fun createNewPlaylist(name: String) { viewModelScope.launch(Dispatchers.IO) { musicRepository.createPlaylist(Playlist(name = name)) } }

    /**
     * Creates a playlist and adds [trackId] using the id the insert returns.
     * The old flow waited 500 ms and looked the playlist up by name, so a
     * second playlist with the same name could receive the track instead
     * (fix list UI 12).
     */
    fun createPlaylistAndAddTrack(
        name: String,
        trackId: String?,
        onResult: ((Boolean) -> Unit)? = null,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            var ok = false
            try {
                val id = musicRepository.createPlaylist(Playlist(name = name))
                if (trackId == null) {
                    ok = true
                } else {
                    val song = originalTrackList.find { it.id.toString() == trackId }
                    if (song != null && musicRepository.getTrackByIdSync(trackId) == null) {
                        musicRepository.upsertTrack(TrackEntity(trackId, song.title, song.artist))
                    }
                    ok = musicRepository.addTrackToPlaylist(PlaylistTrackCrossRef(id, trackId, 0))
                }
            } catch (t: Throwable) {
                Log.w("PlaybackViewModel", "Could not create the playlist", t)
            }
            onResult?.let { withContext(Dispatchers.Main) { it(ok) } }
        }
    }

    // ---- M3U playlist export / import -----------------------------------

    /** Resolves a playlist's tracks against the library and hands the songs
     *  to the caller (main thread) for M3U export. */
    fun exportPlaylistM3U(playlistId: Long, onReady: (String, List<Song>) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val pwt = musicRepository.getPlaylistWithTracks(playlistId).first()
                val byId = originalTrackList.associateBy { it.id.toString() }
                val songs = (pwt?.tracks ?: emptyList()).mapNotNull { byId[it.id] }
                val name = pwt?.playlist?.name ?: "Playlist"
                withContext(Dispatchers.Main) { onReady(name, songs) }
            } catch (t: Throwable) {
                Log.w("PlaybackViewModel", "M3U export resolution failed", t)
            }
        }
    }

    /** Imports an M3U path list, matching against the library by normalized
     *  path with a file-name fallback. Creates a new playlist and reports
     *  (matched, missing) on the main thread. */
    fun importM3U(name: String?, paths: List<String>, onResult: (Int, Int) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            var matchedCount = 0
            var missing = 0
            try {
                val byPath = originalTrackList.associateBy { PlatformUtils.normalizePath(it.path).lowercase() }
                val byBase = originalTrackList.associateBy { it.path.substringAfterLast('/').lowercase() }
                val matched = LinkedHashSet<Song>()
                for (raw in paths) {
                    if (raw.isBlank()) continue
                    val key = PlatformUtils.normalizePath(raw).lowercase()
                    val song = byPath[key] ?: byBase[raw.substringAfterLast('/').lowercase()]
                    if (song != null) matched.add(song) else missing++
                }
                if (matched.isNotEmpty()) {
                    val pName = name?.takeIf { it.isNotBlank() }
                        ?: "Imported " + java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault())
                            .format(java.util.Date())
                    val playlistId = musicRepository.createPlaylist(Playlist(name = pName))
                    val refs = mutableListOf<PlaylistTrackCrossRef>()
                    matched.forEach { song ->
                        val trackId = song.id.toString()
                        val existing = musicRepository.getTrackByIdSync(trackId)
                        if (existing == null) {
                            musicRepository.upsertTrack(TrackEntity(trackId, song.title, song.artist))
                        }
                        refs.add(PlaylistTrackCrossRef(playlistId, trackId, 0))
                    }
                    // One transaction for the whole import: no repeated positions.
                    musicRepository.addTracksToPlaylist(refs)
                }
                matchedCount = matched.size
            } catch (t: Throwable) {
                Log.w("PlaybackViewModel", "M3U import failed", t)
            }
            withContext(Dispatchers.Main) { onResult(matchedCount, missing) }
        }
    }

    /**
     * Adds one track. [onResult] runs on the main thread with the real result,
     * so a screen never says "Added" before the row is written, and a failed
     * write is reported as a failure.
     */
    /**
     * A seek sent while the restored item is still preparing is lost, so the
     * player opens at 0:00. Retry until the media is ready and the position
     * has been taken, then stop.
     */
    private fun applyRestoredPosition(index: Int, positionMs: Long) {
        if (positionMs <= 0L) return
        viewModelScope.launch {
            repeat(8) {
                delay(400)
                val c = mediaController ?: return@launch
                // Map the logical queue index onto the controller window.
                val controllerIndex = index - queueWindowStart
                if (controllerIndex !in 0 until c.mediaItemCount) return@launch
                if (c.currentMediaItemIndex != controllerIndex) return@launch
                if (c.currentPosition >= 1_500L) return@launch
                c.seekTo(controllerIndex, positionMs)
            }
        }
    }

    fun addTrackToPlaylist(
        trackId: String,
        playlistId: Long,
        onResult: ((Boolean) -> Unit)? = null,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            var added = false
            try {
                val song = originalTrackList.find { it.id.toString() == trackId }
                if (song != null) {
                    val existing = musicRepository.getTrackByIdSync(trackId)
                    if (existing == null) {
                        musicRepository.upsertTrack(TrackEntity(trackId, song.title, song.artist))
                    }
                }

                // The position and the insert are one transaction in the DAO.
                added = musicRepository.addTrackToPlaylist(PlaylistTrackCrossRef(playlistId, trackId, 0))

                val playlists = musicRepository.getAllPlaylists().first()
                if (playlists.find { it.id == playlistId }?.name == "Favorites") {
                    if (song != null) {
                        musicRepository.updateFavoriteStatus(trackId, true)
                    }
                }

                if ((trackId == _currentPlayingSong.value?.id?.toString()) &&
                    (playlists.find { it.id == playlistId }?.name == "Favorites")
                ) {
                    withContext(Dispatchers.Main) { _isCurrentTrackFavorite.value = true }
                }
            } catch (t: Throwable) {
                Log.w("PlaybackViewModel", "Could not add the track to the playlist", t)
                added = false
            }
            onResult?.let { withContext(Dispatchers.Main) { it(added) } }
        }
    }

    fun deletePlaylist(id: Long) { viewModelScope.launch(Dispatchers.IO) { musicRepository.deletePlaylist(id) } }

    /** What a playlist held, kept long enough for the undo action. */
    data class DeletedPlaylist(
        val name: String,
        val createdAt: Long,
        val trackIds: List<String>,
    )

    /**
     * Deletes a playlist and hands back what it held, so the screen can offer
     * Undo. The snapshot is read before the delete, in the same job.
     */
    fun deletePlaylistWithUndo(id: Long, onDeleted: (DeletedPlaylist?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val snapshot = try {
                musicRepository.snapshotPlaylist(id)
            } catch (e: Exception) {
                Log.w("PlaybackViewModel", "Could not read playlist $id before deleting it", e)
                null
            }
            musicRepository.deletePlaylist(id)
            val deleted = snapshot?.let {
                DeletedPlaylist(it.name, it.createdAt, it.trackIds)
            }
            withContext(Dispatchers.Main) { onDeleted(deleted) }
        }
    }

    fun restorePlaylist(deleted: DeletedPlaylist) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                musicRepository.restorePlaylist(
                    com.music.myusiq.data.PlaylistSnapshot(
                        name = deleted.name,
                        createdAt = deleted.createdAt,
                        trackIds = deleted.trackIds,
                    )
                )
            } catch (e: Exception) {
                Log.e("PlaybackViewModel", "Could not restore the deleted playlist", e)
            }
        }
    }
    fun removeTrackFromPlaylist(pId: Long, tId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            musicRepository.removeTrackFromPlaylist(pId, tId)

            // If removing from Favorites, update the isFavorite flag in library_tracks
            val playlists = musicRepository.getAllPlaylists().first()
            if (playlists.find { it.id == pId }?.name == "Favorites") {
                musicRepository.updateFavoriteStatus(tId, false)
            }

            if (tId == _currentPlayingSong.value?.id?.toString()) withContext(Dispatchers.Main) { _isCurrentTrackFavorite.value = false }
        }
    }

    fun permanentUpdateSongMetadata(
        context: Context,
        songId: Long,
        title: String,
        artist: String,
        album: String,
        year: String = "",
        genre: String = "",
        artUri: Uri? = null,
        path: String = "",
        albumArtist: String = "",
        extraArtists: String = "",
        extraGenres: String = "",
        trackNumber: Int = 0,
        discNumber: Int = 0,
        composer: String = "",
    ) {
        metadataUpdateUseCase.permanentUpdateSongMetadata(
            context,
            songId,
            title,
            artist,
            album,
            year,
            genre,
            artUri,
            path,
            metadataUpdateListener,
            albumArtist,
            extraArtists,
            extraGenres,
            trackNumber,
            discNumber,
            composer,
        )
    }

    private fun finishFailedMetadataUpdate(refresh: Boolean) {
        viewModelScope.launch(Dispatchers.Main) {
            mediaController?.let { controller ->
                try {
                    val endBundle = Bundle().apply { putBoolean("ENABLED", false) }
                    controller.sendCustomCommand(SessionCommand("SET_METADATA_UPDATING", Bundle.EMPTY), endBundle)
                } catch (_: Exception) {}
            }
            isPerformingManualUpdate = false
            if (refresh) {
                loadSongs(force = true)
            }
        }
    }

    private fun finishMetadataUpdate(data: PendingTrackEdit, refresh: Boolean) {
        viewModelScope.launch(Dispatchers.Main) {
            mediaController?.let { controller ->
                // 1. End the "updating" state to resume transitions
                val endBundle = Bundle().apply { putBoolean("ENABLED", false) }
                controller.sendCustomCommand(SessionCommand("SET_METADATA_UPDATING", Bundle.EMPTY), endBundle)
                
                // 2. Explicitly tell the service to refresh the current item's metadata
                controller.sendCustomCommand(SessionCommand("REFRESH_CURRENT_METADATA", Bundle.EMPTY), Bundle.EMPTY)
                
                // 3. Force a local sync immediately
                delay(200.milliseconds)
                syncServiceStateWithLiveData()
            }
            
            val previousPath = originalTrackList.firstOrNull { it.id == data.songId }?.path.orEmpty()
            // Update local originalTrackList if possible to show changes immediately
            originalTrackList = originalTrackList.map { song ->
                if (song.id == data.songId) {
                    song.copy(
                        title = data.title,
                        artist = data.artist,
                        album = data.album,
                        path = data.path.ifEmpty { song.path }
                    )
                } else song
            }
            
            // Update current queue and refresh library lists
            _currentQueue.value = _currentQueue.value.map { song ->
                if (song.id == data.songId) {
                    song.copy(
                        title = data.title,
                        artist = data.artist,
                        album = data.album,
                        path = data.path.ifEmpty { song.path }
                    )
                } else song
            }
            
            notifyArtworkUpdated(data.path.ifEmpty { previousPath }, data.songId)

            // Ensure currentSortedList is also updated by re-sorting, which also calls refreshLibraryDisplay()
            sortTracks(currentSortOrder, currentSortDirection)
            
            // Also update current song if it's the one being edited
            if (_currentPlayingSong.value?.id == data.songId) {
                _currentPlayingSong.value = _currentPlayingSong.value?.copy(
                    title = data.title,
                    artist = data.artist,
                    album = data.album
                )
            }

            if (refresh) {
                delay(2.5.seconds) // Give MediaStore and MediaScanner more time
                loadSongs(force = true)
            }
            isPerformingManualUpdate = false
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) { evaluateActiveAudioDevice() }
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) { evaluateActiveAudioDevice() }
    }

    init {
        viewModelScope.launch(Dispatchers.Main) {
            val context = getApplication<Application>().applicationContext

            // The sleep timer runs in the playback service, so it keeps going
            // when this screen goes away. Mirror its countdown into the flows
            // the player and the sleep-timer sheet already show.
            launch {
                com.music.myusiq.service.SleepTimerState.secondsLeft.collect { seconds ->
                    _sleepTimerTimeLeft.value = com.music.myusiq.service.SleepTimerState.display(seconds)
                    _isSleepTimerActive.value = seconds != null
                    _sleepTimerMinutes.value = if (seconds == null) 0 else (seconds + 59) / 60
                }
            }
            
            // 2. Load library in parallel
            withContext(Dispatchers.IO) {
                loadSongsInternal()
                loadFoldersInternal()
            }

            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    if (isPerformingManualUpdate) {
                        Log.d("PlaybackViewModel", "Skipping observer reload during manual update")
                        return
                    }
                    viewModelScope.launch { delay(2500.milliseconds); isSongsLoaded = false; loadSongs() }
                }
            }
            mediaStoreObserver = observer
            context.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)

            launch {
                musicRepository.getPlaylistsWithTracks().collect { playlists ->
                    val favs = playlists.find { it.playlist.name == "Favorites" }
                _favoriteTrackIds.value = favs?.tracks?.asSequence()?.map { it.id }?.toSet() ?: emptySet()
                    
                    // Also update isCurrentTrackFavorite if current song is set
                    _currentPlayingSong.value?.let { song ->
                        _isCurrentTrackFavorite.value = _favoriteTrackIds.value.contains(song.id.toString())
                    }
                }
            }
            launch {
                audioSessionId.collect { id ->
                    if (id != -1) {
                        EqualizerManager.initEqualizer(context, id)
                    }
                }
            }
            loadRecentSearches()
        }
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, Handler(Looper.getMainLooper()))
        evaluateActiveAudioDevice()
    }

    private fun evaluateActiveAudioDevice() {
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        var route = EqualizerManager.PROFILE_SPEAKER
        for (d in devices) {
            if (d.isSink) {
                when (d.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> { route = EqualizerManager.PROFILE_BLUETOOTH; break }
                    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET -> { route = EqualizerManager.PROFILE_WIRED; break }
                    else -> { /* Other devices use default PROFILE_SPEAKER */ }
                }
            }
        }
        EqualizerManager.updateDetectedHardwareRoute(route)
    }

    fun forceScanMediaLibrary(context: Context? = null) { 
        viewModelScope.launch(Dispatchers.IO) { 
            AndroidMusicScanner.invalidateCache()
            context?.let { ctx ->
                try {
                    val musicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
                    if (musicDir.exists()) {
                        MediaScannerConnection.scanFile(
                            ctx,
                            arrayOf(musicDir.absolutePath),
                            null,
                            null
                        )
                    }
                } catch (_: Exception) {}
            }
            _isLibraryLoading.value = true
            isSongsLoaded = false
            // The explicit rescan is the only place that walks the folders.
            loadSongsInternal(force = true, deep = true)
        } 
    }

    fun deleteTrackFromStorage(context: Context, song: Song) {
        deleteTracksFromStorage(context, listOf(song))
    }

    fun deleteTracksFromStorage(context: Context, songs: List<Song>) {
        if (songs.isEmpty()) return
        isPerformingManualUpdate = true
        viewModelScope.launch {
            val deletedLocal = mutableListOf<Song>()
            val mediaSongs = mutableListOf<Song>()
            withContext(Dispatchers.IO) {
                for (song in songs) {
                    when (TrackDeleteResolver.kind(song)) {
                        TrackDeleteResolver.Kind.LOCAL_FILE -> {
                            val file = File(TrackDeleteResolver.localPath(song))
                            if (file.exists() && file.delete()) deletedLocal.add(song)
                        }
                        TrackDeleteResolver.Kind.CONTENT_URI -> {
                            val uri = Uri.parse(song.path)
                            val ok = try {
                                DocumentsContract.deleteDocument(context.contentResolver, uri)
                            } catch (_: Exception) {
                                try { context.contentResolver.delete(uri, null, null) > 0 } catch (_: Exception) { false }
                            }
                            if (ok) deletedLocal.add(song)
                        }
                        TrackDeleteResolver.Kind.MEDIA_STORE -> mediaSongs.add(song)
                    }
                }
            }
            if (mediaSongs.isNotEmpty()) {
                val uris = mediaSongs.map {
                    ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it.id)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    pendingDeleteSongs = mediaSongs
                    try {
                        val intent = MediaStore.createDeleteRequest(context.contentResolver, uris)
                        _pendingDeleteIntent.value = IntentSenderRequest.Builder(intent.intentSender).build()
                    } catch (e: Exception) {
                        Log.e("PlaybackViewModel", "Could not create delete request", e)
                        pendingDeleteSongs = emptyList()
                        isPerformingManualUpdate = false
                    }
                    if (deletedLocal.isNotEmpty()) {
                        cleanupDeletedSongs(deletedLocal, clearPending = false)
                    }
                } else {
                    withContext(Dispatchers.IO) { uris.forEach { uri -> context.contentResolver.delete(uri, null, null) } }
                    cleanupDeletedSongs(deletedLocal + mediaSongs, clearPending = true)
                }
            } else if (deletedLocal.isNotEmpty()) {
                cleanupDeletedSongs(deletedLocal, clearPending = true)
            } else {
                isPerformingManualUpdate = false
            }
        }
    }

    fun requestDelete(intent: PendingIntent, songs: List<Song> = emptyList()) {
        isPerformingManualUpdate = true
        if (songs.isNotEmpty()) {
            pendingDeleteSongs = songs
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            _pendingDeleteIntent.value = IntentSenderRequest.Builder(intent.intentSender).build()
        }
    }

    fun requestEdit(intent: PendingIntent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            _pendingWriteIntent.value = IntentSenderRequest.Builder(intent.intentSender).build()
        }
    }

    /**
     * Asks for a MediaStore write grant on behalf of the audio trimmer. After
     * the user allows it, [onGranted] runs the trim again instead of the
     * metadata-edit path, which has no data for a trimmer save.
     */
    fun requestTrimmerWriteRetry(intent: PendingIntent, onGranted: () -> Unit) {
        pendingTrimmerRetry = onGranted
        _pendingWriteIntent.value = IntentSenderRequest.Builder(intent.intentSender).build()
    }

    fun consumePendingDeleteIntent() { 
        _pendingDeleteIntent.value = null
        pendingDeleteSongId = null
        pendingDeleteSongs = emptyList()
        isPerformingManualUpdate = false
    }

    fun processTrackDeletion() {
        val songsToDelete = if (pendingDeleteSongs.isNotEmpty()) {
            pendingDeleteSongs
        } else {
            val id = pendingDeleteSongId
            if (id != null) originalTrackList.filter { it.id == id } else emptyList()
        }
        if (songsToDelete.isEmpty()) {
            isPerformingManualUpdate = false
            return
        }
        viewModelScope.launch {
            cleanupDeletedSongs(songsToDelete, clearPending = true)
        }
    }

    /** Cleans library rows and UI for files that were really deleted. */
    private suspend fun cleanupDeletedSongs(songsToDelete: List<Song>, clearPending: Boolean) {
        if (songsToDelete.isEmpty()) return
        val idsToDelete = songsToDelete.map { it.id }.toSet()
        withContext(Dispatchers.IO) {
            songsToDelete.forEach { song ->
                try {
                    deleteLyrics(song.path)
                    musicRepository.deleteOverride(song.path)
                    musicRepository.deleteLyrics(song.path)
                    musicRepository.removeTrackFromAllPlaylists(song.id.toString())
                    musicRepository.deleteLibraryTrack(song.id.toString())
                } catch (e: Exception) {
                    Log.e("PlaybackViewModel", "Error cleaning up deleted track ${song.id}", e)
                }
            }
        }
        withContext(Dispatchers.Main) {
            val controller = mediaController
            if (controller != null) {
                val indicesToRemove = mutableListOf<Int>()
                for (i in 0 until controller.mediaItemCount) {
                    val mediaItem = controller.getMediaItemAt(i)
                    val mediaIdLong = mediaItem.mediaId.toLongOrNull()
                    if (mediaIdLong != null && idsToDelete.contains(mediaIdLong)) {
                        indicesToRemove.add(i)
                    }
                }
                indicesToRemove.sortDescending()
                for (idx in indicesToRemove) {
                    try {
                        if (idx < controller.mediaItemCount) controller.removeMediaItem(idx)
                    } catch (e: Exception) {
                        Log.e("PlaybackViewModel", "Error removing track from controller at index $idx", e)
                    }
                }
            }
            val nq = _currentQueue.value.filter { !idsToDelete.contains(it.id) }
                _currentQueue.value = nq
                
                originalTrackList = originalTrackList.filter { !idsToDelete.contains(it.id) }
                currentSortedList = currentSortedList?.filter { !idsToDelete.contains(it.id) }
                refreshLibraryDisplay()
                // Only now, after the files are really deleted, drop their mood
                // profiles. A cancelled delete dialog must keep them (R23).
                if (idsToDelete.isNotEmpty()) invalidateMoodProfilesFor(idsToDelete.toList())
                consumePendingDeleteIntent()
                syncServiceStateWithLiveData()

            // Keep manual update flag true for 3 seconds, then rescan so a
            // failed delete is not hidden from the library.
            viewModelScope.launch {
                delay(3000)
                if (clearPending) isPerformingManualUpdate = false
                forceScanMediaLibrary(getApplication())
            }
        }
    }

    /**
     * I6: the tick loop slows down when paused or in the background.
     * Seek and play transitions still sync from the Player.Listener callbacks,
     * so the seek bar and lyrics react at once without a 32 ms spin loop.
     */
    fun setUiVisible(visible: Boolean) {
        val wasVisible = uiVisible
        uiVisible = visible
        if (visible && !wasVisible) {
            viewModelScope.launch(Dispatchers.Main) { syncServiceStateWithLiveData() }
        }
    }

    private fun startProgressPolling() {
        progressJob?.cancel()
        progressJob = viewModelScope.launch(Dispatchers.Main) {
            var lastSavedPos = -1
            var lastThrottledUpdate = 0L
            while (isActive) {
                val controller = mediaController
                val isPlaying = controller?.isPlaying == true
                val visible = uiVisible
                if (controller != null && isPlaying) {
                    val pos = controller.currentPosition.toInt()
                    val dur = controller.duration.toInt()
                    if (ProgressTickPolicy.shouldPublishUi(isPlaying, visible)) {
                        _currentPosition.value = pos

                        val now = System.currentTimeMillis()
                        if (now - lastThrottledUpdate >= 500) {
                            _currentPositionThrottled.value = pos
                            lastThrottledUpdate = now
                            moodAutoDj.maybeExtend(mediaController)
                        }

                        if (dur > 0) _playbackProgressPct.value = ((pos * 100f) / dur.toFloat()).toInt().coerceIn(0, 100)
                    }
                    if (controller.currentMediaItem != null) {
                        if (feedbackMediaId == null) feedbackMediaId = controller.currentMediaItem?.mediaId
                        feedbackLastPositionMs = pos.toFloat()
                        feedbackLastDurationMs = dur.toFloat()
                    }
                    if (ProgressTickPolicy.shouldPersistPosition(lastSavedPos, pos)) {
                        lastSavedPos = pos
                        val path = _currentPlayingSong.value?.path
                        val isLongTrack = dur.toLong() >= resumeMinDurationMs
                        viewModelScope.launch(Dispatchers.IO) {
                            persistence.saveLastPosition(pos.toLong())
                            if (path != null && isLongTrack) {
                                if (pos <= resumeMinPositionMs || pos >= dur - 5_000) {
                                    // Near the start or near the end: no spot to
                                    // come back to.
                                    persistence.clearResumePosition(path)
                                } else {
                                    persistence.saveResumePosition(path, pos.toLong())
                                }
                            }
                        }
                    }
                }
                delay(ProgressTickPolicy.tickIntervalMs(isPlaying, visible).milliseconds)
            }
        }
    }

    // ---- Playback-driven mood learning ---------------------------------
    // While a track plays, remember its id and latest position; when the
    // player moves to the next item, the fraction the user actually listened
    // to becomes feedback for the track's mood profile (finished -> +,
    // early skip -> -).
    private var feedbackMediaId: String? = null
    private var feedbackLastPositionMs = 0f
    private var feedbackLastDurationMs = 0f

    private fun captureListeningFeedback() {
        val mediaId = feedbackMediaId ?: return
        val dur = feedbackLastDurationMs
        if (dur <= 0) return
        val fraction = (feedbackLastPositionMs / dur).coerceIn(0f, 1f)
        val id = mediaId
        feedbackMediaId = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                moodEngine.applyListeningFeedback(id, fraction)
            } catch (_: Exception) {
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            captureListeningFeedback()
            feedbackMediaId = mediaItem?.mediaId
            feedbackLastPositionMs = 0f
            feedbackLastDurationMs = mediaController?.duration?.toFloat() ?: 0f
            syncServiceStateWithLiveData()
            refreshAudioSessionId()
            moodAutoDj.trackPlayed(mediaItem?.mediaId)
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                moodAutoDj.maybeExtend(mediaController)
            }
        }
        override fun onPlaybackStateChanged(playbackState: Int) { syncServiceStateWithLiveData() }
        override fun onIsPlayingChanged(isPlaying: Boolean) { syncServiceStateWithLiveData() }
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) { syncServiceStateWithLiveData() }
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) { syncServiceStateWithLiveData() }
        override fun onRepeatModeChanged(repeatMode: Int) { syncServiceStateWithLiveData() }
        override fun onPlayerError(error: PlaybackException) {
            Log.e("PlaybackViewModel", "Player error: ${error.errorCode}", error)
            syncServiceStateWithLiveData()
        }
        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                syncServiceStateWithLiveData()
            }
        }
    }

    private val controllerListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            handleControllerDisconnected(controller)
        }
    }

    private fun initController(context: Context) {
        if (isCleared) return
        if (controllerFuture != null || mediaController != null) return
        val appContext = context.applicationContext ?: context
        controllerContext = appContext
        try {
            val sessionToken = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
            val future = MediaController.Builder(appContext, sessionToken)
                .setListener(controllerListener)
                .buildAsync()
            controllerFuture = future
            future.addListener({
                if (isCleared) return@addListener
                if (controllerFuture !== future) return@addListener
                try {
                    val controller = future.get()
                    controllerFuture = null
                    controllerRetryAttempt = 0
                    mediaController = controller
                    controller.addListener(playerListener)
                    onControllerConnected(controller)
                } catch (t: Throwable) {
                    Log.e("PlaybackViewModel", "Error after MediaController connection", t)
                    if (controllerFuture === future) controllerFuture = null
                    scheduleControllerRetry()
                }
            }, MoreExecutors.directExecutor())
        } catch (t: Throwable) {
            Log.e("PlaybackViewModel", "Failed to initialize MediaController", t)
            controllerFuture = null
            scheduleControllerRetry()
        }
    }

    private fun onControllerConnected(controller: MediaController) {
        syncServiceStateWithLiveData()
        refreshAudioSessionId()

        // If there's a pending playback from an early click, execute it now
        val pending = pendingPlayback
        if (pending != null) {
            pendingPlayback = null
            pendingShortcutPlay = false
            restoreJob?.cancel()
            restoreJob = null
            Log.i("PlaybackViewModel", "Executing pending playback for ${pending.first.getOrNull(pending.second)?.title}")
            // playSong clears the Auto-DJ mood (it assumes a new
            // non-mood request); the mood was armed AFTER the
            // original call, so preserve it across this deferred run.
            val armedMood = moodAutoDj.activeMood
            playSong(pending.first, pending.second, playImmediately = true)
            if (armedMood != null) {
                moodAutoDj.arm(armedMood)
            }
        } else if (pendingShortcutPlay) {
            // M14: the Play shortcut was tapped before the controller existed.
            pendingShortcutPlay = false
            if (controller.mediaItemCount > 0) {
                togglePlayPause()
            } else {
                playAfterRestore = true
                restoreLastPlayedTrack()
            }
        } else {
            restoreLastPlayedTrack()
        }

        startProgressPolling()
    }

    /** H7: the controller died (service restarted or was released). Drop it and reconnect once. */
    private fun handleControllerDisconnected(controller: MediaController) {
        if (isCleared) return
        if (mediaController !== controller) return
        progressJob?.cancel()
        progressJob = null
        runCatching { controller.removeListener(playerListener) }
        mediaController = null
        controllerFuture = null
        controllerRetryAttempt = 0
        val ctx = controllerContext
        if (ctx != null) {
            controllerRetryJob?.cancel()
            controllerRetryJob = viewModelScope.launch(Dispatchers.Main) {
                if (isCleared) return@launch
                if (mediaController == null && controllerFuture == null) {
                    initController(ctx)
                }
            }
        }
    }

    private fun scheduleControllerRetry() {
        if (isCleared) return
        if (!ControllerRetryPolicy.shouldRetry(controllerRetryAttempt)) {
            Log.w("PlaybackViewModel", "MediaController retry budget exhausted")
            return
        }
        val delayMs = ControllerRetryPolicy.delayMs(controllerRetryAttempt)
        controllerRetryAttempt++
        val ctx = controllerContext ?: return
        controllerRetryJob?.cancel()
        controllerRetryJob = viewModelScope.launch(Dispatchers.Main) {
            delay(delayMs)
            if (isCleared) return@launch
            if (mediaController == null && controllerFuture == null) {
                initController(ctx)
            }
        }
    }

    fun refreshAudioSessionId() {
        val controller = mediaController ?: return
        val command = SessionCommand("GET_AUDIO_SESSION_ID", Bundle.EMPTY)
        val future = controller.sendCustomCommand(command, Bundle.EMPTY)
        future.addListener({
            try {
                val result = future.get()
                if (result.resultCode == SessionResult.RESULT_SUCCESS) {
                    val sessionId = result.extras.getInt("AUDIO_SESSION_ID", -1)
                    if (sessionId != -1) {
                        _audioSessionId.value = sessionId
                    }
                }
            } catch (e: Exception) {
                Log.e("PlaybackViewModel", "Error refreshing session ID", e)
            }
        }, MoreExecutors.directExecutor())
    }

    fun bindToPlaybackService(context: Context) {
        initController(context)
    }

    private fun syncServiceStateWithLiveData() {
        val controller = mediaController ?: return
        if (isUserChangingTrack) return
        
        // 1. Map the controller window to the full logical queue. A queue
        // over 1000 tracks gives the controller only a window around the
        // current track; never replace the full logical queue with it.
        if (controller.mediaItemCount > 0) {
            val controllerItemIds = (0 until controller.mediaItemCount).map { i ->
                controller.getMediaItemAt(i).mediaId
            }
            val logicalIds = _currentQueue.value.map { it.id.toString() }
            val foundStart = QueueWindow.windowStart(logicalIds, controllerItemIds)
            if (foundStart == null) {
                val restoredQueue = mutableListOf<Song>()
                for (i in 0 until controller.mediaItemCount) {
                    val item = controller.getMediaItemAt(i)
                    val metadata = item.mediaMetadata
                    val extras = metadata.extras ?: Bundle.EMPTY
                    val songId = extras.getLong("id", item.mediaId.toLongOrNull() ?: -1L)
                    val path = extras.getString("path")
                        ?: item.requestMetadata.mediaUri?.path
                        ?: item.localConfiguration?.uri?.path
                        ?: ""
                    val matchedSong = originalTrackList.find {
                        it.id == songId || (path.isNotBlank() && PlatformUtils.normalizePath(it.path) == PlatformUtils.normalizePath(path))
                    }
                    if (matchedSong != null) {
                        restoredQueue.add(matchedSong)
                    } else {
                        restoredQueue.add(Song(
                            id = songId,
                            title = metadata.title?.toString() ?: "Unknown",
                            artist = metadata.artist?.toString() ?: "Unknown",
                            path = path,
                            duration = extras.getInt("duration", 0),
                            albumId = extras.getLong("albumId", -1L),
                            album = metadata.albumTitle?.toString() ?: "Unknown"
                        ))
                    }
                }
                _currentQueue.value = restoredQueue
                queueWindowStart = 0
            } else {
                queueWindowStart = foundStart
            }
        }

        // 2. Ensure player is prepared if it has items but is idle
        if (controller.playbackState == Player.STATE_IDLE && controller.mediaItemCount > 0) {
            controller.prepare()
        }

        val currentMediaItem = controller.currentMediaItem
        val currentMediaId = currentMediaItem?.mediaId
        val song = _currentQueue.value.find { it.id.toString() == currentMediaId }
        
        Log.d("PlaybackViewModel", "Sync State: mediaId=$currentMediaId, songFound=${song != null}, queueSize=${_currentQueue.value.size}")

        if (song != null) {
            _currentPlayingSong.value = song
        } else if (currentMediaItem == null) {
            _currentPlayingSong.value = null
        }
        
        _currentSongIndex.value = QueueWindow.logicalIndex(
            queueWindowStart,
            controller.currentMediaItemIndex,
        )
        _isPlaying.value = controller.isPlaying
        _shuffleModeEnabled.value = controller.shuffleModeEnabled
        _playbackSpeed.value = controller.playbackParameters.speed
        _currentPosition.value = controller.currentPosition.toInt()
        
        _repeatMode.value = when(controller.repeatMode) {
            Player.REPEAT_MODE_ONE -> PlaybackService.RepeatState.ONE
            Player.REPEAT_MODE_ALL -> PlaybackService.RepeatState.ALL
            else -> PlaybackService.RepeatState.OFF
        }
        
        song?.let { songItem ->
            waveformJob?.cancel()
            waveformJob = viewModelScope.launch {
                val fav = musicRepository.isTrackFavorite(songItem.id.toString())
                val entity = musicRepository.getTrackByIdSync(songItem.id.toString())
                _isCurrentTrackFavorite.value = fav
                _currentTrackWaveform.value = entity?.waveformAmplitudes

                // Defer heavy waveform extraction so ExoPlayer gets 100% of I/O priority at playback start
                delay(750)

                val waveformUsable = entity?.waveformAmplitudes != null &&
                    !WaveformExtractor.isSaturated(entity.waveformAmplitudes) &&
                    !WaveformExtractor.isLegacyPeakEnvelope(entity.waveformAmplitudes) &&
                    !WaveformExtractor.isLowResolution(entity.waveformAmplitudes)
                if (entity?.waveformAmplitudes == null || !waveformUsable) {
                    val waveform = WaveformExtractor.extractWaveform(getApplication(), songItem.path.toUri())
                    if (waveform != null) {
                        _currentTrackWaveform.value = waveform
                        val energy = MusicEnergyAnalyzer.analyze(waveform)
                        val updatedEntity = (entity ?: TrackEntity(
                            id = songItem.id.toString(),
                            title = songItem.title,
                            artist = songItem.artist
                        )).copy(waveformAmplitudes = waveform, energyScore = energy)
                        musicRepository.upsertTrack(updatedEntity)
                    }
                } else if (entity.energyScore == -1) {
                    // Back-fill energy score if waveform exists but energy doesn't
                    val energy = MusicEnergyAnalyzer.analyze(entity.waveformAmplitudes)
                    musicRepository.upsertTrack(entity.copy(energyScore = energy))
                }
            }
        }
    }

    private fun persistQueue(list: List<Song>) {
        val paths = list.map { it.path }
        viewModelScope.launch(Dispatchers.IO) { persistence.saveCurrentQueue(paths) }
    }

    /**
     * H6: applies one queue window to the controller under a request token.
     * Mapping happens off the main thread; on Main a stale request is dropped
     * if a newer one superseded it or the controller changed. queueWindowStart
     * is assigned atomically with setMediaItems.
     */
    private fun applyQueueWindow(
        controller: MediaController,
        list: List<Song>,
        window: QueueWindow.Window<Song>,
        playWhenReady: Boolean,
        seekPositionMs: Long = C.TIME_UNSET,
    ) {
        val token = ++playRequestToken
        playMappingJob?.cancel()
        isUserChangingTrack = true
        playMappingJob = viewModelScope.launch(playMappingDispatcher) {
            val items = try {
                window.items.map { it.toMediaItem() }
            } catch (t: Throwable) {
                Log.e("PlaybackViewModel", "Failed to map queue items", t)
                withContext(Dispatchers.Main) {
                    if (token == playRequestToken) isUserChangingTrack = false
                }
                return@launch
            }
            withContext(Dispatchers.Main) {
                if (token != playRequestToken) return@withContext
                isUserChangingTrack = false
                if (isCleared || mediaController !== controller) return@withContext
                queueWindowStart = window.startIndex
                controller.setMediaItems(items, window.currentIndex, seekPositionMs)
                controller.playWhenReady = playWhenReady
                controller.prepare()
                if (playWhenReady) controller.play()
            }
        }
        persistQueue(list)
    }

    private fun clearControllerQueue(controller: MediaController) {
        playRequestToken++
        playMappingJob?.cancel()
        isUserChangingTrack = false
        queueWindowStart = 0
        controller.clearMediaItems()
    }

    private fun rebuildControllerForQueue(
        controller: MediaController,
        list: List<Song>,
        currentLogicalIndex: Int,
        seekPositionMs: Long = C.TIME_UNSET,
    ) {
        if (list.isEmpty()) {
            clearControllerQueue(controller)
            return
        }
        val safeIndex = currentLogicalIndex.coerceIn(0, list.lastIndex)
        val window = QueueWindow.around(list, safeIndex)
        applyQueueWindow(
            controller = controller,
            list = list,
            window = window,
            playWhenReady = controller.playWhenReady,
            seekPositionMs = seekPositionMs,
        )
    }

    private fun rebuildAfterQueueEdit(
        controller: MediaController,
        list: List<Song>,
        newCurrentIndex: Int,
        currentId: Long?,
    ) {
        if (list.isEmpty()) {
            clearControllerQueue(controller)
            return
        }
        val playingId = list.getOrNull(newCurrentIndex)?.id
        val position = if (currentId != null && playingId == currentId && controller.mediaItemCount > 0) {
            controller.currentPosition
        } else {
            C.TIME_UNSET
        }
        rebuildControllerForQueue(controller, list, newCurrentIndex, position)
    }

    private fun currentSongId(): Long? = _currentPlayingSong.value?.id

    private fun logicalIndexAfterMutation(list: List<Song>, currentId: Long?, fallback: Int): Int {
        if (list.isEmpty()) return -1
        if (currentId != null) {
            val byId = list.indexOfFirst { it.id == currentId }
            if (byId != -1) return byId
        }
        return fallback.coerceIn(0, list.lastIndex)
    }

    fun playSong(list: List<Song>, index: Int, playImmediately: Boolean = true, shouldExpand: Boolean = false) {
        Log.d("PlaybackViewModel", "playSong called: index=$index, listSize=${list.size}, playImmediately=$playImmediately")

        // A brand-new playback request replaces the queue source; mood Auto-DJ
        // is re-armed right after by the fragment if this IS a mood playlist.
        moodAutoDj.disarm()
        
        if (playImmediately) {
            restoreJob?.cancel()
            restoreJob = null
            hasUserStartedPlayback = true
        }

        val safeIndex = if (list.isEmpty()) -1 else index.coerceIn(0, list.lastIndex)

        // 1. Update UI state flows immediately for maximum responsiveness
        _currentQueue.value = list
        _currentPlayingSong.value = if (safeIndex in list.indices) list[safeIndex] else null
        _currentSongIndex.value = safeIndex
        _isPlaying.value = playImmediately
        if (shouldExpand) expandPlayer()

        val controller = mediaController
        if (controller == null) {
            Log.w("PlaybackViewModel", "MediaController not ready, queuing playback request")
            pendingPlayback = Pair(list, if (safeIndex < 0) 0 else safeIndex)
            return
        }

        if (list.isEmpty()) {
            clearControllerQueue(controller)
            controller.playWhenReady = false
            persistQueue(list)
            return
        }

        // Window large lists to prevent OutOfMemoryError in ExoPlayer.
        // The logical queue above keeps all tracks and the saved state stores it.
        val window = QueueWindow.around(list, safeIndex)
        val effectiveList = window.items
        val effectiveIndex = window.currentIndex

        // 2. Optimization: Check if the new list matches the existing controller queue
        val matchesController = queueWindowStart == window.startIndex &&
            controller.mediaItemCount == effectiveList.size &&
            (0 until controller.mediaItemCount).all { i ->
                controller.getMediaItemAt(i).mediaId == effectiveList[i].id.toString()
            }

        if (matchesController) {
            if (controller.currentMediaItemIndex != effectiveIndex) {
                controller.seekTo(effectiveIndex, C.TIME_UNSET)
            }
            if (playImmediately) {
                controller.playWhenReady = true
                controller.prepare()
                controller.play()
            } else {
                controller.playWhenReady = false
            }
            persistQueue(list)
            return
        }

        // 3. Set items asynchronously off the main thread under a request token
        applyQueueWindow(
            controller = controller,
            list = list,
            window = window,
            playWhenReady = playImmediately,
        )
    }

    fun insertIntoQueueNext(song: Song) {
        val listBefore = _currentQueue.value
        val currentId = currentSongId()
        val existing = listBefore.indexOfFirst { it.id == song.id }
        val list = listBefore.toMutableList()
        if (existing != -1) list.removeAt(existing)
        val currentLogicalIndex = _currentSongIndex.value
        val idx = if (currentLogicalIndex == -1) 0 else (currentLogicalIndex + 1).coerceAtMost(list.size)
        list.add(idx, song)
        val newCurrent = logicalIndexAfterMutation(list, currentId, idx)
        _currentQueue.value = list
        _currentSongIndex.value = newCurrent

        val controller = mediaController
        if (controller == null) {
            persistQueue(list)
            return
        }
        val sizeBefore = listBefore.size
        val inPlace = existing == -1 &&
            queueWindowStart == 0 &&
            controller.mediaItemCount == sizeBefore &&
            list.size <= QueueWindow.MAX_SIZE
        if (inPlace) {
            controller.addMediaItem(idx.coerceAtMost(controller.mediaItemCount), song.toMediaItem())
        } else {
            rebuildAfterQueueEdit(controller, list, newCurrent, currentId)
        }
        persistQueue(list)
    }

    fun appendToQueue(song: Song) {
        val listBefore = _currentQueue.value
        val currentId = currentSongId()
        val existingIndex = listBefore.indexOfFirst { it.id == song.id }
        
        if (existingIndex != -1) {
            // Move to end if already present
            if (existingIndex == listBefore.size - 1) return // Already at the end
            
            val list = listBefore.toMutableList()
            val moved = list.removeAt(existingIndex)
            list.add(moved)
            val newCurrent = logicalIndexAfterMutation(list, currentId, _currentSongIndex.value)
            _currentQueue.value = list
            _currentSongIndex.value = newCurrent

            val controller = mediaController
            if (controller == null) {
                persistQueue(list)
                return
            }
            val inPlace = queueWindowStart == 0 &&
                controller.mediaItemCount == listBefore.size &&
                existingIndex < controller.mediaItemCount
            if (inPlace) {
                controller.moveMediaItem(existingIndex, list.size - 1)
                viewModelScope.launch {
                    delay(200)
                    syncServiceStateWithLiveData()
                }
            } else {
                rebuildAfterQueueEdit(controller, list, newCurrent, currentId)
            }
            persistQueue(list)
            return
        }
        
        val list = listBefore.toMutableList()
        list.add(song)
        val newCurrent = logicalIndexAfterMutation(list, currentId, _currentSongIndex.value)
        _currentQueue.value = list
        _currentSongIndex.value = newCurrent

        val controller = mediaController
        if (controller == null) {
            persistQueue(list)
            return
        }
        val inPlace = queueWindowStart == 0 &&
            controller.mediaItemCount == listBefore.size &&
            list.size <= QueueWindow.MAX_SIZE
        if (inPlace) {
            controller.addMediaItem(song.toMediaItem())
        } else {
            rebuildAfterQueueEdit(controller, list, newCurrent, currentId)
        }
        persistQueue(list)
    }

    fun moveTrackInQueue(from: Int, to: Int) {
        if (from == to) return
        val list = _currentQueue.value.toMutableList()
        val oldIndex = _currentSongIndex.value
        
        if (from in list.indices && to in list.indices) {
            val s = list.removeAt(from)
            list.add(to, s)
            
            // Predict new index if the playing song moved or was affected by the move
            val newIndex = when (oldIndex) {
                from -> to
                in (from + 1)..to -> oldIndex - 1
                in to..<from -> oldIndex + 1
                else -> oldIndex
            }
            
            _currentSongIndex.value = newIndex
            _currentQueue.value = list
        }
    }

    fun reorderQueueTracks(from: Int, to: Int) {
        if (from == to) return
        val list = _currentQueue.value
        if (from !in list.indices || to !in list.indices) return
        val currentId = currentSongId()
        val newCurrent = logicalIndexAfterMutation(list, currentId, _currentSongIndex.value)
        _currentSongIndex.value = newCurrent

        val controller = mediaController
        if (controller != null) {
            // The controller mirrors the logical queue only when it holds the
            // whole queue (no >1000 window). Otherwise rebuild the window.
            val inPlace = queueWindowStart == 0 &&
                controller.mediaItemCount == list.size &&
                from < controller.mediaItemCount &&
                to < controller.mediaItemCount
            if (inPlace) {
                controller.moveMediaItem(from, to)

                // Force a re-sync of current index and playing song from the service's truth
                viewModelScope.launch {
                    delay(200)
                    syncServiceStateWithLiveData()
                }
            } else {
                rebuildAfterQueueEdit(controller, list, newCurrent, currentId)
            }
        }
        persistQueue(list)
    }

    fun deleteTrackFromQueue(index: Int) {
        val listBefore = _currentQueue.value
        if (index !in listBefore.indices) return
        val currentId = currentSongId()
        val list = listBefore.toMutableList()
        list.removeAt(index)
        val newCurrent = logicalIndexAfterMutation(list, currentId, index)
        _currentQueue.value = list
        _currentSongIndex.value = newCurrent
        _currentPlayingSong.value = if (newCurrent in list.indices) list[newCurrent] else null

        val controller = mediaController
        if (controller == null) {
            persistQueue(list)
            return
        }
        if (list.isEmpty()) {
            clearControllerQueue(controller)
            persistQueue(list)
            return
        }
        val inPlace = queueWindowStart == 0 &&
            controller.mediaItemCount == listBefore.size &&
            index < controller.mediaItemCount
        if (inPlace) {
            controller.removeMediaItem(index)
        } else {
            rebuildAfterQueueEdit(controller, list, newCurrent, currentId)
        }
        persistQueue(list)
    }

    fun shuffleAllTracks(list: List<Song>) {
        if (list.isEmpty()) return
        // One-time random mix: shuffle the queue manually and play it in that
        // order. Do NOT also enable the player's persistent shuffle mode —
        // that would randomize the order a second time (Media3 keeps its own
        // shuffle order separate from the timeline) and leave the shuffle
        // button activated after a one-off "Shuffle All".
        setShuffleEnabled(false)
        val rand = list.shuffled()
        playSong(rand, 0, true)
        expandPlayer()
    }

    private fun restoreLastPlayedTrack() {
        val controller = mediaController ?: return
        if (hasUserStartedPlayback || (controller.mediaItemCount > 0 && _currentQueue.value.isNotEmpty())) {
            syncServiceStateWithLiveData()
            return
        }
        restoreJob?.cancel()
        restoreJob = viewModelScope.launch(Dispatchers.IO) {
            // Wait for library to be loaded, with short polling delay
            var timeout = 0
            while (!isSongsLoaded && timeout < 20) { 
                delay(100.milliseconds)
                timeout++
                val shouldReturn = withContext(Dispatchers.Main) {
                    controller.mediaItemCount > 0 || hasUserStartedPlayback
                }
                if (shouldReturn) {
                    withContext(Dispatchers.Main) { syncServiceStateWithLiveData() }
                    return@launch
                }
            }
            val finalCheck = withContext(Dispatchers.Main) {
                !isActive || controller.mediaItemCount > 0 || hasUserStartedPlayback
            }
            if (finalCheck) {
                withContext(Dispatchers.Main) { syncServiceStateWithLiveData() }
                return@launch
            }
            if (hasUserStartedPlayback) return@launch
            
            val savedQueuePaths = persistence.getSavedQueuePaths()
            val lastPath = persistence.lastSongPath.firstOrNull()
            val lastPos = persistence.lastPosition.firstOrNull() ?: 0L
            
            if (savedQueuePaths.isNotEmpty()) {
                val restoredQueue = mutableListOf<Song>()
                for (path in savedQueuePaths) {
                    val normSaved = PlatformUtils.normalizePath(path)
                    // 1. Direct path match
                    var found = originalTrackList.find { PlatformUtils.normalizePath(it.path) == normSaved }
                    
                    // 2. Fallback: Filename match (handles moves between folders)
                    if (found == null) {
                        val fileName = File(path).name
                        found = originalTrackList.find { File(it.path).name == fileName }
                    }
                    
                    found?.let { restoredQueue.add(it) }
                }
                
                if (restoredQueue.isNotEmpty()) {
                    if (hasUserStartedPlayback) return@launch
                    var restoredIdx = 0
                    if (lastPath != null) {
                        val normLast = PlatformUtils.normalizePath(lastPath)
                        val idx = restoredQueue.indexOfFirst { PlatformUtils.normalizePath(it.path) == normLast }
                        if (idx != -1) restoredIdx = idx
                        else {
                            // Fallback to filename for last track index
                            val lastFileName = File(lastPath).name
                            val idx2 = restoredQueue.indexOfFirst { File(it.path).name == lastFileName }
                            if (idx2 != -1) restoredIdx = idx2
                        }
                    }
                    
                    if (hasUserStartedPlayback) return@launch
                    withContext(Dispatchers.Main) {
                        if (!hasUserStartedPlayback) {
                            val shouldPlay = playAfterRestore
                            playAfterRestore = false
                            restoreJob = null
                            playSong(restoredQueue, restoredIdx, shouldPlay)
                            syncServiceStateWithLiveData()
                            applyRestoredPosition(restoredIdx, lastPos)
                        }
                    }
                    return@launch
                }
            }

            if (hasUserStartedPlayback) return@launch
            // Fallback to library restoration if no saved queue or all paths failed
            if (originalTrackList.isNotEmpty() && lastPath != null) {
                val normalizedPath = PlatformUtils.normalizePath(lastPath)
                val idx = originalTrackList.indexOfFirst { PlatformUtils.normalizePath(it.path) == normalizedPath }
                
                if (hasUserStartedPlayback) return@launch
                withContext(Dispatchers.Main) {
                    if (!hasUserStartedPlayback) {
                        val shouldPlay = playAfterRestore
                        playAfterRestore = false
                        restoreJob = null
                        if (idx != -1) {
                            playSong(originalTrackList, idx, shouldPlay)
                            syncServiceStateWithLiveData()
                            applyRestoredPosition(idx, lastPos)
                        } else {
                            playSong(originalTrackList, 0, shouldPlay)
                        }
                    }
                }
            } else if (originalTrackList.isNotEmpty()) {
                if (hasUserStartedPlayback) return@launch
                withContext(Dispatchers.Main) {
                    if (!hasUserStartedPlayback) {
                        val shouldPlay = playAfterRestore
                        playAfterRestore = false
                        restoreJob = null
                        playSong(originalTrackList, 0, shouldPlay)
                    }
                }
            }
        }
    }

    fun togglePlayPause() {
        mediaController?.let {
            if (it.isPlaying) {
                it.pause()
            } else {
                if ((it.playbackState == Player.STATE_IDLE || it.playbackState == Player.STATE_ENDED) && it.mediaItemCount > 0) {
                    if (it.playbackState == Player.STATE_ENDED) {
                        it.seekTo(it.currentMediaItemIndex, C.TIME_UNSET)
                    }
                    it.prepare()
                }
                it.play()
            }
            syncServiceStateWithLiveData()
        }
    }

    /**
     * M14: launcher "Play" shortcut entry point. On a cold start the
     * controller is not connected yet, so remember the request and run it when
     * the connection (and any saved-queue restore) is ready.
     */
    fun togglePlayPauseWhenReady() {
        val controller = mediaController
        if (controller == null) {
            pendingShortcutPlay = true
            return
        }
        if (controller.mediaItemCount > 0 || controller.currentMediaItem != null) {
            togglePlayPause()
            return
        }
        // Connected but nothing loaded yet: start playback after restoration.
        playAfterRestore = true
        restoreLastPlayedTrack()
    }

    fun pausePlayback() {
        mediaController?.pause()
        syncServiceStateWithLiveData()
    }


    fun playNextSong() {
        mediaController?.let {
            if (it.hasNextMediaItem()) it.seekToNextMediaItem()
            syncServiceStateWithLiveData()
        }
    }
    fun playPreviousSong() {
        mediaController?.let {
            if (it.currentPosition > 3000) {
                it.seekTo(0)
            } else if (it.hasPreviousMediaItem()) {
                it.seekToPreviousMediaItem()
            } else {
                it.seekTo(0)
            }
            syncServiceStateWithLiveData()
        }
    }
    fun seekTo(position: Int) { mediaController?.seekTo(position.toLong()) }
    fun setShuffleEnabled(enabled: Boolean) {
        _shuffleModeEnabled.value = enabled
        mediaController?.let {
            it.shuffleModeEnabled = enabled
        }
    }
    fun setRepeatState(state: PlaybackService.RepeatState) {
        _repeatMode.value = state
        mediaController?.let {
            it.repeatMode = when(state) {
                PlaybackService.RepeatState.ONE -> Player.REPEAT_MODE_ONE
                PlaybackService.RepeatState.ALL -> Player.REPEAT_MODE_ALL
                else -> Player.REPEAT_MODE_OFF
            }
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        mediaController?.let {
            val safeSpeed = PlaybackTuning.sanitizeSpeed(speed)
            val pitch = PlaybackTuning.sanitizePitch(MyusiqPrefs.playbackPitch(getApplication()))
            it.setPlaybackParameters(PlaybackParameters(safeSpeed, pitch))
            _playbackSpeed.value = safeSpeed
        }
    }

    fun fastForward(ms: Int) {
        mediaController?.let {
            val newPos = (it.currentPosition + ms).coerceAtMost(it.duration)
            it.seekTo(newPos)
        }
    }

    fun fastRewind(ms: Int) {
        mediaController?.let {
            val newPos = (it.currentPosition - ms).coerceAtLeast(0)
            it.seekTo(newPos)
        }
    }

    fun playMoreLikeThis(song: Song) {
        viewModelScope.launch(Dispatchers.Default) {
            val candidates = originalTrackList.filter { it.id != song.id }
            if (candidates.isEmpty()) {
                withContext(Dispatchers.Main) {
                    playSong(listOf(song), 0, true)
                    expandPlayer()
                }
                return@launch
            }

            val songDir = song.path.substringBeforeLast('/', "")

            fun calculateSimilarityScore(candidate: Song): Int {
                var score = 1

                if (song.genre.isNotBlank() && candidate.genre.isNotBlank()) {
                    if (song.genre.equals(candidate.genre, ignoreCase = true)) {
                        score += 10
                    } else if (song.genre.contains(candidate.genre, ignoreCase = true) || candidate.genre.contains(song.genre, ignoreCase = true)) {
                        score += 6
                    }
                }

                if (song.artist.isNotBlank() && candidate.artist.equals(song.artist, ignoreCase = true)) {
                    score += 8
                }
                if (song.album.isNotBlank() && candidate.album.equals(song.album, ignoreCase = true)) {
                    score += 5
                }

                val candidateDir = candidate.path.substringBeforeLast('/', "")
                if (songDir.isNotEmpty() && songDir == candidateDir) {
                    score += 4
                }

                val durationDiff = kotlin.math.abs(song.duration - candidate.duration)
                if (durationDiff <= 45000) {
                    score += 3
                }

                return score
            }

            val scoredCandidates = candidates.map { candidate -> candidate to calculateSimilarityScore(candidate) }
                .sortedByDescending { it.second }

            val topMatches = scoredCandidates.take(30).map { it.first }.shuffled()

            withContext(Dispatchers.Main) {
                playSong(listOf(song) + topMatches, 0, true)
                expandPlayer()
            }
        }
    }

    fun startSleepTimer(min: Int) {
        cancelSleepTimer() // Cancel any existing timer before starting a new one

        // If starting a countdown timer, disable "Stop after current track" to avoid confusion
        if (_stopAfterCurrentTrack.value) {
            disableStopAfterCurrentTrack()
        }

        _isSleepTimerActive.value = true
        _sleepTimerMinutes.value = min
        _sleepTimerTimeLeft.value = com.music.myusiq.service.SleepTimerState.display(min * 60)
        mediaController?.sendCustomCommand(
            SessionCommand("START_SLEEP_TIMER", Bundle.EMPTY),
            Bundle().apply { putInt("MINUTES", min) },
        )
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        _isSleepTimerActive.value = false
        _sleepTimerMinutes.value = 0
        _sleepTimerTimeLeft.value = ""
        _sleepEndMode.value = SleepEndMode.OFF
        _stopAfterCurrentTrack.value = false
        mediaController?.sendCustomCommand(SessionCommand("CANCEL_SLEEP_TIMER", Bundle.EMPTY), Bundle.EMPTY)
        mediaController?.sendCustomCommand(SessionCommand("CANCEL_SLEEP_FADE", Bundle.EMPTY), Bundle.EMPTY)
        val bundle = Bundle().apply { putString("MODE", SleepTimerPolicy.modeName(SleepEndMode.OFF)) }
        mediaController?.sendCustomCommand(SessionCommand("SET_SLEEP_END_MODE", Bundle.EMPTY), bundle)
    }

    private fun disableStopAfterCurrentTrack() {
        mediaController?.let { controller ->
            val bundle = Bundle().apply { putBoolean("ENABLED", false) }
            controller.sendCustomCommand(SessionCommand("SET_STOP_AFTER_CURRENT", Bundle.EMPTY), bundle)
            _stopAfterCurrentTrack.value = false
        }
    }

    // ---------------------------------------------------- focus/session playlists

    /** Playlists that can be started as a focus session. */
    suspend fun getFocusPlaylistChoices(): List<Pair<Long, String>> =
        runCatching { musicRepository.getAllPlaylists().first().map { it.id to it.name } }
            .getOrDefault(emptyList())

    /** Ordered songs of one playlist, matched to the loaded library. */
    suspend fun getFocusPlaylistSongs(playlistId: Long): List<Song> {
        val tracks = runCatching { musicRepository.getOrderedPlaylistTracks(playlistId).first() }
            .getOrDefault(emptyList())
        val library = if (originalTrackList.isNotEmpty()) originalTrackList else musicRepository.getSongs(false)
        val byId = library.associateBy { it.id.toString() }
        return tracks.mapNotNull { byId[it.id] }
    }

    /**
     * Starts a local work/break session on [playlistId] (or the current queue
     * when null). Playback pauses during each break and resumes for the next
     * work block; nothing leaves the phone.
     */
    fun startFocusSession(
        playlistId: Long?,
        workMinutes: Int = 25,
        breakMinutes: Int = 5,
        rounds: Int = 4,
    ) {
        focusSessionJob?.cancel()
        _focusSessionActive.value = true
        focusSessionJob = viewModelScope.launch {
            var completedNaturally = false
            try {
                if (playlistId != null) {
                    val songs = getFocusPlaylistSongs(playlistId)
                    if (songs.isNotEmpty()) playSong(songs, 0, true)
                }
                val totalRounds = FocusSessionSchedule.safeRounds(rounds)
                val start = android.os.SystemClock.elapsedRealtime()
                var lastPhase: FocusPhase? = null
                while (isActive) {
                    val elapsed = android.os.SystemClock.elapsedRealtime() - start
                    val state = FocusSessionSchedule.phaseAt(elapsed, workMinutes, breakMinutes, totalRounds)
                    if (state == null) {
                        completedNaturally = true
                        break
                    }
                    val app = getApplication<Application>()
                    _focusSessionLabel.value = if (state.phase == FocusPhase.WORK) {
                        app.getString(R.string.focus_session_work, state.round, state.rounds)
                    } else {
                        app.getString(R.string.focus_session_break, state.round, state.rounds)
                    }
                    _focusSessionTimeLeft.value = formatFocusRemaining(state.remainingMs)
                    if (state.phase != lastPhase) {
                        if (state.phase == FocusPhase.BREAK) {
                            mediaController?.pause()
                        } else if (lastPhase == FocusPhase.BREAK) {
                            mediaController?.play()
                        }
                        lastPhase = state.phase
                    }
                    delay(1000)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // stopFocusSession() cancelled us; state is cleared there.
                throw e
            } finally {
                if (completedNaturally) {
                    mediaController?.let { if (it.isPlaying) it.pause() }
                    _focusSessionActive.value = false
                    _focusSessionLabel.value = ""
                    _focusSessionTimeLeft.value = ""
                }
            }
        }
    }

    fun stopFocusSession() {
        focusSessionJob?.cancel()
        focusSessionJob = null
        _focusSessionActive.value = false
        _focusSessionLabel.value = ""
        _focusSessionTimeLeft.value = ""
        mediaController?.let { if (it.isPlaying) it.pause() }
    }

    private fun formatFocusRemaining(ms: Long): String {
        val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%02d:%02d", totalSeconds / 60L, totalSeconds % 60L)
    }

    fun loadFolders(force: Boolean = false) { viewModelScope.launch(Dispatchers.IO) { loadFoldersInternal(force) } }
    private suspend fun loadFoldersInternal(force: Boolean = false, deep: Boolean = false) {
        if (!force && _allFolderItems.value.isNotEmpty()) return
        val items = musicRepository.getFolderItems(deep)
        _allFolderItems.value = items
        refreshLibraryDisplay()
    }

    fun loadSongs(force: Boolean = false) { viewModelScope.launch(Dispatchers.IO) { loadSongsInternal(force) } }

    /**
     * [deep] adds the folder walk. Only the manual rescan asks for it; a plain
     * refresh reads MediaStore, so a big card does not slow every load.
     */
    private suspend fun loadSongsInternal(force: Boolean = false, deep: Boolean = false) {
        if (!force && isSongsLoaded && originalTrackList.isNotEmpty()) return
        _isLibraryLoading.value = true
        try {
            com.music.myusiq.utils.MetadataBackupUtils.restoreOverridesIfEmpty(getApplication(), musicRepository)
            val s = musicRepository.getSongs(
                com.music.myusiq.utils.MyusiqPrefs.isFilterShortAudioEnabled(getApplication()),
                deep = deep,
            )
            originalTrackList = s
            withContext(Dispatchers.Main) { 
                _songsLibrary.value = s
                sortTracks(currentSortOrder, currentSortDirection) 
            }
        } finally { 
            isSongsLoaded = true
            _isLibraryLoading.value = false
            loadFoldersInternal(force = true, deep = deep)
            startAutoMetadataImprovement()
            startBackgroundWaveformAnalysis()
        }
    }

    private var backgroundWaveformJob: Job? = null

    private fun startBackgroundWaveformAnalysis() {
        backgroundWaveformJob?.cancel()
        backgroundWaveformJob = viewModelScope.launch(Dispatchers.IO) {
            delay(2000)
            val tracksToAnalyze = originalTrackList.toList()
            if (tracksToAnalyze.isEmpty()) return@launch

            val libraryEntities = try {
                musicRepository.getAllLibraryTracksSync().associateBy { it.id }
            } catch (_: Exception) {
                emptyMap()
            }

            // Chips are blocked while the engine organizes this session
            _moodEngineReady.postValue(false)
            // Immediate tags/keywords pass so mood playlists exist right away;
            // they refresh with audio evidence as waveforms land below.
            Log.d("PlaybackViewModel", "waveform job: firing initial mood pass")
            autoClassifyMoodsLocalOnly()

            var processed = 0
            for (song in tracksToAnalyze) {
                if (!coroutineContext.isActive) break
                val entity = libraryEntities[song.id.toString()]
                val waveformUsable = entity?.waveformAmplitudes != null &&
                    !WaveformExtractor.isSaturated(entity.waveformAmplitudes) &&
                    !WaveformExtractor.isLegacyPeakEnvelope(entity.waveformAmplitudes) &&
                    !WaveformExtractor.isLowResolution(entity.waveformAmplitudes)
                if (entity?.waveformAmplitudes == null || entity.energyScore == -1 || !waveformUsable) {
                    try {
                        val waveform = WaveformExtractor.extractWaveform(getApplication(), song.path.toUri())
                        if (waveform != null) {
                            val energy = MusicEnergyAnalyzer.analyze(waveform)
                            val updatedEntity = (entity ?: TrackEntity(
                                id = song.id.toString(),
                                title = song.title,
                                artist = song.artist
                            )).copy(waveformAmplitudes = waveform, energyScore = energy)
                            musicRepository.upsertTrack(updatedEntity)
                        }
                    } catch (e: Exception) {
                        Log.d("PlaybackViewModel", "Background waveform extraction skipped: ${e.message}")
                    }
                    delay(100)
                    processed++
                    // Incremental mood refresh: as soon as every ~10 waveforms
                    // land, re-classify stale profiles so the mood playlists
                    // improve continuously instead of waiting for the whole
                    // waveform pass to finish.
                    if (processed % 10 == 0) autoClassifyMoodsLocalOnly()
                }
            }

            // Final pass once waveforms are complete, then the background
            // worker finishes the job with online genre enrichment + learning.
            autoClassifyMoodsLocalOnly()
            scheduleMoodClassification(enrichOnline = true)
        }
    }

    fun repairUnknownMetadata(context: Context, songs: List<Song>, onProgress: (Int, Int, String) -> Unit, onComplete: (Int) -> Unit) {
        metadataUpdateUseCase.repairUnknownMetadata(context, songs, onProgress, onComplete, metadataUpdateListener)
    }

    fun revertLastMetadataFix(context: Context, onComplete: (Int) -> Unit) {
        metadataUpdateUseCase.revertLastMetadataFix(context, metadataUpdateListener, onComplete)
    }

    suspend fun searchOnlineMetadata(query: String, cleanTitle: String = "", cleanArtist: String = ""): List<com.music.myusiq.utils.CloudMetadata> {
        return com.music.myusiq.utils.CloudMetadataResolver.searchMultiple(query, cleanTitle, cleanArtist)
    }

    private fun startAutoMetadataImprovement() {
        metadataUpdateUseCase.startAutoMetadataImprovement(metadataUpdateListener)
    }

    fun applyFilterAndSearch(q: String) { lastSearchQuery = q; refreshLibraryDisplay() }

    private fun refreshLibraryDisplay() {
        viewModelScope.launch(Dispatchers.Default) {
            val query = lastSearchQuery
            val fullList = currentSortedList ?: originalTrackList

            // A lyric hit list costs one database read, so it is only built
            // for a word of three or more characters. A title or artist match
            // never waits for it.
            val lyricPaths: Set<String> = if (query.trim().length >= LYRIC_SEARCH_MIN_CHARS) {
                try {
                    musicRepository.findPathsWithLyricText(SearchUseCase.escapeLikePattern(query.trim()))
                        .map { it.lowercase() }
                        .toSet()
                } catch (e: Exception) {
                    Log.w("PlaybackViewModel", "Lyric search failed", e)
                    emptySet()
                }
            } else {
                emptySet()
            }

            // A slower refresh for an older query must not overwrite a newer one.
            if (lastSearchQuery != query) return@launch
            _songsLibrary.value = fullList
            _displayedSongs.value = if (query.isBlank()) {
                fullList
            } else {
                searchUseCase.filterSongs(fullList, query, lyricPaths)
            }
            _uiFolderItems.value = if (query.isBlank()) {
                _allFolderItems.value
            } else {
                _allFolderItems.value.filter { it.folderName.contains(query, true) }
            }
        }
    }

    private companion object {
        /** Below this a lyric scan is not worth a database read. */
        const val LYRIC_SEARCH_MIN_CHARS = 3
    }

    private var currentSortedList: List<Song>? = null
    private var sortJob: Job? = null
    fun sortTracks(c: TrackSortOrder, d: SortDirection) {
        _trackSortOrder.value = c
        _trackSortDirection.value = d
        com.music.myusiq.utils.MyusiqPrefs.get(getApplication()).edit()
            .putString(com.music.myusiq.utils.MyusiqPrefs.KEY_TRACK_SORT_ORDER, c.name)
            .putString(com.music.myusiq.utils.MyusiqPrefs.KEY_TRACK_SORT_DIRECTION, d.name)
            .apply()

        sortJob?.cancel()
        sortJob = viewModelScope.launch(Dispatchers.Default) {
            val s = when (c) {
                TrackSortOrder.ALPHABETICAL -> originalTrackList.sortedBy { it.title.lowercase() }
                TrackSortOrder.ARTIST -> originalTrackList.sortedBy { it.artist.lowercase() }
                TrackSortOrder.ALBUM -> originalTrackList.sortedBy { it.album.lowercase() }
                TrackSortOrder.LAST_ADDED -> originalTrackList.sortedBy { it.dateAdded }
                TrackSortOrder.SIZE -> originalTrackList.sortedBy { it.size }
                TrackSortOrder.YEAR_NEWEST -> sortByYear(newestFirst = true)
                TrackSortOrder.YEAR_OLDEST -> sortByYear(newestFirst = false)
                TrackSortOrder.GENRE -> sortByGenre(descending = d == SortDirection.DESCENDING)
                TrackSortOrder.MOST_POPULAR -> sortByPlayCount(
                    musicRepository.getAllPlayCounts().associate { it.songId to it.playCount },
                    newestFirst = d == SortDirection.DESCENDING,
                )
                TrackSortOrder.RECENTLY_PLAYED -> sortByLastPlayed(
                    musicRepository.getLastPlayedTimestamps().associate { it.songId to it.lastPlayed },
                    newestFirst = d == SortDirection.DESCENDING,
                )
            }
            // Year and genre already applied the direction, and reversing them
            // would put the songs with no year or no genre first.
            // These four already applied the direction, and reversing them
            // would put the songs that were never played first.
            val directional = c == TrackSortOrder.YEAR_NEWEST ||
                c == TrackSortOrder.YEAR_OLDEST || c == TrackSortOrder.GENRE ||
                c == TrackSortOrder.MOST_POPULAR || c == TrackSortOrder.RECENTLY_PLAYED
            currentSortedList = if (!directional && d == SortDirection.DESCENDING) s.reversed() else s
            refreshLibraryDisplay()
        }
    }

    /** Real years first (newest or oldest), songs with no year last, then by title. */
    private fun sortByYear(newestFirst: Boolean): List<Song> {
        val known = originalTrackList.filter { com.music.myusiq.utils.YearParser.parse(it.year) != null }
        val unknown = originalTrackList.filter { com.music.myusiq.utils.YearParser.parse(it.year) == null }
            .sortedBy { it.title.lowercase() }
        val comparator = compareBy<Song> { com.music.myusiq.utils.YearParser.parse(it.year) ?: 0 }
            .thenBy { it.title.lowercase() }
        return (if (newestFirst) known.sortedWith(comparator.reversed()) else known.sortedWith(comparator)) + unknown
    }

    /** Genre A to Z (or Z to A), songs with no genre last, then by title. */
    private fun sortByGenre(descending: Boolean): List<Song> {
        val known = originalTrackList.filter { it.genre.isNotBlank() }
        val unknown = originalTrackList.filter { it.genre.isBlank() }.sortedBy { it.title.lowercase() }
        val comparator = compareBy<Song> { it.genre.lowercase() }.thenBy { it.title.lowercase() }
        return (if (descending) known.sortedWith(comparator.reversed()) else known.sortedWith(comparator)) + unknown
    }

    /**
     * Most played first, then the songs that were never played by title.
     *
     * A song with no plays is "unknown", the same way a song with no year is:
     * the arrow must not move it to the top of a most-played list.
     */
    private fun sortByPlayCount(counts: Map<String, Int>, newestFirst: Boolean): List<Song> {
        fun plays(song: Song) = counts[song.id.toString()] ?: 0
        val played = originalTrackList.filter { plays(it) > 0 }
        val unplayed = originalTrackList.filter { plays(it) == 0 }.sortedBy { it.title.lowercase() }
        val comparator = compareBy<Song> { plays(it) }.thenBy { it.title.lowercase() }
        return (if (newestFirst) played.sortedWith(comparator.reversed()) else played.sortedWith(comparator)) + unplayed
    }

    /** Most recently played first, then the songs that were never played. */
    private fun sortByLastPlayed(timestamps: Map<String, Long>, newestFirst: Boolean): List<Song> {
        fun lastPlayed(song: Song) = timestamps[song.id.toString()] ?: 0L
        val played = originalTrackList.filter { lastPlayed(it) > 0L }
        val unplayed = originalTrackList.filter { lastPlayed(it) <= 0L }.sortedBy { it.title.lowercase() }
        val comparator = compareBy<Song> { lastPlayed(it) }.thenBy { it.title.lowercase() }
        return (if (newestFirst) played.sortedWith(comparator.reversed()) else played.sortedWith(comparator)) + unplayed
    }

    fun sortAlbums(c: AlbumSortOrder, d: SortDirection) {
        _albumSortOrder.value = c
        _albumSortDirection.value = d
        com.music.myusiq.utils.MyusiqPrefs.get(getApplication()).edit()
            .putString(com.music.myusiq.utils.MyusiqPrefs.KEY_ALBUM_SORT_ORDER, c.name)
            .putString(com.music.myusiq.utils.MyusiqPrefs.KEY_ALBUM_SORT_DIRECTION, d.name)
            .apply()
    }

    fun toggleFolderBlacklist(path: String, white: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { 
            musicRepository.toggleFolderBlacklist(path, white)
            
            // Sync with allowed list if a whitelist is active
            val allowed = musicRepository.getAllowedFolderUris()
            if (white) {
                // If user included this folder, ensure it's in the allowed list
                if (!musicRepository.isPathInAllowedFolders(path, allowed)) {
                    musicRepository.addAllowedFolderUri(path)
                }
            }
            
            isSongsLoaded = false
            loadSongsInternal(force = true) 
        }
    }

    suspend fun downloadImageToCache(context: Context, imageUrl: String): Uri? = metadataUpdateUseCase.downloadImageToCache(context, imageUrl)

    fun refreshAudioSettings() {
        mediaController?.sendCustomCommand(
            SessionCommand(PlaybackSessionCommands.ACTION_REFRESH_SETTINGS, Bundle.EMPTY),
            Bundle.EMPTY,
        )
    }

    fun setReverbPreset(preset: Int) {
        mediaController?.let { controller ->
            val bundle = Bundle().apply { putInt("PRESET", preset) }
            controller.sendCustomCommand(SessionCommand("SET_REVERB", Bundle.EMPTY), bundle)
        }
    }
    private val _settingsChangedSignal = MutableStateFlow(0L)
    val settingsChangedSignal = _settingsChangedSignal.asStateFlow()

    fun notifySettingsChanged() {
        _settingsChangedSignal.value = System.currentTimeMillis()
        refreshAudioSettings()
    }

    suspend fun getMorningMix(): List<Song> = smartPlaylistUseCase.getMorningMix(originalTrackList)

    suspend fun getEveningMix(): List<Song> = smartPlaylistUseCase.getEveningMix(originalTrackList)

    suspend fun getTopArtistsMix(): List<Song> = smartPlaylistUseCase.getTopArtistsMix(originalTrackList)

    suspend fun getForgottenFavorites(): List<Song> = smartPlaylistUseCase.getForgottenFavorites(originalTrackList)

    suspend fun getDiscoverMix(): List<Song> = smartPlaylistUseCase.getDiscoverMix(originalTrackList)

    suspend fun getGenreMix(genre: String): List<Song> = smartPlaylistUseCase.getGenreMix(originalTrackList, genre)

    /**
     * Mood mixes: preferred path is the Mood Engine's learned/classified
     * ranking; falls back to the original keyword heuristics when the
     * library has not been analyzed yet.
     */
    /** Arms Auto-DJ for a mood playlist (call AFTER the playback request). */
    fun setAutoDjMood(mood: String?) = moodAutoDj.arm(mood)

    fun isActiveAutoDj(): Boolean = moodAutoDj.activeMood != null

    suspend fun getMoodMix(mood: String, limit: Int = 40): List<Song> {
        val engineMix = try {
            moodEngine.getMoodMix(originalTrackList, mood, limit)
        } catch (_: Exception) {
            null
        }
        if (!engineMix.isNullOrEmpty()) return engineMix
        return smartPlaylistUseCase.getMoodMix(originalTrackList, mood, limit)
    }

    /** Manual mood override: persists a USER-sourced profile for the track. */
    suspend fun setTrackMood(songId: Long, mood: String) =
        moodEngine.setMoodOverride(songId.toString(), mood)

    /** Removes a manual mood override and restores engine classification. */
    suspend fun clearTrackMood(songId: Long) =
        moodEngine.clearMoodOverride(songId.toString())

    /** Current mood profile for a track (null until classified). */
    suspend fun getTrackMood(songId: Long) =
        moodEngine.getMoodProfile(songId.toString())

    /** True once a mood classification pass has completed this session. */
    private val _moodEngineReady = androidx.lifecycle.MutableLiveData(false)
    val moodEngineReady: androidx.lifecycle.LiveData<Boolean> = _moodEngineReady

    fun isMoodEngineReady(): Boolean = _moodEngineReady.value == true

    /** Runs a local-only classification pass (no network) in the background. */
    private var moodClassifyJob: kotlinx.coroutines.Job? = null
    private fun autoClassifyMoodsLocalOnly() {
        // Single-flight: skip if a pass is already running
        if (moodClassifyJob?.isActive == true) return
        moodClassifyJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                moodEngine.organize(originalTrackList.toList(), enrichOnline = false, onlineLimit = 0)
                // First completed pass unblocks the mood chips
                _moodEngineReady.postValue(true)
            } catch (e: Exception) {
                // Mood classification must never break library loading
                Log.e("PlaybackViewModel", "mood classify failed", e)
                _moodEngineReady.postValue(true)
            }
        }
    }

    /**
     * Auto-Organize is a background process, not a button: after every
     * library/waveform pass the Mood Engine runs through WorkManager with
     * capped online genre enrichment and playlist learning. Re-runs are
     * cheap because trusted profiles are skipped.
     */
    private fun scheduleMoodClassification(enrichOnline: Boolean) {
        try {
            val constraints = androidx.work.Constraints.Builder()
                // Genre enrichment hits the network and the classification
                // pass is CPU-heavy: only run unplugged-safe and on Wi-Fi.
                .setRequiredNetworkType(
                    if (enrichOnline) androidx.work.NetworkType.UNMETERED
                    else androidx.work.NetworkType.NOT_REQUIRED
                )
                .setRequiresBatteryNotLow(true)
                .build()
            val request = androidx.work.OneTimeWorkRequestBuilder<com.music.myusiq.service.MoodClassificationWorker>()
                .setInputData(
                    androidx.work.workDataOf(
                        com.music.myusiq.service.MoodClassificationWorker.KEY_ENRICH_ONLINE to enrichOnline,
                        com.music.myusiq.service.MoodClassificationWorker.KEY_ONLINE_LIMIT to 25,
                    )
                )
                .setConstraints(constraints)
                .build()
            androidx.work.WorkManager.getInstance(getApplication()).enqueueUniqueWork(
                "mood_classification",
                androidx.work.ExistingWorkPolicy.REPLACE,
                request,
            )
        } catch (_: Exception) {
            // WorkManager unavailable: silent background pass already ran
        }
    }

    /** Ranked tracks similar to a playlist's learned profile. */
    suspend fun suggestTracksForPlaylist(playlistId: Long, existingTrackIds: Set<String>): List<Song> {
        return try {
            moodEngine.suggestTracksForPlaylist(playlistId, originalTrackList.toList(), existingTrackIds)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun requestBulkMetadataUpdate(context: Context, updates: List<PendingTrackEdit>) {
        _bulkFixedEdits.value = emptyMap()
        _bulkFixReport.value = null
        metadataUpdateUseCase.requestBulkMetadataUpdate(context, updates, metadataUpdateListener) { intent ->
            _pendingWriteIntent.value = intent
            pendingBulkTrackEditData = updates
        }
    }

    fun cancelBulkUpdate() {
        metadataUpdateUseCase.cancelBulkUpdate()
    }

    fun setAsRingtone(context: Context, song: Song) {
        metadataUpdateUseCase.setAsRingtone(context, song)
    }

    fun executePendingWrite(context: Context) {
        val trimmerRetry = pendingTrimmerRetry
        if (trimmerRetry != null) {
            pendingTrimmerRetry = null
            consumePendingWriteIntent()
            trimmerRetry()
            return
        }
        val revertSnapshots = pendingRevertSnapshots
        if (revertSnapshots != null) {
            val onComplete = pendingRevertOnComplete
            pendingRevertSnapshots = null
            pendingRevertOnComplete = null
            consumePendingWriteIntent()
            metadataUpdateUseCase.executePendingRevert(context, revertSnapshots, metadataUpdateListener) { count ->
                onComplete?.invoke(count)
            }
            return
        }
        metadataUpdateUseCase.executePendingWrite(context, pendingTrackEditData, pendingBulkTrackEditData, metadataUpdateListener) {
            consumePendingWriteIntent()
        }
    }

    fun consumePendingWriteIntent() {
        _pendingWriteIntent.value = null
        pendingTrackEditData = null
        pendingBulkTrackEditData = null
        pendingTrimmerRetry = null
        pendingRevertSnapshots = null
        pendingRevertOnComplete = null
    }

    /** Resumes the main player after the trimmer paused it on entry. */
    fun resumePlayback() {
        mediaController?.play()
        syncServiceStateWithLiveData()
    }

    override fun onCleared() {
        isCleared = true
        controllerRetryJob?.cancel()
        playMappingJob?.cancel()
        restoreJob?.cancel()

        // 1. Release Media3 Controller
        controllerFuture?.let { future ->
            MediaController.releaseFuture(future)
        }
        controllerFuture = null
        mediaController?.let { controller ->
            runCatching { controller.removeListener(playerListener) }
            runCatching { controller.release() }
        }
        mediaController = null
        
        // 2. Unregister Receivers/Callbacks
        try {
            audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        } catch (e: Exception) {
            Log.e("PlaybackViewModel", "Error unregistering audio callback", e)
        }
        
        // 3. Unregister ContentObserver
        try {
            mediaStoreObserver?.let { 
                getApplication<Application>().contentResolver.unregisterContentObserver(it)
            }
        } catch (e: Exception) {
            Log.e("PlaybackViewModel", "Error unregistering observer", e)
        }
        
        // 4. Cancel Jobs. The sleep timer is not cancelled here on purpose:
        // it belongs to the playback service and must survive this screen.
        progressJob?.cancel()
        focusSessionJob?.cancel()
        
        // The equalizer and the FFT engine belong to PlaybackService now:
        // they must survive a closed screen, and they are released in
        // PlaybackService.onDestroy().
    }
}

/**
 * H7: bounded exponential backoff for reconnecting the MediaController after
 * a failed connection or a disconnect. Pure Kotlin so a JVM test covers it.
 */
internal object ControllerRetryPolicy {
    const val BASE_DELAY_MS = 500L
    const val MAX_DELAY_MS = 8_000L
    const val MAX_ATTEMPTS = 5

    /** attempt is the number of failed connections so far (0-based). */
    fun shouldRetry(attempt: Int): Boolean = attempt in 0 until MAX_ATTEMPTS

    fun delayMs(attempt: Int): Long {
        val safe = attempt.coerceIn(0, 4)
        return (BASE_DELAY_MS shl safe).coerceAtMost(MAX_DELAY_MS)
    }
}
