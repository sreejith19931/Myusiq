@file:Suppress("DEPRECATION", "NewApi")

package com.music.myusiq.service

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.widget.Toast
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.PlaybackParams
import android.media.audiofx.PresetReverb
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import android.os.Binder
import android.os.Looper
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.provider.MediaStore
import com.music.myusiq.utils.AppLog as Log
import java.util.concurrent.Executor
import androidx.annotation.OptIn
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastState
import com.google.android.gms.cast.framework.CastStateListener
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import androidx.core.net.toUri
import androidx.media3.common.AuxEffectInfo
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.music.myusiq.MainApplication
import com.music.myusiq.audio.BalanceMonoStore
import com.music.myusiq.audio.PlaybackAudioChain
import com.music.myusiq.audio.PlaybackTuning
import com.music.myusiq.ui.MainActivity
import com.music.myusiq.R
import com.music.myusiq.DatabaseProvider
import com.music.myusiq.data.MusicRepository
import com.music.myusiq.data.platform.AndroidMusicScanner
import com.music.myusiq.domain.models.*
import com.music.myusiq.domain.usecase.SmartPlaylistEvaluator
import com.music.myusiq.data.dao.SongHistoryDao
import com.music.myusiq.utils.*
import kotlinx.coroutines.Job

@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    companion object {
        const val ACTION_WEAR_COMMAND = "com.music.myusiq.ACTION_WEAR_COMMAND"
        const val EXTRA_WEAR_COMMAND_PATH = "wear_command_path"
        const val EXTRA_WEAR_COMMAND_PAYLOAD = "wear_command_payload"

        private var activeInstance: WeakReference<PlaybackService>? = null

        /** Short messages about playback: a skipped track, the queue end. */
        private const val CHANNEL_PLAYBACK_STATUS = "playback_status"
        private const val STATUS_NOTIFICATION_ID = 1002
        /** M27: rewrite the saved widget snapshot at most this often while only the position moves. */
        private const val WIDGET_SNAPSHOT_RESAVE_MS = 15_000L

        /** Controller package Android Auto uses when it projects to the car. */
        private const val CAR_PROJECTION_CONTROLLER_PACKAGE = "com.google.android.projection.gearhead"

        fun getInstance(): PlaybackService? = activeInstance?.get()
    }

    enum class RepeatState { OFF, ALL, ONE }

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var persistence: PlaybackPersistence
    private lateinit var songHistoryDao: SongHistoryDao
    private lateinit var musicRepository: MusicRepository
    private lateinit var audioManager: AudioManager
    private var presetReverb: PresetReverb? = null

    lateinit var playerA: ExoPlayer
        private set
    lateinit var playerB: ExoPlayer
        private set
    
    private var activePlayerReference: WeakReference<ExoPlayer>? = null
    
    val exoPlayer: ExoPlayer
        get() = activePlayerReference?.get() ?: playerA
        
    private val inactivePlayer: ExoPlayer
        get() = if (exoPlayer === playerA) playerB else playerA

    internal var mediaSession: MediaLibrarySession? = null

    // Cast support: while a Cast session is connected the media session is
    // backed by CastPlayer and playback happens on the remote device; the
    // local dual-player crossfade machinery is untouched and dormant.
    private val castDelegate by lazy {
        CastDelegate(
            applicationContext,
            serviceScope,
            engineProvider = { exoPlayer },
            sessionPlayerSetter = { player -> mediaSession?.player = player },
        )
    }

    private val wearSync by lazy {
        WearSyncDelegate(applicationContext, serviceScope, object : WearSyncDelegate.Bridge {
            override fun player(): Player = sessionPlayer()
            override fun playOrPause() {
                val player = sessionPlayer()
                if (player.isPlaying || player.playWhenReady) {
                    player.pause()
                } else if (requestAudioFocus()) {
                    player.play()
                }
            }
            override fun next() {
                val player = sessionPlayer()
                if (requestAudioFocus()) {
                    player.seekToNext()
                    if (!player.isPlaying) player.play()
                }
            }
            override fun prev() {
                val player = sessionPlayer()
                if (requestAudioFocus()) {
                    player.seekToPrevious()
                    if (!player.isPlaying) player.play()
                }
            }
            override fun playIndex(index: Int) {
                val player = sessionPlayer()
                if (index >= 0 && index < player.mediaItemCount && requestAudioFocus()) {
                    player.seekToDefaultPosition(index)
                    player.play()
                }
            }
            override fun setSleepTimer(minutes: Int) {
                if (minutes <= 0) cancelServiceSleepTimer() else startServiceSleepTimer(minutes)
            }
            override fun setSleepEndMode(mode: String) {
                applySleepEndMode(SleepTimerPolicy.parseEndMode(mode))
            }
            override fun cancelSleep() {
                cancelServiceSleepTimer()
                applySleepEndMode(SleepEndMode.OFF)
            }
        })
    }
    
    var isUpdatingMetadataInPlace = false
    private var lastBluetoothConnectionTime: Long = 0L
    private var consecutiveErrorCount = 0
    private var audioRetryUsedForItem = false
    private var audioSinkRetriesUsed = 0
    private var audioRouteOrFocusChangedAtMs = 0L
    private var stablePlaybackJob: Job? = null
    private var lastHistoryPrune = 0L

    /** The delayed stop after the last track of the queue. */
    private var endOfQueueJob: Job? = null

    /**
     * The sleep timer belongs to the service, not to a screen: swiping the app
     * away must not cancel it. It is cancelled on destroy and on a stop.
     */
    private val sleepTimer by lazy {
        SleepTimer(
            scope = serviceScope,
            onFade = { startSleepFade() },
            onFinish = {
                sessionPlayer().pause()
                cleanupSleepFade()
                abandonAudioFocus()
                postStatusNotification(
                    getString(R.string.playback_message_stopped_title),
                    getString(R.string.sleep_timer_finished),
                )
            },
        )
    }
    
    var stopAfterCurrentTrack: Boolean = false
    /** Sleep timer v2 end mode (off / end of track / end of queue or album). */
    private var sleepEndMode: SleepEndMode = SleepEndMode.OFF
    /** Set when the pre-stop fade has started; the next auto transition stops. */
    private var sleepStopAtNextTransition = false
    private var serviceSleepJob: Job? = null
    private var mediaNotificationProvider: MediaCardNotificationProvider? = null
    /** M27: widget snapshot save / Wear sync throttling. */
    private var lastWidgetSnapshotSignature: String? = null
    private var lastWidgetSnapshotSavedAt: Long = 0L
    private var lastWearSyncAtMs: Long = 0L
    private var isFadingForSleep = false
    private var isFadingForStopAfterTrack = false
    // Set while the gapless-fallback tail pre-fade is running (see the
    // playback monitor): the outgoing track fades to silence so the next
    // item — which starts on the SAME player via ExoPlayer's own gapless
    // transition — never renders its first frames at full volume before the
    // async fade-in listener dispatch lands.
    private var isFadingOutForGapless = false

    var currentRepeatState: RepeatState
        get() = when (sessionPlayer().repeatMode) {
            Player.REPEAT_MODE_ONE -> RepeatState.ONE
            Player.REPEAT_MODE_ALL -> RepeatState.ALL
            else -> RepeatState.OFF
        }
        set(value) {
            val mode = when (value) {
                RepeatState.ONE -> Player.REPEAT_MODE_ONE
                RepeatState.ALL -> Player.REPEAT_MODE_ALL
                else -> Player.REPEAT_MODE_OFF
            }
            sessionPlayer().repeatMode = mode
            playerA.repeatMode = mode
            playerB.repeatMode = mode
            updateWidgets()
        }

    private var volumeAnimatorA: ValueAnimator? = null
    private var volumeAnimatorB: ValueAnimator? = null
    private var crossfadeAnimator: ValueAnimator? = null

    private var audioFocusRequest: AudioFocusRequest? = null
    private var duckingFactor = 1.0f
    // Per-player ReplayGain factors: during a crossfade the outgoing and
    // incoming tracks have different normalization gains, so a single shared
    // value is wrong — it made the outgoing track jump to unity when the
    // crossfade animator took over, and dropped normalization for the
    // incoming track entirely.
    private var replayGainA = 1.0f
    private var replayGainB = 1.0f

    private fun replayGainOf(player: ExoPlayer): Float =
        if (player === playerA) replayGainA else replayGainB

    private fun setReplayGain(player: ExoPlayer, factor: Float) {
        if (player === playerA) replayGainA = factor else replayGainB = factor
    }
    /**
     * True while the current pause was caused by a short audio-focus loss, so
     * the music comes back when the interruption ends. A pause the user made
     * himself clears it, and then a gain does not start the music again.
     */
    private var pausedForFocusLoss = false
    private var lastMediaCommandTime = 0L
    /** True while this service holds an audio-focus request. */
    private var hasAudioFocus = false
    /** True while a delayed focus request is waiting for the gain callback. */
    private var pendingAudioFocus = false
    /** When the Android Auto media controller last left; 0 until it leaves. */
    private var carProjectionExitAtMs = 0L
    /** When the last permanent focus loss was delivered. */
    private var lastPermanentLossAtMs = 0L
    /** Saved position when that permanent loss paused playback. */
    private var lastPermanentLossPositionMs = 0L
    /** True after a permanent loss paused active playback and the car may still leave. */
    private var permanentLossPausedPlayback = false
    /** One delayed focus request after Android Auto leaves the car screen. */
    private var carExitFocusRetryJob: Job? = null
    /** Position restored from the last session, applied once the player is ready. */
    private var pendingStartPositionMs = 0L
    private var positionSaveJob: Job? = null

    /** The player the user is hearing: the Cast player while casting, else the local one. */
    private fun sessionPlayer(): Player = mediaSession?.player ?: exoPlayer

    /**
     * Audio focus, in one place.
     *
     * A short interruption (a message tone, a navigation instruction) makes the
     * music quieter without stopping it. A call or a spoken instruction that
     * asks for the whole output pauses the music. When the interruption ends,
     * the music resumes only if Myusiq paused it for that reason and the user
     * did not pause it himself in the meantime. The decision itself lives in
     * [AudioFocusPolicy] and has unit tests; this block only applies it, and it
     * acts on the session player so a Cast session pauses too.
     */
    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        val change = when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> FocusChange.GAIN
            AudioManager.AUDIOFOCUS_LOSS -> FocusChange.LOSS
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> FocusChange.LOSS_TRANSIENT
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> FocusChange.LOSS_TRANSIENT_CAN_DUCK
            else -> null
        } ?: return@OnAudioFocusChangeListener

        val now = SystemClock.elapsedRealtime()
        audioRouteOrFocusChangedAtMs = now
        val player = sessionPlayer()
        val wasPlaying = player.isPlaying
        val wasInterrupted = pausedForFocusLoss
        val carExit = change == FocusChange.LOSS &&
            AudioFocusPolicy.isRecentCarExit(now, carProjectionExitAtMs)

        // The decision lives in AudioFocusPolicy and is unit tested, so the car
        // can no longer stop the music with a duck request or lose the resume
        // when navigation speaks twice in a row.
        val outcome = AudioFocusPolicy.decide(
            change = change,
            interrupted = wasInterrupted,
            isPlaying = wasPlaying,
            lossSource = if (carExit) FocusLossSource.CAR_EXIT else FocusLossSource.OTHER_APP,
        )

        if (change == FocusChange.LOSS) {
            lastPermanentLossAtMs = now
            lastPermanentLossPositionMs = player.currentPosition.coerceAtLeast(0L)
        } else {
            permanentLossPausedPlayback = false
        }

        if (outcome.clearDuck) {
            duckingFactor = 1.0f
            updateAllPlayersVolume()
        }
        if (outcome.duck) {
            duckingFactor = if (MyusiqPrefs.isDuckingEnabled(applicationContext)) 0.2f else 1.0f
            updateAllPlayersVolume()
        }
        if (outcome.pause) {
            // Act on the session player so a cast session pauses too.
            player.pause()
            hasAudioFocus = false
            if (change == FocusChange.LOSS) {
                // If Android Auto leaves just after this loss, the controller
                // disconnect handler starts the retry instead.
                permanentLossPausedPlayback = !carExit && (wasPlaying || wasInterrupted)
            }
        }
        if (outcome.resume) {
            if (player.mediaItemCount > 0) {
                // The gain means focus is ours again; no new request is needed.
                hasAudioFocus = true
                pendingAudioFocus = false
                player.play()
            }
        }
        pausedForFocusLoss = outcome.resumeAfterwards
        outcome.retryFocusAfterMs?.let {
            scheduleCarExitFocusRetry(lastPermanentLossPositionMs)
        }
    }

    /**
     * After Android Auto leaves mid-track, the system sends a permanent focus
     * loss. Ask for focus once after a short delay and resume at the saved
     * position only if it is granted. A manual pause and a pause from another
     * app never get here.
     */
    private fun scheduleCarExitFocusRetry(resumePositionMs: Long) {
        carExitFocusRetryJob?.cancel()
        permanentLossPausedPlayback = false
        carExitFocusRetryJob = serviceScope.launch {
            delay(AudioFocusPolicy.CAR_EXIT_FOCUS_RETRY_MS)
            val player = sessionPlayer()
            if (hasAudioFocus || player.isPlaying || !pausedForFocusLoss) return@launch
            if (player.mediaItemCount == 0) return@launch
            if (resumePositionMs >= 0L) player.seekTo(resumePositionMs)
            val granted = requestAudioFocus()
            if (granted) {
                pausedForFocusLoss = false
                player.play()
                Log.d("PlaybackService", "Car exit: focus granted; resumed at ${player.currentPosition} ms")
            } else if (!pendingAudioFocus) {
                pausedForFocusLoss = false
                Log.d("PlaybackService", "Car exit: focus not granted; staying paused")
            }
        }
    }

    /** Cancels a pending car-exit retry after a manual play or pause. */
    private fun cancelCarExitFocusRetry() {
        carExitFocusRetryJob?.cancel()
        carExitFocusRetryJob = null
        permanentLossPausedPlayback = false
    }

    /**
     * Called when the Android Auto media controller disconnects. If a
     * permanent focus loss paused playback just before the disconnect, start
     * the same retry as for a loss that arrives after the disconnect.
     */
    private fun handleCarProjectionDisconnected() {
        val now = SystemClock.elapsedRealtime()
        carProjectionExitAtMs = now
        val lossWasRecent = lastPermanentLossAtMs > 0L &&
            now >= lastPermanentLossAtMs &&
            now - lastPermanentLossAtMs <= AudioFocusPolicy.CAR_EXIT_WINDOW_MS
        val pausedByLoss = permanentLossPausedPlayback
        permanentLossPausedPlayback = false
        if (!lossWasRecent || !pausedByLoss) return
        val player = sessionPlayer()
        if (hasAudioFocus || player.isPlaying) return
        pausedForFocusLoss = true
        scheduleCarExitFocusRetry(lastPermanentLossPositionMs)
        Log.d(
            "PlaybackService",
            "Car projection left after a permanent focus loss; retrying focus in ${AudioFocusPolicy.CAR_EXIT_FOCUS_RETRY_MS} ms",
        )
    }

    private fun updateAllPlayersVolume() {
        if ((volumeAnimatorA?.isRunning != true) && (crossfadeAnimator?.isRunning != true)) {
            playerA.volume = 1.0f * duckingFactor * replayGainA
        }
        if ((volumeAnimatorB?.isRunning != true) && (crossfadeAnimator?.isRunning != true)) {
            playerB.volume = 1.0f * duckingFactor * replayGainB
        }
    }

    /**
     * Requests audio focus once for the life of the service. Every later call
     * is a no-op while focus is held, so play, next, previous and a Bluetooth
     * resume no longer build a new request each time.
     */
    private fun requestAudioFocus(): Boolean {
        if (hasAudioFocus) return true
        val attr = android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        if (audioFocusRequest == null) {
            audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attr)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(audioFocusChangeListener)
                .build()
        }
        val res = audioManager.requestAudioFocus(audioFocusRequest!!)
        val delayed = res == AudioManager.AUDIOFOCUS_REQUEST_DELAYED
        if (delayed) {
            // Delayed focus is not granted yet. Remember that gain must resume
            // the player, but do not report success to the caller.
            pausedForFocusLoss = true
            pendingAudioFocus = true
            hasAudioFocus = false
            return false
        }
        pendingAudioFocus = false
        hasAudioFocus = AudioFocusPolicy.grantsFocus(
            requestGranted = res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            requestDelayed = false,
        )
        return hasAudioFocus
    }

    /** Gives focus back once, so other apps can resume after Myusiq stops. */
    private fun abandonAudioFocus() {
        val request = audioFocusRequest ?: return
        if (!hasAudioFocus && !pendingAudioFocus) return
        try {
            audioManager.abandonAudioFocusRequest(request)
        } catch (e: Exception) {
            Log.w("PlaybackService", "Audio focus was already abandoned", e)
        }
        hasAudioFocus = false
        pendingAudioFocus = false
    }

    /**
     * Saves the position every 15 s while a track plays, so a kill from the
     * recents list returns to the right place. Pausing and a track change
     * still save at once through savePlaybackState().
     */
    private fun startPositionSaveLoop() {
        positionSaveJob?.cancel()
        positionSaveJob = serviceScope.launch {
            while (isActive) {
                delay(15_000)
                val playing = withContext(Dispatchers.Main) { sessionPlayer().isPlaying }
                if (playing) savePlaybackState()
            }
        }
    }
    
    private fun fadeIn(player: ExoPlayer, duration: Long = 1000L) {
        if (player === playerA) volumeAnimatorA?.cancel() else volumeAnimatorB?.cancel()
        player.volume = 0f
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            addUpdateListener { 
                val v = it.animatedValue as Float
                // Less aggressive curve for crossfade: v * (2-v) is a smooth arch
                player.volume = v * (2f - v) * duckingFactor * replayGainOf(player)
            }
            start()
        }
        if (player === playerA) volumeAnimatorA = animator else volumeAnimatorB = animator
    }

    private fun fadeOut(player: ExoPlayer, duration: Long = 1000L) {
        if (player === playerA) volumeAnimatorA?.cancel() else volumeAnimatorB?.cancel()
        val currentVol = player.volume
        val animator = ValueAnimator.ofFloat(currentVol, 0f).apply {
            this.duration = duration
            addUpdateListener { 
                val v = it.animatedValue as Float
                player.volume = v * v * duckingFactor * replayGainOf(player)
            }
            start()
        }
        if (player === playerA) volumeAnimatorA = animator else volumeAnimatorB = animator
    }

    // MediaMetadataRetriever is disk I/O and must never run on the main
    // dispatcher; the crossfade monitor polls on Dispatchers.Main, so the
    // fallback lookup is offloaded and cached per path.
    private val durationLookupCache = mutableMapOf<String, Long>()

    private suspend fun getSongDuration(player: ExoPlayer): Long {
        val d = player.duration
        if (d > 0 && d != C.TIME_UNSET) return d
        
        val cd = player.contentDuration
        if (cd > 0 && cd != C.TIME_UNSET) return cd
        
        val extra = player.currentMediaItem?.mediaMetadata?.extras
        val extraDur = extra?.getInt("duration", 0)?.toLong() ?: 0L
        if (extraDur > 0) return extraDur
        
        val uri = player.currentMediaItem?.localConfiguration?.uri
        val path = extra?.getString("path") ?: uri?.path
        if (!path.isNullOrBlank()) {
            durationLookupCache[path]?.let { if (it > 0) return it }
            val looked = withContext(Dispatchers.IO) {
                try {
                    val retriever = android.media.MediaMetadataRetriever()
                    retriever.setDataSource(path)
                    val timeStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                    retriever.release()
                    timeStr?.toLongOrNull() ?: 0L
                } catch (_: Exception) { 0L }
            }
            durationLookupCache[path] = looked
            if (looked > 0) return looked
            if (durationLookupCache.size > 64) durationLookupCache.clear()
        }
        
        return 0L
    }

    private var playbackMonitorJob: Job? = null
    private fun startPlaybackMonitoring() {
        playbackMonitorJob?.cancel()
        val crossfadeEnabled = MyusiqPrefs.isCrossfadeEnabled(this)
        // Keep monitoring when fade-in is on even with crossfade off: the
        // gapless fallback still needs the tail pre-fade so the next item
        // never starts at full volume.
        if (!crossfadeEnabled && !MyusiqPrefs.isFadeInEnabled(this) && !stopAfterCurrentTrack &&
            sleepEndMode == SleepEndMode.OFF) {
            volumeAnimatorA?.cancel()
            volumeAnimatorB?.cancel()
            if (!isFadingForSleep && !isFadingForStopAfterTrack) {
                exoPlayer.volume = 1.0f * duckingFactor * replayGainOf(exoPlayer)
            }
            return
        }
        
        val crossfadeDurationMs = MyusiqPrefs.crossfadeDurationSeconds(this).toLong() * 1000L
        
        playbackMonitorJob = serviceScope.launch {
            while (true) {
                val current = exoPlayer
                // Skip crossfade if Repeat One is enabled, as the song will loop back rather than transitioning to the next item
                val shouldSkipCrossfade = current.repeatMode == Player.REPEAT_MODE_ONE
                
                if (current.isPlaying) {
                    val duration = getSongDuration(current)
                    
                    if (duration > 0) {
                        val remaining = duration - current.currentPosition
                        Log.d("PlaybackService", "Crossfade Monitor: pos=${current.currentPosition}, dur=$duration, remaining=$remaining, threshold=$crossfadeDurationMs, hasNext=${current.hasNextMediaItem()}")
                        
                        val endMode = when {
                            sleepEndMode != SleepEndMode.OFF -> sleepEndMode
                            stopAfterCurrentTrack -> SleepEndMode.TRACK
                            else -> SleepEndMode.OFF
                        }
                        val stopHere = endMode == SleepEndMode.TRACK ||
                            SleepTimerPolicy.stopsAtEndOfQueue(endMode, current.hasNextMediaItem())
                        if (stopHere) {
                            if (!isFadingForStopAfterTrack && !isFadingForSleep &&
                                SleepTimerPolicy.shouldStartFade(
                                    endMode,
                                    remaining,
                                    current.hasNextMediaItem(),
                                    crossfadeAnimator?.isRunning == true,
                                )
                            ) {
                                isFadingForStopAfterTrack = true
                                sleepStopAtNextTransition = true
                                fadeOut(current, SleepTimerPolicy.fadeDurationMs(remaining))
                            }
                            delay(500.milliseconds)
                            continue
                        }
                        
                        if (crossfadeEnabled && !shouldSkipCrossfade) {
                            if (remaining in (0..crossfadeDurationMs) && current.hasNextMediaItem()) {
                                Log.i("PlaybackService", "Triggering crossfade at remaining=$remaining ms")
                                performCrossfade(crossfadeDurationMs)
                                break
                            }
                            // High-precision check: poll every 50ms when within 10 seconds of track end
                            val nextCheck = if (remaining <= 10000L) {
                                50L
                            } else {
                                (remaining - crossfadeDurationMs).coerceIn(100, 1000)
                            }
                            delay(nextCheck)
                        } else {
                            // Gapless fallback: the next transition will happen
                            // on this same player without performCrossfade —
                            // either crossfade is off, or it can't run (Repeat
                            // One, or no next item). Pre-fade the tail so the
                            // next item starts from silence: its first frames
                            // would otherwise render at full volume for a few
                            // frames before the async fade-in listener lands
                            // (the "loud millisecond" pop).
                            val wantsFadeIn = MyusiqPrefs.isFadeInEnabled(this@PlaybackService) ||
                                (crossfadeEnabled && (shouldSkipCrossfade || !current.hasNextMediaItem()))
                            val fadeWindowMs = if (crossfadeEnabled) crossfadeDurationMs else 1000L
                            if (wantsFadeIn && remaining in (0..fadeWindowMs) &&
                                !isFadingOutForGapless && !isFadingForSleep && !isFadingForStopAfterTrack
                            ) {
                                isFadingOutForGapless = true
                                fadeOut(current, remaining.coerceAtLeast(100L))
                            }
                            delay(500.milliseconds)
                        }
                    } else {
                        delay(500.milliseconds)
                    }
                } else {
                    // Paused/idle: the monitor re-arms instantly from
                    // onIsPlayingChanged, so there is no need to keep polling
                    // at 500ms while paused.
                    delay(2500.milliseconds)
                }
            }
        }
    }

    private fun performCrossfade(durationMs: Long) {
        val current = exoPlayer
        val next = inactivePlayer
        
        if (!current.hasNextMediaItem()) return
        
        Log.d("PlaybackService", "Starting synchronized crossfade sequence")
        
        val nextIndex = current.nextMediaItemIndex
        val items = mutableListOf<MediaItem>()
        for (i in 0 until current.mediaItemCount) {
            items.add(current.getMediaItemAt(i))
        }
        
        // Immediately make next the active session player so Android routes audio output and focus correctly
        updateLocalEngine(next)
        
        // Prepare next player
        next.stop()
        next.clearMediaItems()
        next.setMediaItems(items, nextIndex, 0L)
        
        // Sync player states for seamless transition
        next.repeatMode = current.repeatMode
        next.shuffleModeEnabled = current.shuffleModeEnabled
        copyPlaybackTuning(current, next)
        
        next.volume = 0f
        next.prepare()
        next.playWhenReady = true

        startCrossfadeAnimation(current, next, durationMs)
    }

    private fun startCrossfadeAnimation(current: ExoPlayer, next: ExoPlayer, durationMs: Long) {
        crossfadeAnimator?.cancel()
        volumeAnimatorA?.cancel()
        volumeAnimatorB?.cancel()

        crossfadeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            addUpdateListener { anim ->
                val v = anim.animatedValue as Float
                // Professional Equal-Power Cosine Crossfade Curves
                val fadeOutVal = kotlin.math.cos(v * kotlin.math.PI / 2.0).toFloat()
                val fadeInVal = kotlin.math.sin(v * kotlin.math.PI / 2.0).toFloat()

                // Each side keeps its own normalization gain: the outgoing
                // track starts the fade exactly where it was playing, and the
                // incoming track stays normalized through the whole crossfade.
                current.volume = fadeOutVal * duckingFactor * replayGainOf(current)
                next.volume = fadeInVal * duckingFactor * replayGainOf(next)
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (current !== exoPlayer) {
                            current.pause()
                            current.stop()
                            current.clearMediaItems()
                            current.volume = 1.0f * replayGainOf(current)
                        }
                    }
                },
            )
            start()
        }
        
        // Swap active player reference so UI updates immediately
        updateLocalEngine(next)
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            audioRouteOrFocusChangedAtMs = SystemClock.elapsedRealtime()
            EqualizerManager.handleAudioDeviceRouting(applicationContext, audioManager)
            
            val hasBluetooth = addedDevices?.any { d ->
                d.isSink && (d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                             d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                             d.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                             d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
            } == true

            if (hasBluetooth) {
                lastBluetoothConnectionTime = System.currentTimeMillis()
                if (MyusiqPrefs.resumeOnBluetoothConnect(applicationContext)) {
                    serviceScope.launch(Dispatchers.Main) {
                        if (requestAudioFocus()) {
                            if (exoPlayer.mediaItemCount == 0) {
                                val restoredData = loadSavedQueueData()
                                if (restoredData != null) {
                                    playerA.setMediaItems(restoredData.mediaItems, restoredData.startIndex, restoredData.startPositionMs)
                                    updateLocalEngine(playerA)
                                    playerA.prepare()
                                }
                            }
                            if (exoPlayer.mediaItemCount > 0 && !exoPlayer.isPlaying) {
                                exoPlayer.prepare()
                                exoPlayer.play()
                            }
                        }
                    }
                }
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            audioRouteOrFocusChangedAtMs = SystemClock.elapsedRealtime()
            EqualizerManager.handleAudioDeviceRouting(applicationContext, audioManager)
            val hasBluetoothRemoved = removedDevices?.any { d ->
                d.isSink && (d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                             d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                             d.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                             d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
            } == true

            if (hasBluetoothRemoved) {
                // A change of audio route is not an unplug. A car moves between
                // Bluetooth profiles while navigation speaks, and pausing here
                // stopped the music in the middle of a drive. Only the real
                // unplug broadcasts below pause playback.
                Log.d("PlaybackService", "An audio output went away; playback keeps its state")
            }
        }
    }

    /**
     * True while audio can still leave the phone through a wired, USB or
     * Bluetooth output. A car session keeps one connected.
     */
    private fun hasExternalOutput(): Boolean = try {
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { device ->
            when (device.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_BLE_SPEAKER,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_USB_DEVICE,
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> true
                else -> false
            }
        }
    } catch (e: Exception) {
        false
    }

    /**
     * Applies [AudioOutputPolicy] when the sound output goes away. The rule
     * never starts playback: the phone speaker must not take over when the
     * headphones are pulled out.
     */
    private fun applyOutputLostPolicy() {
        val player = sessionPlayer()
        val action = AudioOutputPolicy.onOutputLost(
            stopOnUnplug = MyusiqPrefs.stopOnBluetoothUnplug(applicationContext),
            isPlaying = player.isPlaying,
        )
        when (action) {
            AudioOutputPolicy.Action.NONE -> Unit
            AudioOutputPolicy.Action.PAUSE -> player.pause()
            AudioOutputPolicy.Action.PAUSE_AND_RELEASE_FOCUS -> {
                player.pause()
                abandonAudioFocus()
            }
        }
    }

    private fun isBluetoothAudioDevice(device: BluetoothDevice?): Boolean {
        if (device == null) return false
        return try {
            AudioOutputPolicy.isBluetoothAudioMajorClass(device.bluetoothClass?.majorDeviceClass)
        } catch (_: SecurityException) {
            false
        }
    }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            audioRouteOrFocusChangedAtMs = SystemClock.elapsedRealtime()
            EqualizerManager.handleAudioDeviceRouting(applicationContext, audioManager)
            
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    if (!isBluetoothAudioDevice(device)) return
                    lastBluetoothConnectionTime = System.currentTimeMillis()
                    if (MyusiqPrefs.resumeOnBluetoothConnect(applicationContext)) {
                        serviceScope.launch(Dispatchers.Main) {
                            if (requestAudioFocus()) {
                                if (exoPlayer.mediaItemCount == 0) {
                                    val restoredData = loadSavedQueueData()
                                    if (restoredData != null) {
                                        playerA.setMediaItems(restoredData.mediaItems, restoredData.startIndex, restoredData.startPositionMs)
                                        updateLocalEngine(playerA)
                                        playerA.prepare()
                                    }
                                }
                                if (exoPlayer.mediaItemCount > 0 && !exoPlayer.isPlaying) {
                                    exoPlayer.prepare()
                                    exoPlayer.play()
                                }
                            }
                        }
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    if (!isBluetoothAudioDevice(device)) return
                    // The sound may be gone. Apply the unplug rule only when no
                    // other external output remains, and never start playback.
                    if (!hasExternalOutput()) applyOutputLostPolicy()
                }
                AudioManager.ACTION_AUDIO_BECOMING_NOISY -> {
                    // A car that keeps an output connected is still playing to
                    // the driver, so a noisy event from a profile switch is not
                    // an unplug and must not pause the music.
                    if (!hasExternalOutput()) {
                        applyOutputLostPolicy()
                    }
                }
                Intent.ACTION_HEADSET_PLUG -> {
                    if (intent.getIntExtra("state", -1) == 0 && !hasExternalOutput()) { // Unplugged
                        applyOutputLostPolicy()
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = WeakReference(this)
        Log.d("PlaybackService", "onCreate started")
        // A fresh service session tries the custom effects again.
        PlaybackAudioChain.restore()

        // One countdown shared by the notification, both widgets and the mini
        // player. The timer itself lives in this service.
        serviceScope.launch {
            SleepTimerState.secondsLeft.collect { seconds -> refreshSleepTimerSurfaces(seconds) }
        }

        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            addAction(Intent.ACTION_HEADSET_PLUG)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(bluetoothReceiver, filter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(bluetoothReceiver, filter)
        }

        persistence = (applicationContext as MainApplication).playbackPersistence
        serviceScope.launch(Dispatchers.IO) {
            com.music.myusiq.utils.ScrobbleManager.flushPending(applicationContext)
        }
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, android.os.Handler(android.os.Looper.getMainLooper()))
        EqualizerManager.handleAudioDeviceRouting(applicationContext, audioManager)
        val db = (applicationContext as MainApplication).database
        songHistoryDao = db.songHistoryDao()
        musicRepository = MusicRepository(
            songDao = db.songDao(),
            playlistDao = db.playlistDao(),
            songHistoryDao = db.songHistoryDao(),
            musicScanner = AndroidMusicScanner(this),
        )
        
        // Parametric EQ DSP chain (fed from ParametricEqStore; no-op unless enabled).
        // Each sink gets its own processor instance; the shared store keeps them in sync.
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(PlaybackAudioChain.createProcessors())
                    // Keep speed and pitch in the sink's Sonic processor after the
                    // custom PCM chain, not in AudioTrack playback parameters.
                    .setEnableAudioOutputPlaybackParameters(false)
                    .build()
            }
        }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                1500,  // minBufferMs
                15000, // maxBufferMs
                500,   // bufferForPlaybackMs
                1000   // bufferForPlaybackAfterRebufferMs
            )
            .build()
        
        playerA = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(AudioAttributes.Builder().setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).setUsage(C.USAGE_MEDIA).build(), false) // handleAudioFocus = false
            .setHandleAudioBecomingNoisy(false)
            .setSeekBackIncrementMs(5000)
            .setSeekForwardIncrementMs(5000)
            .setPauseAtEndOfMediaItems(false)
            .build()

        val loadControlB = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                1500,  // minBufferMs
                15000, // maxBufferMs
                500,   // bufferForPlaybackMs
                1000   // bufferForPlaybackAfterRebufferMs
            )
            .build()

        playerB = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(loadControlB)
            .setAudioAttributes(AudioAttributes.Builder().setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).setUsage(C.USAGE_MEDIA).build(), false) // handleAudioFocus = false
            .setHandleAudioBecomingNoisy(false)
            .setSeekBackIncrementMs(5000)
            .setSeekForwardIncrementMs(5000)
            .setPauseAtEndOfMediaItems(false)
            .build()
            
        activePlayerReference = WeakReference(playerA)
        updateAllPlayersVolume()
            
        refreshAudioSettings()
        startWidgetUpdateTimer()
        
        setupPlayer(playerA)
        setupPlayer(playerB)
        EqualizerManager.initEqualizer(applicationContext, playerA.audioSessionId)

        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)

        val callback = object : MediaLibrarySession.Callback {
            override fun onGetLibraryRoot(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                params: LibraryParams?,
            ): ListenableFuture<LibraryResult<MediaItem>> {
                val rootItem = createBrowsableMediaItem("ROOT", "Library", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                val rootExtras = Bundle().apply {
                    putBoolean("android.media.browse.SEARCH_SUPPORTED", true)
                    putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
                    putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1)
                    putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)
                }
                val rootParams = params?.let {
                    LibraryParams.Builder()
                        .setExtras(Bundle(it.extras).apply { putAll(rootExtras) })
                        .build()
                } ?: LibraryParams.Builder().setExtras(rootExtras).build()
                return Futures.immediateFuture(LibraryResult.ofItem(rootItem, rootParams))
            }

            override fun onSubscribe(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                parentId: String,
                params: LibraryParams?
            ): ListenableFuture<LibraryResult<Void>> {
                val rootParams = params ?: LibraryParams.Builder().build()
                return Futures.immediateFuture(LibraryResult.ofVoid(rootParams))
            }

            override fun onGetChildren(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                parentId: String,
                page: Int,
                pageSize: Int,
                params: LibraryParams?
            ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
                val future = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
                serviceScope.launch(Dispatchers.IO) {
                    try {
                        val allSongs = getSongsForAuto()
                        var resultParams = params

                        val items = when (parentId.uppercase()) {
                            "ROOT", "" -> {
                                if (allSongs.isEmpty()) {
                                    listOf(
                                        createPlayableMediaItem(
                                            "NO_SONGS_FOUND",
                                            "No Local Music Found",
                                            "Open Myusiq on phone to scan storage or grant permissions"
                                        )
                                    )
                                } else {
                                    val distinctArtists = allSongs.map { it.artist }.distinct()
                                    val distinctAlbums = allSongs.groupBy { it.albumId }
                                    val playlists = musicRepository.getPlaylistsWithTracks().firstOrNull() ?: emptyList()
                                    val distinctFolders = allSongs.mapNotNull { song ->
                                        File(song.path).parentFile?.absolutePath
                                    }.distinct()

                                    val activeEqPreset = EqualizerManager.getActivePresetForProfile(applicationContext)
                                    val shuffleIconUri = Uri.parse("android.resource://$packageName/${R.drawable.ic_shuffle_on}")
                                    listOf(
                                        createPlayableMediaItem("SHUFFLE_ALL", "Shuffle All", "${allSongs.size} tracks • Tap to play randomly", artworkUri = shuffleIconUri),
                                        createBrowsableMediaItem("TRACKS", "All Tracks", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, subtitle = "${allSongs.size} tracks"),
                                        createBrowsableMediaItem("ARTISTS", "Artists", MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS, subtitle = "${distinctArtists.size} artists"),
                                        createBrowsableMediaItem("ALBUMS", "Albums", MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS, subtitle = "${distinctAlbums.size} albums"),
                                        createBrowsableMediaItem("PLAYLISTS", "Playlists", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS, subtitle = "${playlists.size} playlists"),
                                        createBrowsableMediaItem("FAVORITES", "Favorites", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS, subtitle = "Your hearted tracks"),
                                        createBrowsableMediaItem("RECENTLY_PLAYED", "Recently Played", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, subtitle = "Recent play history"),
                                        createBrowsableMediaItem("FOLDERS", "Folders", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, subtitle = "${distinctFolders.size} directories"),
                                        createBrowsableMediaItem("AUDIO_PRESETS", "Audio Presets", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, subtitle = "EQ: $activeEqPreset • Sound Profiles")
                                    )
                                }
                            }
                            "AUDIO_PRESETS" -> {
                                val activePreset = EqualizerManager.getActivePresetForProfile(applicationContext)
                                val presets = listOf("Flat", "Bass Boost", "Vocal", "Rock", "Pop", "Jazz", "Classical", "Club")
                                // Playable (not browsable): tapping routes through onAddMediaItems
                                // which applies the preset; browsable items would open an empty folder.
                                presets.map { preset ->
                                    val isActive = preset.equals(activePreset, ignoreCase = true)
                                    createPlayableMediaItem(
                                        id = "EQ_${preset}",
                                        title = preset,
                                        subtitle = if (isActive) "✓ Active EQ Profile" else "Tap to apply EQ profile"
                                    )
                                }
                            }
                            "TRACKS" -> {
                                val shuffleIconUri = Uri.parse("android.resource://$packageName/${R.drawable.ic_shuffle_on}")
                                val shuffleItem = createPlayableMediaItem(
                                    id = "SHUFFLE_ALL",
                                    title = "Shuffle All Tracks",
                                    subtitle = "Tap to play all ${allSongs.size} tracks randomly",
                                    artworkUri = shuffleIconUri
                                )
                                listOf(shuffleItem) + allSongs.map { it.toMediaItem(parentId = "TRACKS") }
                            }
                            "ARTISTS" -> {
                                val listExtras = Bundle().apply {
                                    putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2)
                                    putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)
                                }
                                resultParams = params?.let {
                                    LibraryParams.Builder().setExtras(Bundle(it.extras).apply { putAll(listExtras) }).build()
                                } ?: LibraryParams.Builder().setExtras(listExtras).build()

                                allSongs.groupBy { it.artist }.map { (artistName, artistSongs) ->
                                    val first = artistSongs.firstOrNull()
                                    val artworkUri = first?.albumId?.let { albumId ->
                                        ContentUris.withAppendedId("content://media/external/audio/albumart".toUri(), albumId)
                                    }
                                    createBrowsableMediaItem(
                                        id = "ARTIST_${artistName}",
                                        title = artistName,
                                        type = MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS,
                                        artworkUri = artworkUri,
                                        subtitle = "${artistSongs.size} tracks"
                                    )
                                }
                            }
                            "ALBUMS" -> {
                                val listExtras = Bundle().apply {
                                    putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2)
                                    putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)
                                }
                                resultParams = params?.let {
                                    LibraryParams.Builder().setExtras(Bundle(it.extras).apply { putAll(listExtras) }).build()
                                } ?: LibraryParams.Builder().setExtras(listExtras).build()

                                allSongs.groupBy { it.albumId }.mapNotNull { (id, albumSongs) ->
                                    val first = albumSongs.firstOrNull() ?: return@mapNotNull null
                                    val artworkUri = ContentUris.withAppendedId("content://media/external/audio/albumart".toUri(), id)
                                    createBrowsableMediaItem(
                                        id = "ALBUM_$id",
                                        title = first.album,
                                        type = MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS,
                                        artworkUri = artworkUri,
                                        subtitle = "${first.artist} • ${albumSongs.size} tracks"
                                    )
                                }
                            }
                            "PLAYLISTS" -> {
                                val playlists = musicRepository.getPlaylistsWithTracks().firstOrNull() ?: emptyList()
                                val smartPlaylists = loadCustomSmartPlaylists()
                                playlists.map { playlist ->
                                    createBrowsableMediaItem(
                                        id = "PLAYLIST_${playlist.playlist.id}",
                                        title = playlist.playlist.name,
                                        type = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS,
                                        subtitle = "${playlist.tracks.size} tracks"
                                    )
                                } + smartPlaylists.map { smart ->
                                    createBrowsableMediaItem(
                                        id = "SMART_${smart.id}",
                                        title = smart.name,
                                        type = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS,
                                        subtitle = "Smart playlist"
                                    )
                                }
                            }
                            "FAVORITES" -> {
                                val favTracks = musicRepository.getFavoriteTracks().firstOrNull() ?: emptyList()
                                favTracks.mapNotNull { track ->
                                    allSongs.find { it.id.toString() == track.id }?.toMediaItem(parentId = "FAVORITES")
                                }
                            }
                            "RECENTLY_PLAYED" -> {
                                val recentInfo = songHistoryDao.getLastPlayedTimestamps().sortedByDescending { it.lastPlayed }
                                val recentSongs = recentInfo.mapNotNull { info ->
                                    allSongs.find { it.id.toString() == info.songId }
                                }
                                recentSongs.map { it.toMediaItem(parentId = "RECENTLY_PLAYED") }
                            }
                            "FOLDERS" -> {
                                val folderListExtras = Bundle().apply {
                                    putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2)
                                    putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)
                                }
                                resultParams = params?.let {
                                    LibraryParams.Builder().setExtras(Bundle(it.extras).apply { putAll(folderListExtras) }).build()
                                } ?: LibraryParams.Builder().setExtras(folderListExtras).build()
                                allSongs.groupBy { song ->
                                    File(song.path).parentFile?.absolutePath ?: "Unknown"
                                }.map { (folderPath, folderSongs) ->
                                    val folderName = File(folderPath).name.ifBlank { "Folder" }
                                    createBrowsableMediaItem(
                                        id = "FOLDER_${folderPath}",
                                        title = folderName,
                                        type = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
                                        subtitle = "${folderSongs.size} tracks • $folderPath"
                                    )
                                }
                            }
                            else -> {
                                when {
                                    parentId.startsWith("ARTIST_", ignoreCase = true) -> {
                                        val artistName = parentId.substring("ARTIST_".length)
                                        allSongs.filter { it.artist.equals(artistName, ignoreCase = true) }.map { it.toMediaItem(parentId = parentId) }
                                    }
                                    parentId.startsWith("ALBUM_", ignoreCase = true) -> {
                                        val id = parentId.substring("ALBUM_".length).toLongOrNull() ?: -1L
                                        allSongs.filter { it.albumId == id }.map { it.toMediaItem(parentId = parentId) }
                                    }
                                    parentId.startsWith("PLAYLIST_", ignoreCase = true) -> {
                                        val id = parentId.substring("PLAYLIST_".length).toLongOrNull() ?: -1L
                                        // The relation has no ORDER BY, so it comes back in
                                        // insertion order. Use the ordered query so the
                                        // order the user dragged is the order that plays.
                                        val ordered = musicRepository.getOrderedPlaylistTracks(id).firstOrNull() ?: emptyList()
                                        ordered.mapNotNull { track ->
                                            allSongs.find { it.id.toString() == track.id }?.toMediaItem(parentId = parentId)
                                        }
                                    }
                                    parentId.startsWith("SMART_", ignoreCase = true) -> {
                                        val id = parentId.substring("SMART_".length).toLongOrNull() ?: -1L
                                        evaluateCustomSmart(id, allSongs).map { it.toMediaItem(parentId = parentId) }
                                    }
                                    parentId.startsWith("FOLDER_", ignoreCase = true) -> {
                                        val folderPath = parentId.substring("FOLDER_".length)
                                        allSongs.filter { song ->
                                            // Null-parent songs are grouped as "Unknown" above; match them.
                                            val songParent = File(song.path).parentFile?.absolutePath ?: "Unknown"
                                            songParent.equals(folderPath, ignoreCase = true) ||
                                                PathMatch.isUnder(song.path.lowercase(), folderPath.lowercase())
                                        }.map { it.toMediaItem(parentId = parentId) }
                                    }
                                    else -> emptyList()
                                }
                            }
                        }
                        future.set(LibraryResult.ofItemList(ImmutableList.copyOf(items), resultParams))
                    } catch (e: Exception) {
                        Log.e("PlaybackService", "Error in onGetChildren for parentId: $parentId", e)
                        future.set(LibraryResult.ofItemList(ImmutableList.of(), params))
                    }
                }
                return future
            }

            override fun onGetItem(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                mediaId: String
            ): ListenableFuture<LibraryResult<MediaItem>> {
                val future = SettableFuture.create<LibraryResult<MediaItem>>()
                serviceScope.launch(Dispatchers.IO) {
                    try {
                        val allSongs = getSongsForAuto()
                        val item = when (mediaId.uppercase()) {
                            "ROOT", "" -> createBrowsableMediaItem("ROOT", "Library", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                            "SHUFFLE_ALL" -> createPlayableMediaItem("SHUFFLE_ALL", "Shuffle All", "${allSongs.size} tracks • Tap to play randomly")
                            "TRACKS" -> createBrowsableMediaItem("TRACKS", "All Tracks", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, subtitle = "${allSongs.size} tracks")
                            "ARTISTS" -> createBrowsableMediaItem("ARTISTS", "Artists", MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS)
                            "ALBUMS" -> createBrowsableMediaItem("ALBUMS", "Albums", MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS)
                            "PLAYLISTS" -> createBrowsableMediaItem("PLAYLISTS", "Playlists", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
                            "RECENTLY_PLAYED" -> createBrowsableMediaItem("RECENTLY_PLAYED", "Recently Played", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, subtitle = "Recent play history")
                            "FAVORITES" -> createBrowsableMediaItem("FAVORITES", "Favorites", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS, subtitle = "Your hearted tracks")
                            "FOLDERS" -> createBrowsableMediaItem("FOLDERS", "Folders", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                            "AUDIO_PRESETS" -> createBrowsableMediaItem("AUDIO_PRESETS", "Audio Presets", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, subtitle = "Equalizer & Sound Profiles")
                            else -> {
                                when {
                                    mediaId.startsWith("EQ_", ignoreCase = true) -> {
                                        val presetName = mediaId.substring("EQ_".length)
                                        val activePreset = EqualizerManager.getActivePresetForProfile(applicationContext)
                                        val isActive = presetName.equals(activePreset, ignoreCase = true)
                                        createPlayableMediaItem(mediaId, presetName, subtitle = if (isActive) "✓ Active EQ Profile" else "Tap to apply EQ profile")
                                    }
                                    mediaId.startsWith("ARTIST_", ignoreCase = true) -> {
                                        val artistName = mediaId.substring("ARTIST_".length)
                                        val artistSongs = allSongs.filter { it.artist.equals(artistName, ignoreCase = true) }
                                        val first = artistSongs.firstOrNull()
                                        val artworkUri = first?.albumId?.let { albumId ->
                                            ContentUris.withAppendedId("content://media/external/audio/albumart".toUri(), albumId)
                                        }
                                        createBrowsableMediaItem(mediaId, artistName, MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS, artworkUri, subtitle = "${artistSongs.size} tracks")
                                    }
                                    mediaId.startsWith("ALBUM_", ignoreCase = true) -> {
                                        val id = mediaId.substring("ALBUM_".length).toLongOrNull() ?: -1L
                                        val albumSongs = allSongs.filter { it.albumId == id }
                                        val first = albumSongs.firstOrNull()
                                        val artworkUri = ContentUris.withAppendedId("content://media/external/audio/albumart".toUri(), id)
                                        if (first != null) createBrowsableMediaItem(mediaId, first.album, MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS, artworkUri, subtitle = "${first.artist} • ${albumSongs.size} tracks") else null
                                    }
                                    mediaId.startsWith("PLAYLIST_", ignoreCase = true) -> {
                                        val id = mediaId.substring("PLAYLIST_".length).toLongOrNull() ?: -1L
                                        val playlistWithTracks = musicRepository.getPlaylistWithTracks(id).firstOrNull()
                                        if (playlistWithTracks != null) createBrowsableMediaItem(mediaId, playlistWithTracks.playlist.name, MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS, subtitle = "${playlistWithTracks.tracks.size} tracks") else null
                                    }
                                    mediaId.startsWith("SMART_", ignoreCase = true) -> {
                                        val id = mediaId.substring("SMART_".length).toLongOrNull() ?: -1L
                                        loadCustomSmartPlaylists().find { it.id == id }?.let { smart ->
                                            val count = evaluateCustomSmart(id, allSongs).size
                                            createBrowsableMediaItem(mediaId, smart.name, MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS, subtitle = "Smart playlist • $count tracks")
                                        }
                                    }
                                    mediaId.startsWith("FOLDER_", ignoreCase = true) -> {
                                        val folderPath = mediaId.substring("FOLDER_".length)
                                        val folderName = File(folderPath).name.ifBlank { "Folder" }
                                        val folderSongs = allSongs.filter { song ->
                                            val songParent = File(song.path).parentFile?.absolutePath ?: "Unknown"
                                            songParent.equals(folderPath, ignoreCase = true) ||
                                                PathMatch.isUnder(song.path.lowercase(), folderPath.lowercase())
                                        }
                                        createBrowsableMediaItem(mediaId, folderName, MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, subtitle = "${folderSongs.size} tracks • $folderPath")
                                    }
                                    else -> {
                                        allSongs.find { it.id.toString() == mediaId }?.toMediaItem()
                                    }
                                }
                            }
                        }
                        if (item != null) {
                            future.set(LibraryResult.ofItem(item, null))
                        } else {
                            future.set(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
                        }
                    } catch (e: Exception) {
                        Log.e("PlaybackService", "Error in onGetItem for mediaId: $mediaId", e)
                        future.set(LibraryResult.ofError(SessionError.ERROR_UNKNOWN))
                    }
                }
                return future
            }

            override fun onAddMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: List<MediaItem>
            ): ListenableFuture<List<MediaItem>> {
                val future = SettableFuture.create<List<MediaItem>>()
                serviceScope.launch(Dispatchers.IO) {
                    try {
                        val resolvedItems = mutableListOf<MediaItem>()
                        val allSongs = getSongsForAuto()

                        for (item in mediaItems) {
                            val id = item.mediaId
                            if (item.localConfiguration != null && 
                                !id.startsWith("ALBUM_", ignoreCase = true) && 
                                !id.startsWith("ARTIST_", ignoreCase = true) && 
                                !id.startsWith("PLAYLIST_", ignoreCase = true) && 
                                !id.startsWith("SMART_", ignoreCase = true) && 
                                !id.startsWith("FOLDER_", ignoreCase = true) && 
                                !id.startsWith("EQ_", ignoreCase = true) && 
                                !id.equals("SHUFFLE_ALL", ignoreCase = true) && 
                                !id.equals("ROOT", ignoreCase = true) && 
                                !id.equals("TRACKS", ignoreCase = true) && 
                                !id.equals("RECENTLY_PLAYED", ignoreCase = true) &&
                                !id.equals("FAVORITES", ignoreCase = true)
                            ) {
                                resolvedItems.add(item)
                                continue
                            }

                            val reqMeta = item.requestMetadata
                            val searchQuery = reqMeta.searchQuery
                            val parentId = item.mediaMetadata.extras?.getString("parent_id")
                                ?: reqMeta.extras?.getString("parent_id")
                            val mediaFocus = reqMeta.extras?.getString(MediaStore.EXTRA_MEDIA_FOCUS)
                            val reqArtist = reqMeta.extras?.getString(MediaStore.EXTRA_MEDIA_ARTIST)
                                ?: reqMeta.extras?.getString("android.intent.extra.artist")
                            val reqAlbum = reqMeta.extras?.getString(MediaStore.EXTRA_MEDIA_ALBUM)
                                ?: reqMeta.extras?.getString("android.intent.extra.album")
                            val reqTitle = reqMeta.extras?.getString(MediaStore.EXTRA_MEDIA_TITLE)
                                ?: reqMeta.extras?.getString("android.intent.extra.title")

                            when {
                                !searchQuery.isNullOrBlank() || !reqArtist.isNullOrBlank() || !reqAlbum.isNullOrBlank() || !reqTitle.isNullOrBlank() || !mediaFocus.isNullOrBlank() -> {
                                    val query = searchQuery ?: id
                                    val voiceResults = performSmartVoiceSearch(query, reqArtist, reqAlbum, reqTitle, mediaFocus, allSongs)
                                    // No fuzzy fallback: if the query matches nothing, return an
                                    // empty result so the assistant says "track not found" instead
                                    // of blasting a random shuffle queue.
                                    if (voiceResults.isNotEmpty()) {
                                        resolvedItems.addAll(voiceResults.map { it.toMediaItem() })
                                    }
                                }
                                id.equals("SHUFFLE_ALL", ignoreCase = true) -> {
                                    resolvedItems.addAll(allSongs.shuffled().map { it.toMediaItem() })
                                }
                                id.equals("ROOT", ignoreCase = true) || id.equals("TRACKS", ignoreCase = true) || id.equals("ARTISTS", ignoreCase = true) || id.equals("ALBUMS", ignoreCase = true) || id.equals("PLAYLISTS", ignoreCase = true) || id.equals("FOLDERS", ignoreCase = true) || id.equals("AUDIO_PRESETS", ignoreCase = true) -> {
                                    resolvedItems.addAll(allSongs.map { it.toMediaItem() })
                                }
                                id.startsWith("EQ_", ignoreCase = true) -> {
                                    val presetName = id.substring("EQ_".length)
                                    val success = EqualizerManager.applyPresetToHardware(applicationContext, presetName)
                                    serviceScope.launch(Dispatchers.Main) {
                                        if (success) {
                                            Toast.makeText(applicationContext, getString(R.string.eq_set_to, presetName), Toast.LENGTH_SHORT).show()
                                            // Auto clients cache the "✓ Active" subtitle — push the change
                                            try {
                                                // The callback parameter shadows the service field —
                                                // qualify to reach the MediaLibrarySession
                                                this@PlaybackService.mediaSession?.notifyChildrenChanged("AUDIO_PRESETS", 0, null)
                                            } catch (_: Exception) { }
                                        }
                                    }
                                    val currentItem = withContext(Dispatchers.Main) { exoPlayer.currentMediaItem }
                                    if (currentItem != null) {
                                        resolvedItems.add(currentItem)
                                    } else {
                                        resolvedItems.addAll(allSongs.map { it.toMediaItem() })
                                    }
                                }
                                id.equals("RECENTLY_PLAYED", ignoreCase = true) || parentId.equals("RECENTLY_PLAYED", ignoreCase = true) -> {
                                    val recentInfo = songHistoryDao.getLastPlayedTimestamps().sortedByDescending { it.lastPlayed }
                                    val recentSongs = recentInfo.mapNotNull { info ->
                                        allSongs.find { it.id.toString() == info.songId }
                                    }
                                    resolvedItems.addAll(recentSongs.map { it.toMediaItem(parentId = "RECENTLY_PLAYED") })
                                }
                                id.equals("FAVORITES", ignoreCase = true) || parentId.equals("FAVORITES", ignoreCase = true) -> {
                                    val favTracks = musicRepository.getFavoriteTracks().firstOrNull() ?: emptyList()
                                    resolvedItems.addAll(favTracks.mapNotNull { track ->
                                        allSongs.find { it.id.toString() == track.id }?.toMediaItem(parentId = "FAVORITES")
                                    })
                                }
                                id.startsWith("ARTIST_", ignoreCase = true) || parentId?.startsWith("ARTIST_", ignoreCase = true) == true -> {
                                    val pId = if (id.startsWith("ARTIST_", ignoreCase = true)) id else parentId!!
                                    val artistName = pId.substring("ARTIST_".length)
                                    val artistSongs = allSongs.filter { it.artist.equals(artistName, ignoreCase = true) }
                                    resolvedItems.addAll(artistSongs.map { it.toMediaItem(parentId = pId) })
                                }
                                id.startsWith("ALBUM_", ignoreCase = true) || parentId?.startsWith("ALBUM_", ignoreCase = true) == true -> {
                                    val pId = if (id.startsWith("ALBUM_", ignoreCase = true)) id else parentId!!
                                    val albumId = pId.substring("ALBUM_".length).toLongOrNull() ?: -1L
                                    val albumSongs = allSongs.filter { it.albumId == albumId }
                                    resolvedItems.addAll(albumSongs.map { it.toMediaItem(parentId = pId) })
                                }
                                id.startsWith("PLAYLIST_", ignoreCase = true) || parentId?.startsWith("PLAYLIST_", ignoreCase = true) == true -> {
                                    val pId = if (id.startsWith("PLAYLIST_", ignoreCase = true)) id else parentId!!
                                    val playlistId = pId.substring("PLAYLIST_".length).toLongOrNull() ?: -1L
                                    // Keep the user's manual order when a playlist is
                                    // started from a media id, not the relation's
                                    // insertion order.
                                    val ordered = musicRepository.getOrderedPlaylistTracks(playlistId).firstOrNull() ?: emptyList()
                                    ordered.forEach { track ->
                                        allSongs.find { it.id.toString() == track.id }?.let {
                                            resolvedItems.add(it.toMediaItem(parentId = pId))
                                        }
                                    }
                                }
                                id.startsWith("SMART_", ignoreCase = true) || parentId?.startsWith("SMART_", ignoreCase = true) == true -> {
                                    val pId = if (id.startsWith("SMART_", ignoreCase = true)) id else parentId!!
                                    val smartId = pId.substring("SMART_".length).toLongOrNull() ?: -1L
                                    resolvedItems.addAll(evaluateCustomSmart(smartId, allSongs).map { it.toMediaItem(parentId = pId) })
                                }
                                id.startsWith("FOLDER_", ignoreCase = true) || parentId?.startsWith("FOLDER_", ignoreCase = true) == true -> {
                                    val pId = if (id.startsWith("FOLDER_", ignoreCase = true)) id else parentId!!
                                    val folderPath = pId.substring("FOLDER_".length)
                                    val folderSongs = allSongs.filter { song ->
                                        val songParent = File(song.path).parentFile?.absolutePath ?: "Unknown"
                                        songParent.equals(folderPath, ignoreCase = true) ||
                                            PathMatch.isUnder(song.path.lowercase(), folderPath.lowercase())
                                    }
                                    resolvedItems.addAll(folderSongs.map { it.toMediaItem(parentId = pId) })
                                }
                                parentId.equals("TRACKS", ignoreCase = true) -> {
                                    resolvedItems.addAll(allSongs.map { it.toMediaItem(parentId = "TRACKS") })
                                }
                                else -> {
                                    val currentQueueCount = withContext(Dispatchers.Main) { exoPlayer.mediaItemCount }
                                    val currentQueueIds = withContext(Dispatchers.Main) {
                                        (0 until currentQueueCount).map { exoPlayer.getMediaItemAt(it).mediaId }
                                    }
                                    if (currentQueueIds.contains(id)) {
                                        val existingQueue = withContext(Dispatchers.Main) {
                                            (0 until currentQueueCount).map { exoPlayer.getMediaItemAt(it) }
                                        }
                                        resolvedItems.addAll(existingQueue)
                                    } else {
                                        val foundSong = allSongs.find { it.id.toString() == id }
                                        if (foundSong != null) {
                                            resolvedItems.add(foundSong.toMediaItem())
                                        } else {
                                            val voiceResults = performSmartVoiceSearch(id, allSongs = allSongs)
                                            if (voiceResults.isNotEmpty()) {
                                                resolvedItems.addAll(voiceResults.map { it.toMediaItem() })
                                            } else if (item.localConfiguration != null) {
                                                resolvedItems.add(item)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        val targetId = mediaItems.firstOrNull()?.mediaId
                        val finalResolved = windowMediaItems(resolvedItems, targetId)
                        future.set(finalResolved)
                    } catch (e: Exception) {
                        Log.e("PlaybackService", "Error in onAddMediaItems", e)
                        future.set(emptyList())
                    }
                }
                return future
            }

            private fun windowMediaItems(items: List<MediaItem>, targetMediaId: String? = null, maxQueueSize: Int = 1000): List<MediaItem> {
                if (items.size <= maxQueueSize) return items
                var targetIndex = 0
                if (!targetMediaId.isNullOrBlank()) {
                    val idx = items.indexOfFirst { it.mediaId == targetMediaId }
                    if (idx != -1) targetIndex = idx
                }
                val halfWindow = maxQueueSize / 2
                val winStart = (targetIndex - halfWindow).coerceAtLeast(0)
                val winEnd = (targetIndex + halfWindow).coerceAtMost(items.size)
                return items.subList(winStart, winEnd)
            }

            override fun onSearch(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                query: String,
                params: LibraryParams?
            ): ListenableFuture<LibraryResult<Void>> {
                val future = SettableFuture.create<LibraryResult<Void>>()
                serviceScope.launch(Dispatchers.IO) {
                    try {
                        val allSongs = getSongsForAuto()
                        val results = performSmartVoiceSearch(query = query, allSongs = allSongs)
                        session.notifySearchResultChanged(browser, query, results.size, params)
                        future.set(LibraryResult.ofVoid(params))
                    } catch (e: Exception) {
                        Log.e("PlaybackService", "Error in onSearch for query: $query", e)
                        future.set(LibraryResult.ofError(SessionError.ERROR_UNKNOWN))
                    }
                }
                return future
            }

            override fun onGetSearchResult(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                query: String,
                page: Int,
                pageSize: Int,
                params: LibraryParams?
            ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
                val future = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
                serviceScope.launch(Dispatchers.IO) {
                    try {
                        val allSongs = getSongsForAuto()
                        val matchingSongs = performSmartVoiceSearch(query = query, allSongs = allSongs).map { it.toMediaItem() }

                        val fromIndex = (page * pageSize).coerceAtMost(matchingSongs.size)
                        val toIndex = ((page + 1) * pageSize).coerceAtMost(matchingSongs.size)
                        val pagedItems = if (fromIndex < matchingSongs.size) matchingSongs.subList(fromIndex, toIndex) else emptyList()

                        future.set(LibraryResult.ofItemList(ImmutableList.copyOf(pagedItems), params))
                    } catch (e: Exception) {
                        Log.e("PlaybackService", "Error in onGetSearchResult for query: $query", e)
                        future.set(LibraryResult.ofItemList(ImmutableList.of(), params))
                    }
                }
                return future
            }

            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                if (controller.packageName == CAR_PROJECTION_CONTROLLER_PACKAGE) {
                    carProjectionExitAtMs = 0L
                }
                val builder = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                    .add(SessionCommand.COMMAND_CODE_LIBRARY_GET_LIBRARY_ROOT)
                    .add(SessionCommand.COMMAND_CODE_LIBRARY_GET_CHILDREN)
                    .add(SessionCommand.COMMAND_CODE_LIBRARY_GET_ITEM)
                    .add(SessionCommand.COMMAND_CODE_LIBRARY_SUBSCRIBE)
                    .add(SessionCommand.COMMAND_CODE_LIBRARY_UNSUBSCRIBE)
                    .add(SessionCommand.COMMAND_CODE_LIBRARY_SEARCH)
                    .add(SessionCommand.COMMAND_CODE_LIBRARY_GET_SEARCH_RESULT)
                // Only the app itself and trusted system controllers (Android
                // Auto, the media notification, Bluetooth) can send the app's
                // private commands. Any other installed app gets the standard
                // player commands only.
                if (isTrustedController(controller)) {
                    PlaybackSessionCommands.TRUSTED_CUSTOM_ACTIONS.forEach { action ->
                        builder.add(SessionCommand(action, Bundle.EMPTY))
                    }
                }
                val availableSessionCommands = builder.build()
                
                val availablePlayerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                    .add(Player.COMMAND_PLAY_PAUSE)
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_DEFAULT_POSITION)
                    .add(Player.COMMAND_SEEK_BACK)
                    .add(Player.COMMAND_SEEK_FORWARD)
                    .add(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                    .add(Player.COMMAND_SET_SHUFFLE_MODE)
                    .add(Player.COMMAND_SET_REPEAT_MODE)
                    .add(Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS)
                    .add(Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS)
                    .build()

                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(availableSessionCommands)
                    .setAvailablePlayerCommands(availablePlayerCommands)
                    .build()
            }

            override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
                if (controller.packageName == CAR_PROJECTION_CONTROLLER_PACKAGE) {
                    handleCarProjectionDisconnected()
                }
            }

            override fun onPlaybackResumption(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                isForPlayback: Boolean
            ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
                serviceScope.launch {
                    try {
                        val restoredData = loadSavedQueueData()
                        if (restoredData != null) {
                            future.set(restoredData)
                        } else {
                            future.setException(UnsupportedOperationException("No playback state to resume"))
                        }
                    } catch (e: Exception) {
                        future.setException(e)
                    }
                }
                return future
            }

            @Deprecated("Use Player.Listener#onAvailableCommandsChanged instead")
            override fun onPlayerCommandRequest(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                playerCommand: Int
            ): Int {
                val now = System.currentTimeMillis()
                if (playerCommand in listOf(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)) {
                    if (now - lastMediaCommandTime < 250) {
                        Log.d("PlaybackService", "Debouncing rapid seek command: $playerCommand")
                        return SessionResult.RESULT_INFO_SKIPPED
                    }
                    lastMediaCommandTime = now
                }

                if (playerCommand == Player.COMMAND_PLAY_PAUSE) {
                    // A pause from the car screen or the notification is the
                    // user's own pause, not an interruption.
                    if (exoPlayer.isPlaying) {
                        pausedForFocusLoss = false
                        cancelCarExitFocusRetry()
                    }
                    val isRecentBtConnection = now - lastBluetoothConnectionTime < 2000 // 2 seconds window
                    val autoResumeEnabled = MyusiqPrefs.resumeOnBluetoothConnect(this@PlaybackService)

                    // If it's a recent Bluetooth connection and auto-resume is OFF, block play commands from external controllers
                    // but ONLY if the player is currently paused (otherwise it might be a pause command).
                    if (isRecentBtConnection && !autoResumeEnabled && controller.packageName != packageName && !exoPlayer.playWhenReady) {
                        Log.d("PlaybackService", "Blocking automatic play command from ${controller.packageName} due to bluetooth_resume_on_connect=false")
                        return SessionResult.RESULT_INFO_SKIPPED
                    }

                    // Check if we are about to start playing
                    if (!exoPlayer.playWhenReady) {
                        if (!requestAudioFocus()) {
                            return SessionResult.RESULT_ERROR_PERMISSION_DENIED
                        }
                        // A manual start cancels any pending car-exit retry.
                        pausedForFocusLoss = false
                        cancelCarExitFocusRetry()
                    }
                }
                return super.onPlayerCommandRequest(session, controller, playerCommand)
            }

            override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                if (!isTrustedController(controller)) {
                    Log.w("PlaybackService", "Rejected custom command ${customCommand.customAction} from ${controller.packageName}")
                    return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                }
                when (customCommand.customAction) {
                    "ACTION_TOGGLE_FAVORITE" -> {
                        serviceScope.launch(Dispatchers.IO) {
                            val item = withContext(Dispatchers.Main) { exoPlayer.currentMediaItem }
                            val trackId = item?.mediaId
                            if (trackId != null) {
                                val title = item.mediaMetadata.title?.toString().orEmpty()
                                val artist = item.mediaMetadata.artist?.toString().orEmpty()
                                // A scanned song often has no library_tracks row yet.
                                // An UPDATE alone hits zero rows, so the heart looked
                                // like it worked but Favourites never changed. Upsert
                                // the row first, like the player screen does.
                                val existing = musicRepository.getTrackByIdSync(trackId)
                                val isFav = existing?.isFavorite ?: musicRepository.isTrackFavorite(trackId)
                                val nextFav = !isFav
                                if (existing == null) {
                                    musicRepository.upsertTrack(TrackEntity(trackId, title, artist, nextFav))
                                } else {
                                    musicRepository.updateFavoriteStatus(trackId, nextFav)
                                }

                                val playlists = musicRepository.getPlaylistsWithTracks().firstOrNull() ?: emptyList()
                                val favPlaylist = playlists.find { it.playlist.name == "Favorites" }
                                val pId = favPlaylist?.playlist?.id ?: musicRepository.createPlaylist(
                                    Playlist(name = "Favorites")
                                )
                                if (nextFav) {
                                    musicRepository.addTrackToPlaylist(PlaylistTrackCrossRef(pId, trackId))
                                } else {
                                    musicRepository.removeTrackFromPlaylist(pId, trackId)
                                }
                                updateMediaSessionCustomLayout()
                            }
                        }
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    "ACTION_TOGGLE_SHUFFLE" -> {
                        serviceScope.launch(Dispatchers.Main) {
                            val nextMode = !exoPlayer.shuffleModeEnabled
                            exoPlayer.shuffleModeEnabled = nextMode
                            inactivePlayer.shuffleModeEnabled = nextMode
                            updateMediaSessionCustomLayout()
                        }
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    "ACTION_TOGGLE_REPEAT" -> {
                        serviceScope.launch(Dispatchers.Main) {
                            val nextMode = when (exoPlayer.repeatMode) {
                                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                else -> Player.REPEAT_MODE_OFF
                            }
                            exoPlayer.repeatMode = nextMode
                            inactivePlayer.repeatMode = nextMode
                            updateMediaSessionCustomLayout()
                        }
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    "ACTION_CYCLE_EQ" -> {
                        serviceScope.launch(Dispatchers.Main) {
                            val presets = listOf("Flat", "Bass Boost", "Vocal", "Rock", "Pop", "Jazz", "Classical", "Club")
                            val current = EqualizerManager.getActivePresetForProfile(applicationContext)
                            val currIndex = presets.indexOfFirst { it.equals(current, ignoreCase = true) }
                            val nextIndex = if (currIndex != -1) (currIndex + 1) % presets.size else 0
                            val nextPreset = presets[nextIndex]
                            EqualizerManager.applyPresetToHardware(applicationContext, nextPreset)
                            Toast.makeText(applicationContext, getString(R.string.eq_prefix, nextPreset), Toast.LENGTH_SHORT).show()
                            updateMediaSessionCustomLayout()
                        }
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    "GET_AUDIO_SESSION_ID" -> {
                        val sessionId = exoPlayer.audioSessionId
                        if (sessionId > 0) {
                            EqualizerManager.initEqualizer(applicationContext, sessionId)
                        }
                        val resultBundle = Bundle()
                        resultBundle.putInt("AUDIO_SESSION_ID", sessionId)
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, resultBundle))
                    }
                    "SET_REVERB" -> {
                        val preset = args.getInt("PRESET", 0)
                        applyReverbPreset(preset)
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    "REFRESH_SETTINGS" -> {
                        refreshLiveAudioSettings()
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    "SET_STOP_AFTER_CURRENT" -> {
                        val enabled = args.getBoolean("ENABLED", false)
                        applySleepEndMode(if (enabled) SleepEndMode.TRACK else SleepEndMode.OFF)
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    "SET_SLEEP_END_MODE" -> {
                        applySleepEndMode(SleepTimerPolicy.parseEndMode(args.getString("MODE")))
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    "SET_SLEEP_TIMER" -> {
                        val minutes = args.getInt("MINUTES", 0)
                        if (minutes <= 0) cancelServiceSleepTimer() else startServiceSleepTimer(minutes)
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    "START_SLEEP_TIMER" -> {
                        val minutes = args.getInt("MINUTES", 0)
                        // A new timer must play at full volume again, in case
                        // the previous one had already started its fade.
                        cancelSleepFade()
                        if (minutes > 0) sleepTimer.start(minutes) else sleepTimer.cancel()
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    "CANCEL_SLEEP_TIMER" -> {
                        sleepTimer.cancel()
                        cancelSleepFade()
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    "START_SLEEP_FADE" -> {
                        startSleepFade()
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    "CANCEL_SLEEP_FADE" -> {
                        cancelSleepFade()
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    "SET_METADATA_UPDATING" -> {
                        isUpdatingMetadataInPlace = args.getBoolean("ENABLED", false)
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    "REFRESH_CURRENT_METADATA" -> {
                        refreshCurrentMediaItemMetadata()
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                }
                return super.onCustomCommand(session, controller, customCommand, args)
            }
        }

        setupCast()
        // Our own provider, on our own channel: the media card needs DEFAULT
        // importance, which Media3's provider does not give.
        mediaNotificationProvider = MediaCardNotificationProvider(this).also {
            setMediaNotificationProvider(it)
        }
        mediaSession = MediaLibrarySession.Builder(this, exoPlayer, callback)
            .setSessionActivity(pendingIntent)
            .build()

        updateMediaSessionCustomLayout()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val status = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            Log.d("PlaybackService", "POST_NOTIFICATIONS permission status: $status (0 is granted)")
        }
        restorePlaybackState()
        startPositionSaveLoop()
        syncStateToWearables()
    }

    private fun updateMediaSessionCustomLayout() {
        serviceScope.launch(Dispatchers.IO) {
            val currentItem = withContext(Dispatchers.Main) { exoPlayer.currentMediaItem }
            val trackId = currentItem?.mediaId
            val isFav = if (trackId != null) musicRepository.isTrackFavorite(trackId) else false
            val isShuffle = withContext(Dispatchers.Main) { exoPlayer.shuffleModeEnabled }
            val repeatMode = withContext(Dispatchers.Main) { exoPlayer.repeatMode }

            val favButton = CommandButton.Builder()
                .setDisplayName(if (isFav) "Remove Favorite" else "Favorite")
                .setIconResId(if (isFav) R.drawable.ic_heart_filled else R.drawable.ic_heart_border)
                .setSessionCommand(SessionCommand("ACTION_TOGGLE_FAVORITE", Bundle.EMPTY))
                .setEnabled(true)
                .build()

            val shuffleButton = CommandButton.Builder()
                .setDisplayName(if (isShuffle) "Shuffle On" else "Shuffle Off")
                .setIconResId(if (isShuffle) R.drawable.ic_shuffle_on else R.drawable.ic_shuffle)
                .setSessionCommand(SessionCommand("ACTION_TOGGLE_SHUFFLE", Bundle.EMPTY))
                .setEnabled(true)
                .build()

            val repeatIcon = when (repeatMode) {
                Player.REPEAT_MODE_ONE -> R.drawable.ic_repeat_one_on
                Player.REPEAT_MODE_ALL -> R.drawable.ic_repeat_on
                else -> R.drawable.ic_repeat
            }
            val repeatLabel = when (repeatMode) {
                Player.REPEAT_MODE_ONE -> "Repeat One"
                Player.REPEAT_MODE_ALL -> "Repeat All"
                else -> "Repeat Off"
            }

            val repeatButton = CommandButton.Builder()
                .setDisplayName(repeatLabel)
                .setIconResId(repeatIcon)
                .setSessionCommand(SessionCommand("ACTION_TOGGLE_REPEAT", Bundle.EMPTY))
                .setEnabled(true)
                .build()

            val activeEqPreset = EqualizerManager.getActivePresetForProfile(applicationContext)
            val eqButton = CommandButton.Builder()
                .setDisplayName("EQ: $activeEqPreset")
                .setIconResId(R.drawable.ic_equalizer)
                .setSessionCommand(SessionCommand("ACTION_CYCLE_EQ", Bundle.EMPTY))
                .setEnabled(true)
                .build()

            val customLayout = listOf(favButton, shuffleButton, repeatButton, eqButton)

            withContext(Dispatchers.Main) {
                mediaSession?.setCustomLayout(customLayout)
            }
        }
    }

    private fun setupCast() {
        castDelegate.setup()
    }

    /**
     * Points the session's local playback at the given engine. Skipped
     * while casting so the session keeps routing to the remote player.
     */
    private fun updateLocalEngine(next: ExoPlayer) {
        activePlayerReference = WeakReference(next)
        if (!castDelegate.isCasting) {
            mediaSession?.player = next
        }
    }

    private fun setupPlayer(player: ExoPlayer) {
        player.addListener(
            object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (isUpdatingMetadataInPlace) return
                if (exoPlayer !== player) return // Only handle active player transitions
                // A new track means the queue did not end after all.
                endOfQueueJob?.cancel()
                
                isFadingForStopAfterTrack = false
                isFadingOutForGapless = false
                audioRetryUsedForItem = false
                audioSinkRetriesUsed = 0
                
                if ((stopAfterCurrentTrack || sleepStopAtNextTransition) &&
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                ) {
                    stopAfterCurrentTrack = false
                    sleepStopAtNextTransition = false
                    sleepEndMode = SleepEndMode.OFF
                    player.pause()
                    if (player === playerA) volumeAnimatorA?.cancel() else volumeAnimatorB?.cancel()
                    player.volume = 1.0f * duckingFactor * replayGainOf(player)
                }
                
                val fadeInEnabled = MyusiqPrefs.isFadeInEnabled(applicationContext)
                val crossfadeEnabled = MyusiqPrefs.isCrossfadeEnabled(applicationContext)
                val isReplayGainEnabled = MyusiqPrefs.isReplayGainEnabled(applicationContext)
                
                val currentPath = mediaItem?.mediaMetadata?.extras?.getString("path") ?: ""
                val currentSongId = mediaItem?.mediaMetadata?.extras?.getLong("id") ?: 0L
                if (isReplayGainEnabled && currentPath.isNotBlank()) {
                    serviceScope.launch(Dispatchers.IO) {
                        // No ReplayGain tag in the file? Fall back to the Mood
                        // Engine's cached RMS waveform so normalization still
                        // works for tag-less (converted/downloaded) tracks.
                        val factor = ReplayGainUtil.getVolumeFactorForFile(currentPath, true) {
                            if (currentSongId > 0L) {
                                try {
                                    musicRepository.getTrackByIdSync(currentSongId.toString())?.waveformAmplitudes
                                } catch (_: Exception) { null }
                            } else null
                        }
                        withContext(Dispatchers.Main) {
                            setReplayGain(player, factor)
                            if (exoPlayer === player && crossfadeAnimator?.isRunning != true) {
                                player.volume = 1.0f * duckingFactor * factor
                            }
                        }
                    }
                } else {
                    setReplayGain(player, 1.0f)
                }
                // Building an AudioEffect chain is not UI work: keep it off
                // the main thread so the transition does not stutter.
                val sessionId = player.audioSessionId
                serviceScope.launch(Dispatchers.Default) {
                    EqualizerManager.initEqualizer(applicationContext, sessionId)
                }

                if (crossfadeAnimator?.isRunning != true) {
                    if (fadeInEnabled || (crossfadeEnabled && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)) {
                        val fadeDuration = if (crossfadeEnabled) (MyusiqPrefs.crossfadeDurationSeconds(applicationContext) * 1000L).toLong() else 1000L
                        fadeIn(player, fadeDuration)
                    } else {
                        if (player === playerA) volumeAnimatorA?.cancel() else volumeAnimatorB?.cancel()
                        player.volume = 1.0f * duckingFactor * replayGainOf(player)
                    }
                }
                
                mediaItem?.mediaMetadata?.extras?.getString("path")?.let { path ->
                    serviceScope.launch(Dispatchers.IO) {
                        persistence.saveLastSongPath(path)
                    }
                }
                savePlaybackState()

                updateWidgets()
                updateMediaSessionCustomLayout()
                startTrackingJob()
                startPlaybackMonitoring()
            }
            
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (exoPlayer !== player) return
                savePlaybackState()
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    // A seek invalidates any running gapless tail pre-fade:
                    // restore full volume for this player immediately.
                    if (isFadingOutForGapless) {
                        isFadingOutForGapless = false
                        if (player === playerA) volumeAnimatorA?.cancel() else volumeAnimatorB?.cancel()
                        player.volume = 1.0f * duckingFactor * replayGainOf(player)
                    }
                    startPlaybackMonitoring()
                }
            }
            
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (exoPlayer !== player) return
                if (playbackState == Player.STATE_ENDED &&
                    (sleepEndMode != SleepEndMode.OFF || sleepStopAtNextTransition)
                ) {
                    // The queue ended (or the sleep timer stopped on the last item).
                    sleepStopAtNextTransition = false
                    stopAfterCurrentTrack = false
                    sleepEndMode = SleepEndMode.OFF
                    player.pause()
                    if (player === playerA) volumeAnimatorA?.cancel() else volumeAnimatorB?.cancel()
                    player.volume = 1.0f * duckingFactor * replayGainOf(player)
                    onQueueEnded()
                } else {
                    endOfQueueJob?.cancel()
                }
                if (playbackState == Player.STATE_READY) {
                    // Do not clear the failure run here: a track that reaches
                    // READY and then fails in the audio sink would otherwise
                    // reset the counter on every skip and loop forever.
                    // The run clears only after stable playback below.
                    // A restored track can report 0:00 before the buffer is
                    // ready. Apply the saved place once, when it is.
                    if (pendingStartPositionMs > 0L) {
                        val target = pendingStartPositionMs
                        pendingStartPositionMs = 0L
                        if (player.currentPosition < 1_500L) player.seekTo(target)
                    }
                    if (exoPlayer.isPlaying) {
                        startPlaybackMonitoring()
                    }
                }
                Log.d("PlaybackService", "onPlaybackStateChanged: $playbackState")
                updateWidgets()
            }
            
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (exoPlayer !== player) return
                if (isPlaying) {
                    startPlaybackMonitoring()
                    // Clear the failure run only after the track has played
                    // steadily for a while, not the moment it starts.
                    stablePlaybackJob?.cancel()
                    stablePlaybackJob = serviceScope.launch {
                        delay(PlaybackErrorPolicy.STABLE_PLAYBACK_MS.milliseconds)
                        if (exoPlayer === player && player.isPlaying) {
                            consecutiveErrorCount = 0
                            audioRetryUsedForItem = false
                            audioSinkRetriesUsed = 0
                        }
                    }
                }
                Log.d("PlaybackService", "onIsPlayingChanged: $isPlaying")
                updateWidgets() 
                if (!isPlaying) {
                    stablePlaybackJob?.cancel()
                    savePlaybackState()
                    playbackMonitorJob?.cancel()
                }
            }
            
            override fun onRepeatModeChanged(repeatMode: Int) {
                if (exoPlayer !== player) return
                // Sync to the other player to ensure gapless/crossfade consistency
                inactivePlayer.repeatMode = repeatMode
                updateWidgets()
                updateMediaSessionCustomLayout()
            }
            
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                if (exoPlayer !== player) return
                // Sync to the other player
                inactivePlayer.shuffleModeEnabled = shuffleModeEnabled
                updateWidgets()
                updateMediaSessionCustomLayout()
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (exoPlayer !== player) return
                updateWidgets()
                savePlaybackState()
            }

            override fun onPlayerError(error: PlaybackException) {
                if (exoPlayer !== player) return
                Log.e("PlaybackService", "Player error code: ${error.errorCode}", error)
                stablePlaybackJob?.cancel()
                val errorCode = error.errorCode
                val savedPositionMs = player.currentPosition.coerceAtLeast(0L)
                val reason = when (errorCode) {
                    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> getString(R.string.playback_err_not_found)
                    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> getString(R.string.playback_err_network)
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> getString(R.string.playback_err_codec)
                    else -> getString(R.string.playback_err_generic)
                }

                serviceScope.launch {
                    withContext(Dispatchers.Main) {
                        if (exoPlayer !== player) return@withContext
                        val now = SystemClock.elapsedRealtime()
                        val afterRouteOrFocusChange = PlaybackErrorPolicy.isRecentRouteOrFocusChange(
                            audioRouteOrFocusChangedAtMs,
                            now,
                        )
                        val routeOrFocusSinkFailure = afterRouteOrFocusChange &&
                            PlaybackErrorPolicy.isAudioSinkError(errorCode)
                        if (PlaybackErrorPolicy.shouldRetryAtSavedPosition(
                                errorCode = errorCode,
                                afterRouteOrFocusChange = afterRouteOrFocusChange,
                                retriesUsed = audioSinkRetriesUsed,
                            )
                        ) {
                            audioSinkRetriesUsed++
                            if (PlaybackErrorPolicy.shouldRetryWithoutEffects(
                                    errorCode = errorCode,
                                    hasActiveEffects = PlaybackAudioChain.hasActiveEffects(),
                                    alreadyRetried = audioRetryUsedForItem,
                                )
                            ) {
                                audioRetryUsedForItem = true
                                PlaybackAudioChain.bypass()
                            }
                            Log.w(
                                "PlaybackService",
                                "Retrying current track at ${savedPositionMs}ms after audio sink error $errorCode " +
                                    "(attempt $audioSinkRetriesUsed/${PlaybackErrorPolicy.MAX_AUDIO_SINK_RETRIES})",
                            )
                            retryCurrentTrackAt(player, savedPositionMs)
                            return@withContext
                        }
                        // An audio sink error while effects are on is most
                        // likely a processor problem. Retry the same track
                        // once with the effects bypassed instead of skipping
                        // it; only a second failure takes the skip/stop rule.
                        // When the error followed a route or focus change, the
                        // saved-position retry above owns the whole retry budget.
                        if (!routeOrFocusSinkFailure && PlaybackErrorPolicy.shouldRetryWithoutEffects(
                                errorCode = errorCode,
                                hasActiveEffects = PlaybackAudioChain.hasActiveEffects(),
                                alreadyRetried = audioRetryUsedForItem,
                            )
                        ) {
                            audioRetryUsedForItem = true
                            PlaybackAudioChain.bypass()
                            Log.w("PlaybackService", "Retrying current track with audio effects bypassed after error $errorCode")
                            retryCurrentTrackAt(player, savedPositionMs)
                            return@withContext
                        }
                        if (audioRetryUsedForItem) {
                            // The retry without effects also failed, so the
                            // effects were not the cause. Turn them back on for
                            // the next track.
                            PlaybackAudioChain.restore()
                            audioRetryUsedForItem = false
                        }
                        consecutiveErrorCount++
                        // A corrupt file takes the same rule as any other
                        // error: skip it, and stop only after three failures.
                        when (PlaybackErrorPolicy.actionFor(errorCode, consecutiveErrorCount, player.hasNextMediaItem())) {
                            PlaybackErrorPolicy.Action.SKIP -> {
                                // One bad file must not stop the queue: move on
                                // and say why, in a short message.
                                player.pause()
                                player.seekToNextMediaItem()
                                player.prepare()
                                player.play()
                                audioSinkRetriesUsed = 0
                                postStatusNotification(
                                    getString(R.string.playback_message_skipped_title),
                                    getString(R.string.playback_message_skipped, reason),
                                )
                            }
                            PlaybackErrorPolicy.Action.STOP -> {
                                player.pause()
                                val text = if (consecutiveErrorCount > PlaybackErrorPolicy.MAX_SKIPS) {
                                    getString(R.string.playback_message_three_failed)
                                } else {
                                    reason
                                }
                                postStatusNotification(
                                    getString(R.string.playback_message_stopped_title),
                                    text,
                                )
                                consecutiveErrorCount = 0
                                audioSinkRetriesUsed = 0
                            }
                        }
                    }
                }
            }
        })
    }

    /** Rebuilds the player on the same item at the position saved before the error. */
    private fun retryCurrentTrackAt(player: ExoPlayer, positionMs: Long) {
        player.seekTo(positionMs.coerceAtLeast(0L))
        player.prepare()
        player.play()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        Log.d("PlaybackService", "onGetSession called from: ${controllerInfo.packageName}, session is null: ${mediaSession == null}")
        return mediaSession
    }

    override fun onUpdateNotification(session: MediaSession, startForeground: Boolean) {
        Log.d("PlaybackService", "onUpdateNotification startForeground: $startForeground")
        super.onUpdateNotification(session, startForeground)
    }

    // Browse clients (Android Auto / wear) re-query the library for every node
    // they open; a short TTL cache avoids re-scanning MediaStore per item.
    // Janitor edits stay fresh within 15s.
    private var autoSongsCache: List<Song>? = null
    private var autoSongsCacheAt = 0L
    private suspend fun getSongsForAuto(): List<Song> {
        val cached = autoSongsCache
        if (cached != null && System.currentTimeMillis() - autoSongsCacheAt < 15_000) return cached
        return musicRepository.getSongs(filterShortAudio = false).also {
            autoSongsCache = it
            autoSongsCacheAt = System.currentTimeMillis()
        }
    }

    private suspend fun loadCustomSmartPlaylists(): List<com.music.myusiq.domain.models.CustomSmartPlaylist> {
        return runCatching {
            DatabaseProvider.getDatabase(applicationContext).customSmartPlaylistDao().getAll()
        }.getOrDefault(emptyList())
    }

    private suspend fun evaluateCustomSmart(id: Long, allSongs: List<Song>): List<Song> {
        val rules = runCatching {
            DatabaseProvider.getDatabase(applicationContext).customSmartPlaylistDao().getById(id)
        }.getOrNull() ?: return emptyList()
        val plays = runCatching {
            musicRepository.getAllPlayCounts().associateBy({ it.songId }, { it.playCount })
        }.getOrDefault(emptyMap())
        val ratings = runCatching {
            DatabaseProvider.getDatabase(applicationContext).trackRatingDao()
                .getAll().associate { it.path to it.rating }
        }.getOrDefault(emptyMap())
        return SmartPlaylistEvaluator.evaluate(rules, allSongs, plays, ratings)
    }

    private fun createBrowsableMediaItem(
        id: String,
        title: String,
        type: Int,
        artworkUri: Uri? = null,
        subtitle: String? = null,
        extras: Bundle? = null
    ): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setMediaType(type)
            .setIsBrowsable(true)
            .setIsPlayable(false)

        artworkUri?.let { metadata.setArtworkUri(it) }
        extras?.let { metadata.setExtras(it) }

        return MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(metadata.build())
            .build()
    }

    private fun createPlayableMediaItem(
        id: String,
        title: String,
        subtitle: String? = null,
        artworkUri: Uri? = null,
        extras: Bundle? = null
    ): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)

        artworkUri?.let { metadata.setArtworkUri(it) }
        extras?.let { metadata.setExtras(it) }

        return MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(metadata.build())
            .build()
    }

    private suspend fun performSmartVoiceSearch(
        query: String,
        artist: String? = null,
        album: String? = null,
        title: String? = null,
        mediaFocus: String? = null,
        allSongs: List<Song>
    ): List<Song> {
        if (allSongs.isEmpty()) return emptyList()

        if (mediaFocus == MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE && !artist.isNullOrBlank()) {
            val artistMatches = allSongs.filter { it.artist.contains(artist, ignoreCase = true) }
            if (artistMatches.isNotEmpty()) return artistMatches
        }
        if (mediaFocus == MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE && !album.isNullOrBlank()) {
            val albumMatches = allSongs.filter { it.album.contains(album, ignoreCase = true) }
            if (albumMatches.isNotEmpty()) return albumMatches
        }
        if (mediaFocus == MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE && query.isNotBlank()) {
            val playlists = musicRepository.getPlaylistsWithTracks().firstOrNull() ?: emptyList()
            val match = playlists.find { it.playlist.name.contains(query, ignoreCase = true) }
            if (match != null) {
                val trackIds = match.tracks.map { it.id }.toSet()
                val playlistSongs = allSongs.filter { trackIds.contains(it.id.toString()) }
                if (playlistSongs.isNotEmpty()) return playlistSongs
            }
        }

        if (!artist.isNullOrBlank() || !album.isNullOrBlank() || !title.isNullOrBlank()) {
            val filtered = allSongs.filter { song ->
                val matchArtist = artist.isNullOrBlank() || song.artist.contains(artist, ignoreCase = true)
                val matchAlbum = album.isNullOrBlank() || song.album.contains(album, ignoreCase = true)
                val matchTitle = title.isNullOrBlank() || song.title.contains(title, ignoreCase = true)
                matchArtist && matchAlbum && matchTitle
            }
            if (filtered.isNotEmpty()) return filtered
        }

        val q = query.trim().lowercase()
        if (q.isBlank()) return allSongs

        if (q.contains("favorite")) {
            val favTracks = musicRepository.getFavoriteTracks().firstOrNull() ?: emptyList()
            val favIds = favTracks.map { it.id }.toSet()
            val favSongs = allSongs.filter { favIds.contains(it.id.toString()) }
            if (favSongs.isNotEmpty()) return favSongs
        }

        val exactTitleMatch = allSongs.filter { it.title.equals(q, ignoreCase = true) }
        if (exactTitleMatch.isNotEmpty()) return exactTitleMatch

        val exactArtistMatch = allSongs.filter { it.artist.equals(q, ignoreCase = true) }
        if (exactArtistMatch.isNotEmpty()) return exactArtistMatch

        val exactAlbumMatch = allSongs.filter { it.album.equals(q, ignoreCase = true) }
        if (exactAlbumMatch.isNotEmpty()) return exactAlbumMatch

        val cleanedQuery = q.replace(Regex("\\b(play|song|music|by|artist|album|on|myusiq|the|a|an)\\b"), "")
            .trim()
            .replace(Regex("\\s+"), " ")

        val targetQuery = if (cleanedQuery.isNotBlank()) cleanedQuery else q

        val substringMatches = allSongs.filter { song ->
            song.title.lowercase().contains(targetQuery) ||
            song.artist.lowercase().contains(targetQuery) ||
            song.album.lowercase().contains(targetQuery)
        }
        if (substringMatches.isNotEmpty()) return substringMatches

        val tokens = targetQuery.split(" ").filter { it.length > 2 }
        if (tokens.isNotEmpty()) {
            val tokenMatches = allSongs.filter { song ->
                tokens.any { token ->
                    song.title.lowercase().contains(token) ||
                    song.artist.lowercase().contains(token) ||
                    song.album.lowercase().contains(token)
                }
            }
            if (tokenMatches.isNotEmpty()) return tokenMatches
        }

        return emptyList()
    }

    /**
     * The media card was swiped away: stop the sound and leave the foreground,
     * so no silent service and no empty notification stay behind.
     */
    private fun handleNotificationDismissed() {
        Log.d("PlaybackService", "Notification dismissed: stopping playback")
        sleepTimer.cancel()
        cancelSleepFade()
        sessionPlayer().pause()
        abandonAudioFocus()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startWidgetUpdateTimer() {
        serviceScope.launch {
            while (true) {
                if (exoPlayer.isPlaying) {
                    updateWidgets()
                    // 1s cadence keeps the widget seekbar smooth while playing
                    delay(1000.milliseconds)
                } else {
                    // Idle: nothing to update; state changes re-trigger
                    // updateWidgets() directly from the player listeners.
                    delay(5000.milliseconds)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        Log.d("PlaybackService", "onStartCommand: action=$action")

        // Explicit control actions belong to this app's widgets and watch
        // listener. The service is exported for media buttons, so another app
        // could send the same action without the install token.
        if (com.music.myusiq.utils.InternalIntentGuard.isControlAction(action) &&
            !com.music.myusiq.utils.InternalIntentGuard.isAuthorized(this, intent)
        ) {
            Log.w("PlaybackService", "Ignoring unauthorized action: $action")
            stopSelf()
            return START_NOT_STICKY
        }

        if (DismissAction.shouldStopService(action)) {
            handleNotificationDismissed()
            return START_NOT_STICKY
        }
        if (action == ACTION_WEAR_COMMAND) {
            val path = intent.getStringExtra(EXTRA_WEAR_COMMAND_PATH)
            val payload = intent.getByteArrayExtra(EXTRA_WEAR_COMMAND_PAYLOAD)
            if (!path.isNullOrEmpty()) {
                handleWearCommand(path, payload)
            }
        }

        if (action == "android.media.action.MEDIA_PLAY_FROM_SEARCH") {
            handlePlayFromSearch(intent)
        }

        // The channel must exist before any startForeground, including a cold
        // process opened by a widget or Wear action.
        MediaCardNotificationProvider.ensureChannel(this)

        val nonPlaybackActions = action == "UPDATE_WIDGET" || action == "SHUFFLE" ||
            action == "REPEAT" || action == ACTION_WEAR_COMMAND
        if (nonPlaybackActions) {
            if (action != ACTION_WEAR_COMMAND) handleIntent(action) else updateWidgets()
            val player = sessionPlayer()
            if (!player.playWhenReady && !player.isPlaying &&
                player.playbackState != Player.STATE_BUFFERING &&
                !hasActiveSleepTimer()
            ) {
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }

        handleIntent(action)

        val playbackActions = action == "TOGGLE_PLAY_PAUSE" || action == "NEXT" || action == "PREV"
        if (playbackActions) {
            val player = sessionPlayer()
            if (!player.playWhenReady && !player.isPlaying &&
                player.playbackState != Player.STATE_BUFFERING &&
                !hasActiveSleepTimer()
            ) {
                // A pause or next command on an empty queue must not leave a
                // silent foreground service behind. When playing, Media3's
                // notification provider promotes the rich media card on its
                // own; building a bare NotificationCompat with the media id
                // would overwrite the rich card's controls and artwork (M1).
                stopSelf(startId)
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /** H8: a running sleep timer keeps the idle service alive. */
    private fun hasActiveSleepTimer(): Boolean =
        serviceSleepJob?.isActive == true || SleepTimerState.secondsLeft.value != null

    override fun onBind(intent: Intent?): IBinder? {
        return super.onBind(intent)
    }

    private fun updateWidgets() {
        // Widget state must follow the SESSION player (CastPlayer while casting,
        // local engine otherwise) so the widget never goes stale during Cast
        val sessionPlayer = mediaSession?.player ?: exoPlayer
        val currentItem = sessionPlayer.currentMediaItem
        val isPlaying = sessionPlayer.isPlaying
        val position = sessionPlayer.currentPosition
        
        Log.d("PlaybackService", "updateWidgets: item=${currentItem?.mediaId}, isPlaying=$isPlaying")

        val song = currentItem?.let { item ->
            val metadata = item.mediaMetadata
            val extras = metadata.extras
            if (extras != null && extras.containsKey("id")) {
                Song(
                    id = extras.getLong("id"),
                    title = metadata.title?.toString() ?: "",
                    artist = metadata.artist?.toString() ?: "",
                    path = extras.getString("path") ?: "",
                    duration = extras.getInt("duration"),
                    albumId = extras.getLong("albumId"),
                    album = metadata.albumTitle?.toString() ?: ""
                )
            } else {
                Log.w("PlaybackService", "updateWidgets: item has no extras or ID")
                null
            }
        }
        
        val shuffleOn = sessionPlayer.shuffleModeEnabled
        val now = android.os.SystemClock.elapsedRealtime()
        val signature = buildString {
            append(song?.id).append('|').append(song?.title).append('|').append(song?.artist)
            append('|').append(song?.path).append('|').append(song?.albumId)
            append('|').append(isPlaying).append('|').append(shuffleOn)
        }
        val stateChanged = signature != lastWidgetSnapshotSignature
        // Kept so a theme switch can repaint the widgets without a playback
        // update, even when this service is not running any more. The seekbar
        // updates once a second, but the persisted snapshot only needs to be
        // rewritten when the track/state changes or every 15 s (M27).
        if (stateChanged || now - lastWidgetSnapshotSavedAt >= WIDGET_SNAPSHOT_RESAVE_MS) {
            WidgetSnapshotStore.save(applicationContext, song, isPlaying, position, shuffleOn)
            lastWidgetSnapshotSignature = signature
            lastWidgetSnapshotSavedAt = now
        }
        MyusiqWidgetProvider.updateAllWidgets(applicationContext, song, isPlaying, position, shuffleOn)
        MyusiqSolidWidgetProvider.updateAllWidgets(applicationContext, song, isPlaying, position, shuffleOn)
        // Wear sync already throttles by state signature; skip the call (and
        // its Main-thread player read) on unchanged ticks as well (M27).
        if (stateChanged || now - lastWearSyncAtMs >= WearSyncPolicy.POSITION_RESYNC_MS) {
            lastWearSyncAtMs = now
            syncStateToWearables()
        }
    }

    private fun refreshAudioSettings() {
        BalanceMonoStore.load(this)
        com.music.myusiq.audio.ParametricEqStore.load(this)
        applyReverbPreset(MyusiqPrefs.reverbPreset(this))
        applyPlaybackTuning()
    }

    /** Applies a settings change to a running session, not only to the next track. */
    private fun refreshLiveAudioSettings() {
        refreshAudioSettings()
        if (!MyusiqPrefs.isDuckingEnabled(this) && duckingFactor != 1.0f) {
            duckingFactor = 1.0f
            updateAllPlayersVolume()
        }
        refreshReplayGainForCurrentTrack()
        startPlaybackMonitoring()
    }

    private fun refreshReplayGainForCurrentTrack() {
        if (!MyusiqPrefs.isReplayGainEnabled(this)) {
            setReplayGain(playerA, 1.0f)
            setReplayGain(playerB, 1.0f)
            updateAllPlayersVolume()
            return
        }
        val target = exoPlayer
        val mediaItem = target.currentMediaItem
        val currentPath = mediaItem?.mediaMetadata?.extras?.getString("path").orEmpty()
        if (currentPath.isBlank()) return
        val currentSongId = mediaItem?.mediaMetadata?.extras?.getLong("id") ?: 0L
        serviceScope.launch(Dispatchers.IO) {
            val factor = ReplayGainUtil.getVolumeFactorForFile(currentPath, true) {
                if (currentSongId > 0L) {
                    try {
                        musicRepository.getTrackByIdSync(currentSongId.toString())?.waveformAmplitudes
                    } catch (_: Exception) {
                        null
                    }
                } else null
            }
            withContext(Dispatchers.Main) {
                if (target !== exoPlayer) return@withContext
                setReplayGain(target, factor)
                if (crossfadeAnimator?.isRunning != true &&
                    volumeAnimatorA?.isRunning != true &&
                    volumeAnimatorB?.isRunning != true
                ) {
                    target.volume = 1.0f * duckingFactor * factor
                }
            }
        }
    }

    /**
     * Applies skip silence and pitch to both engines. The current speed is
     * kept, so changing the pitch never changes the speed.
     */
    private fun applyPlaybackTuning() {
        val tuning = PlaybackTuning.resolve(
            speed = exoPlayer.playbackParameters.speed,
            pitch = MyusiqPrefs.playbackPitch(this),
            skipSilence = MyusiqPrefs.skipSilenceEnabled(this),
        )
        val skip = tuning.skipSilence
        val speed = tuning.speed
        val pitch = tuning.pitch
        val params = PlaybackParameters(speed, pitch)
        for (player in listOf(playerA, playerB)) {
            player.setSkipSilenceEnabled(skip)
            player.playbackParameters = params
        }
    }

    /** Gives the incoming crossfade engine the outgoing speed, pitch and skip silence. */
    private fun copyPlaybackTuning(from: ExoPlayer, to: ExoPlayer) {
        to.setSkipSilenceEnabled(from.skipSilenceEnabled)
        to.playbackParameters = from.playbackParameters
    }

    private fun applyReverbPreset(preset: Int) {
        try {
            if (presetReverb == null) {
                presetReverb = PresetReverb(1, 0)
            }
            presetReverb?.preset = preset.toShort()
            presetReverb?.enabled = preset != 0
            
            playerA.setAuxEffectInfo(PlaybackParams().let {
                AuxEffectInfo(presetReverb?.id ?: 0, 1.0f)
            })
            playerB.setAuxEffectInfo(PlaybackParams().let {
                AuxEffectInfo(presetReverb?.id ?: 0, 1.0f)
           })
        } catch (e: Exception) {
            Log.e("PlaybackService", "Error applying reverb", e)
        }
    }
    
    private fun cancelStopAfterTrackFade() {
        if (playerA === exoPlayer) volumeAnimatorA?.cancel() else volumeAnimatorB?.cancel()
        exoPlayer.volume = 1.0f * duckingFactor * replayGainOf(exoPlayer)
    }
    
    /**
     * The queue played its last track. Say so, then let the service leave the
     * foreground after a short delay, so the media card is not left for ever
     * on a finished queue.
     */
    private fun onQueueEnded() {
        endOfQueueJob?.cancel()
        postStatusNotification(
            getString(R.string.playback_message_finished_title),
            getString(R.string.playback_message_finished),
        )
        endOfQueueJob = serviceScope.launch {
            delay(3_000)
            if (exoPlayer.playbackState == Player.STATE_ENDED && !exoPlayer.isPlaying) {
                exoPlayer.pause()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    /** Creates the low-importance channel once, then returns its id. */
    private fun statusChannelId(): String {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_PLAYBACK_STATUS) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_PLAYBACK_STATUS,
                    getString(R.string.playback_status_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = getString(R.string.playback_status_channel_desc)
                },
            )
        }
        return CHANNEL_PLAYBACK_STATUS
    }

    private var lastStatusKey: String? = null
    private var lastStatusPostAt = 0L

    /** A short, auto-cancelling message in the shade, not in the media card. */
    private fun postStatusNotification(title: String, text: String) {
        try {
            // Collapse a burst of identical status messages so Android's
            // notification rate limiter never drops a meaningful update.
            val now = android.os.SystemClock.elapsedRealtime()
            val key = "$title|$text"
            if (key == lastStatusKey && now - lastStatusPostAt < 2_000L) return
            lastStatusKey = key
            lastStatusPostAt = now
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val openApp = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pending = PendingIntent.getActivity(
                this,
                STATUS_NOTIFICATION_ID,
                openApp,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(this, statusChannelId())
                .setSmallIcon(R.drawable.ic_music_note_2)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(pending)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
            manager.notify(STATUS_NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Log.w("PlaybackService", "Could not post a playback message", e)
        }
    }

    private fun startSleepFade() {
        isFadingForSleep = true
        if (sessionPlayer() === exoPlayer) {
            fadeOut(exoPlayer, 60000L) // 1 minute fade out
        }
    }

    private fun cancelSleepFade() = cleanupSleepFade()

    /** Clears the sleep fade and puts both engine volumes back. */
    private fun cleanupSleepFade() {
        isFadingForSleep = false
        volumeAnimatorA?.cancel()
        volumeAnimatorB?.cancel()
        for (player in listOf(playerA, playerB)) {
            player.volume = 1.0f * duckingFactor * replayGainOf(player)
        }
    }

    /** Applies one of the sleep timer end modes and arms the fade monitor. */
    private fun applySleepEndMode(mode: SleepEndMode) {
        sleepEndMode = mode
        stopAfterCurrentTrack = mode == SleepEndMode.TRACK
        sleepStopAtNextTransition = false
        if (mode == SleepEndMode.OFF) {
            cancelStopAfterTrackFade()
        } else {
            isFadingForStopAfterTrack = false
            startPlaybackMonitoring()
        }
    }

    /**
     * Countdown sleep timer owned by the service, so a timer set from the Wear
     * app keeps running when the phone screen is closed. The in-app timer in
     * the view model uses the same fade command.
     */
    private fun startServiceSleepTimer(minutes: Int) {
        serviceSleepJob?.cancel()
        val total = minutes.coerceIn(1, 600) * 60
        SleepTimerState.set(total)
        serviceSleepJob = serviceScope.launch {
            var seconds = total
            var faded = false
            while (seconds > 0) {
                if (seconds == 60 && !faded) {
                    faded = true
                    startSleepFade()
                }
                delay(1000)
                seconds--
                SleepTimerState.set(seconds.coerceAtLeast(0))
            }
            SleepTimerState.set(null)
            cancelSleepFade()
            if (exoPlayer.isPlaying) exoPlayer.pause()
        }
    }

    private fun cancelServiceSleepTimer() {
        serviceSleepJob?.cancel()
        serviceSleepJob = null
        SleepTimerState.set(null)
        cancelSleepFade()
    }

    /** Last countdown value drawn on the notification and widgets. */
    private var lastSleepShown: Int? = null

    /**
     * Redraws the notification and widgets from [SleepTimerState]. Every tick
     * in the last minute, every 15 s before that, and always on start, restart
     * and stop, so the surfaces stay light on the battery.
     */
    private fun refreshSleepTimerSurfaces(seconds: Int?) {
        val prev = lastSleepShown
        val due = prev == null || seconds == null ||
            seconds > prev || seconds % 15 == 0 ||
            (seconds <= 60 && seconds % 5 == 0)
        if (!due) return
        lastSleepShown = seconds
        runCatching { updateWidgets() }
        // Media3 redraws the media card when the session custom layout is
        // set again, so the timer text follows the countdown there too.
        runCatching { mediaSession?.let { it.setCustomLayout(it.customLayout) } }
    }

    private fun refreshCurrentMediaItemMetadata() {
        if (exoPlayer.currentMediaItem == null) return
            
        // Trigger a fake transition or metadata update
        isUpdatingMetadataInPlace = true
        // ... update session metadata ...
        isUpdatingMetadataInPlace = false
    }

    private var trackingJob: Job? = null
    private fun startTrackingJob() {
        trackingJob?.cancel()
        // Capture this job in a local variable. The old loop read the shared
        // trackingJob field, so a new track could make an old loop keep going
        // and record a duplicate play/scrobble.
        val job = serviceScope.launch {
            // Player access MUST be on main thread. Use the session player so
            // Cast playback is tracked the same as local playback.
            val item = withContext(Dispatchers.Main) { sessionPlayer().currentMediaItem }
            val duration = withContext(Dispatchers.Main) { sessionPlayer().duration }

            // "Now playing" submission for connected scrobbling services
            val scrobbleMeta = item?.mediaMetadata?.let { md ->
                val title = md.title?.toString().orEmpty()
                val artist = md.artist?.toString().orEmpty()
                if (title.isNotBlank() && artist.isNotBlank()) {
                    com.music.myusiq.utils.ScrobbleManager.ScrobbleMeta(
                        title = title,
                        artist = artist,
                        album = md.albumTitle?.toString().orEmpty(),
                        durationMs = if (duration > 0) duration else 0L,
                    )
                } else null
            }
            if (scrobbleMeta != null) {
                withContext(Dispatchers.IO) {
                    com.music.myusiq.utils.ScrobbleManager.submitNowPlaying(applicationContext, scrobbleMeta)
                }
            }

            // A play is counted at half the track or 30 s, whichever comes
            // first. The wait uses the real position, so a paused track does
            // not age into a play.
            val currentSong = withContext(Dispatchers.IO) {
                item?.mediaId?.let { musicRepository.getTrackByIdSync(it) }
            }
            if (currentSong != null) {
                val playThresholdMs = if (duration > 0) minOf(30_000L, duration / 2) else 30_000L
                while (isActive) {
                    delay(1_000)
                    val position = withContext(Dispatchers.Main) {
                        val player = sessionPlayer()
                        if (player.isPlaying) player.currentPosition else -1L
                    }
                    if (position >= playThresholdMs) {
                        withContext(Dispatchers.IO) {
                            songHistoryDao.insertPlayEvent(SongHistory(
                                songId = currentSong.id,
                                title = currentSong.title,
                                artist = currentSong.artist,
                                durationMs = if (duration > 0) duration else 0L,
                                timestamp = System.currentTimeMillis()
                            ))
                            // Keep the history table small, at most once a day.
                            val now = System.currentTimeMillis()
                            if (now - lastHistoryPrune > 24L * 60 * 60 * 1000) {
                                lastHistoryPrune = now
                                songHistoryDao.pruneBefore(now - 365L * 24 * 60 * 60 * 1000)
                            }
                        }
                        break
                    }
                }
            }

            // Scrobble once the audioscrobbler threshold is met: half the
            // track or 4 minutes, whichever is shorter. Skips/pauses before
            // the threshold leave the loop (cancelled on transition).
            if (scrobbleMeta != null && isActive &&
                com.music.myusiq.utils.ScrobbleManager.anyProviderEnabled(applicationContext)
            ) {
                val thresholdMs = if (duration > 0) minOf(240_000L, duration / 2) else 240_000L
                while (isActive) {
                    delay(2_000)
                    val position = withContext(Dispatchers.Main) {
                        val player = sessionPlayer()
                        if (player.isPlaying) player.currentPosition else -1L
                    }
                    if (position >= thresholdMs) {
                        withContext(Dispatchers.IO) {
                            com.music.myusiq.utils.ScrobbleManager.submitScrobble(applicationContext, scrobbleMeta)
                        }
                        break
                    }
                }
            }
        }
        trackingJob = job
    }

    private suspend fun loadSavedQueueData(): MediaSession.MediaItemsWithStartPosition? {
        val savedQueuePaths = persistence.getSavedQueuePaths()
        val lastPath = persistence.lastSongPath.firstOrNull()
        val lastPos = persistence.lastPosition.firstOrNull() ?: 0L

        val allSongs = musicRepository.getSongs(filterShortAudio = false)
        if (allSongs.isEmpty()) return null

        val restoredQueue = mutableListOf<MediaItem>()

        if (savedQueuePaths.isNotEmpty()) {
            for (path in savedQueuePaths) {
                val normSaved = PlatformUtils.normalizePath(path)
                var found = allSongs.find { PlatformUtils.normalizePath(it.path) == normSaved }

                if (found == null) {
                    val fileName = File(path).name
                    found = allSongs.find { File(it.path).name == fileName }
                }

                found?.let { restoredQueue.add(it.toMediaItem()) }
            }
        }

        var startIndex = 0
        if (lastPath != null && restoredQueue.isNotEmpty()) {
            val normLast = PlatformUtils.normalizePath(lastPath)
            val idx = restoredQueue.indexOfFirst {
                it.mediaMetadata.extras?.getString("path")?.let { p -> PlatformUtils.normalizePath(p) } == normLast
            }
            if (idx != -1) {
                startIndex = idx
            } else {
                val lastFileName = File(lastPath).name
                val idx2 = restoredQueue.indexOfFirst {
                    it.mediaMetadata.extras?.getString("path")?.let { p -> File(p).name } == lastFileName
                }
                if (idx2 != -1) startIndex = idx2
            }
        }

        // Fallback: If saved queue was empty or unmatched, but we have allSongs
        if (restoredQueue.isEmpty() && allSongs.isNotEmpty()) {
            allSongs.forEach { restoredQueue.add(it.toMediaItem()) }
            if (lastPath != null) {
                val normLast = PlatformUtils.normalizePath(lastPath)
                val idx = restoredQueue.indexOfFirst {
                    it.mediaMetadata.extras?.getString("path")?.let { p -> PlatformUtils.normalizePath(p) } == normLast
                }
                if (idx != -1) {
                    startIndex = idx
                } else {
                    val lastFileName = File(lastPath).name
                    val idx2 = restoredQueue.indexOfFirst {
                        it.mediaMetadata.extras?.getString("path")?.let { p -> File(p).name } == lastFileName
                    }
                    if (idx2 != -1) startIndex = idx2
                }
            }
        }

        // Window large queues to prevent OutOfMemoryError in ExoPlayer & MediaSession
        val maxQueueSize = 1000
        val finalQueue: List<MediaItem>
        val finalStartIndex: Int

        if (restoredQueue.size > maxQueueSize) {
            val halfWindow = maxQueueSize / 2
            val winStart = (startIndex - halfWindow).coerceAtLeast(0)
            val winEnd = (startIndex + halfWindow).coerceAtMost(restoredQueue.size)
            finalQueue = restoredQueue.subList(winStart, winEnd)
            finalStartIndex = startIndex - winStart
        } else {
            finalQueue = restoredQueue
            finalStartIndex = startIndex
        }

        return if (finalQueue.isNotEmpty()) {
            MediaSession.MediaItemsWithStartPosition(finalQueue, finalStartIndex, lastPos)
        } else null
    }

    private fun savePlaybackState() {
        serviceScope.launch(Dispatchers.Main) {
            // Cast playback runs through the session's CastPlayer; reading the
            // local ExoPlayer here would persist the stale local queue/position.
            val player = sessionPlayer()
            val song = player.currentMediaItem
            val pos = player.currentPosition
            val queueCount = player.mediaItemCount
            val queuePaths = mutableListOf<String>()
            for (i in 0 until queueCount) {
                val item = player.getMediaItemAt(i)
                val path = item.mediaMetadata.extras?.getString("path")
                    ?: item.requestMetadata.mediaUri?.path
                    ?: item.localConfiguration?.uri?.path
                if (!path.isNullOrBlank()) {
                    queuePaths.add(path)
                }
            }

            val currentPath = song?.mediaMetadata?.extras?.getString("path")
                ?: song?.requestMetadata?.mediaUri?.path
                ?: song?.localConfiguration?.uri?.path

            withContext(Dispatchers.IO) {
                if (!currentPath.isNullOrBlank()) {
                    persistence.saveLastSongPath(currentPath)
                    persistence.saveLastPosition(pos)
                }
                if (queuePaths.isNotEmpty()) {
                    persistence.saveCurrentQueue(queuePaths)
                }
            }
        }
    }

    private data class SavedPlaybackSnapshot(
        val currentPath: String,
        val positionMs: Long,
        val queuePaths: List<String>,
    )

    /** Reads player state on the main thread without dispatching back to it. */
    private fun capturePlaybackSnapshot(): SavedPlaybackSnapshot? {
        val player = sessionPlayer()
        val item = player.currentMediaItem
        val currentPath = item?.mediaMetadata?.extras?.getString("path")
            ?: item?.requestMetadata?.mediaUri?.path
            ?: item?.localConfiguration?.uri?.path
        if (currentPath.isNullOrBlank()) return null
        val paths = mutableListOf<String>()
        for (i in 0 until player.mediaItemCount) {
            val mediaItem = player.getMediaItemAt(i)
            val path = mediaItem.mediaMetadata.extras?.getString("path")
                ?: mediaItem.requestMetadata.mediaUri?.path
                ?: mediaItem.localConfiguration?.uri?.path
            if (!path.isNullOrBlank()) paths.add(path)
        }
        return SavedPlaybackSnapshot(currentPath, player.currentPosition.toLong(), paths)
    }

    private suspend fun persistPlaybackSnapshot(snapshot: SavedPlaybackSnapshot) {
        withContext(Dispatchers.IO) {
            persistence.saveLastSongPath(snapshot.currentPath)
            persistence.saveLastPosition(snapshot.positionMs)
            // A controller window is at most 1000 items. Do not overwrite a
            // larger logical queue that the ViewModel saved.
            if (snapshot.queuePaths.isNotEmpty() && snapshot.queuePaths.size <= QueueWindow.MAX_SIZE) {
                persistence.saveCurrentQueue(snapshot.queuePaths)
            }
        }
    }

    private fun restorePlaybackState() {
        serviceScope.launch {
            val restoredData = loadSavedQueueData()
            if (restoredData != null) {
                withContext(Dispatchers.Main) {
                    if (playerA.mediaItemCount == 0 && playerB.mediaItemCount == 0) {
                        pendingStartPositionMs = restoredData.startPositionMs.coerceAtLeast(0L)
                        playerA.setMediaItems(restoredData.mediaItems, restoredData.startIndex, restoredData.startPositionMs)
                        playerA.playWhenReady = false
                        playerA.prepare()
                        activePlayerReference = WeakReference(playerA)
                        updateLocalEngine(playerA)
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        // The timer cannot outlive the player: clear the shared countdown too.
        sleepTimer.cancel()
        endOfQueueJob?.cancel()
        if (activeInstance?.get() === this) activeInstance = null
        // Snapshot on the main thread first, then write on IO. The old code
        // dispatched to Main inside a blocking bridge, which deadlocked until
        // the timeout and lost the last playback state.
        val snapshot = runCatching { capturePlaybackSnapshot() }.getOrNull()
        if (snapshot != null) {
            // M21: write off the main thread; onDestroy must not block for up
            // to 2 seconds waiting on storage.
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    withTimeoutOrNull(2_000) { persistPlaybackSnapshot(snapshot) }
                } catch (e: Exception) {
                    Log.w("PlaybackService", "Could not save the position on destroy", e)
                }
            }
        }
        mediaNotificationProvider?.release()
        mediaNotificationProvider = null
        cancelCarExitFocusRetry()
        abandonAudioFocus()
        positionSaveJob?.cancel()
        serviceScope.cancel()
        trackingJob?.cancel()
        playbackMonitorJob?.cancel()
        playerA.release()
        playerB.release()
        // The effects chain belongs to the service, not to a screen, so it
        // is released here and not only in the ViewModel.
        EqualizerManager.release()
        mediaSession?.release()
        try {
            audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        } catch (e: Exception) {
            Log.w("PlaybackService", "AudioDeviceCallback not registered or already unregistered", e)
        }
        try {
            unregisterReceiver(bluetoothReceiver)
        } catch (e: Exception) {
            Log.w("PlaybackService", "Bluetooth receiver not registered or already unregistered", e)
        }
        super.onDestroy()
    }

    /** The app itself, or a system controller such as Android Auto or the media button handler. */
    private fun isTrustedController(controller: MediaSession.ControllerInfo): Boolean =
        controller.packageName == packageName || controller.isTrusted

    fun handleWearCommand(path: String, payload: ByteArray? = null) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // H8: onStartCommand runs on Main; apply the command before the
            // idle check so a cold Wear action is not dropped by stopSelf.
            wearSync.handleCommandImmediate(path, payload)
        } else {
            wearSync.handleCommand(path, payload)
        }
    }

    fun syncStateToWearables() {
        wearSync.syncState()
    }

    // Direct controls for other components. Route to the SESSION player so
    // widget/external commands follow CastPlayer while casting.
    fun togglePlayPause() {
        val player = mediaSession?.player ?: exoPlayer
        if (player.isPlaying) {
            // The user asked for this pause, so a later focus gain must not
            // start the music again.
            pausedForFocusLoss = false
            cancelCarExitFocusRetry()
            player.pause()
        } else {
            if (requestAudioFocus()) {
                pausedForFocusLoss = false
                cancelCarExitFocusRetry()
                player.play()
            }
        }
    }
    
    fun playNextSong() {
        val player = mediaSession?.player ?: exoPlayer
        if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            player.prepare()
            if (requestAudioFocus()) {
                player.play()
            }
        }
    }
    
    fun playPreviousSong() {
        val player = mediaSession?.player ?: exoPlayer
        if (player.hasPreviousMediaItem()) {
            player.seekToPreviousMediaItem()
            player.prepare()
            if (requestAudioFocus()) {
                player.play()
            }
        }
    }

    fun handleIntent(action: String?) {
        Log.d("PlaybackService", "handleIntent: $action, hasNext=${exoPlayer.hasNextMediaItem()}, hasPrev=${exoPlayer.hasPreviousMediaItem()}")
        when (action) {
            "TOGGLE_PLAY_PAUSE" -> {
                togglePlayPause()
            }
            "NEXT" -> {
                playNextSong()
            }
            "PREV" -> {
                playPreviousSong()
            }
            "REPEAT" -> {
                val next = when (currentRepeatState) {
                    RepeatState.OFF -> RepeatState.ALL
                    RepeatState.ALL -> RepeatState.ONE
                    else -> RepeatState.OFF
                }
                currentRepeatState = next
            }
            "SHUFFLE" -> {
                val player = sessionPlayer()
                val enabled = !player.shuffleModeEnabled
                player.shuffleModeEnabled = enabled
                playerA.shuffleModeEnabled = enabled
                playerB.shuffleModeEnabled = enabled
            }
            "STOP" -> {
                // A stop is a stop: no sleep timer, fade, focus hold or
                // foreground notification may survive it. Act on the session
                // player so a Cast session stops too.
                sleepTimer.cancel()
                cancelSleepFade()
                serviceSleepJob?.cancel()
                serviceSleepJob = null
                SleepTimerState.set(null)
                pausedForFocusLoss = false
                sessionPlayer().pause()
                abandonAudioFocus()
                stopForeground(STOP_FOREGROUND_REMOVE)
            }
        }
        updateWidgets()
    }

    /** Handles assistants that send a raw service intent instead of going
     *  through the MediaSession (Media3 covers the session path via
     *  onAddMediaItems; this covers the rest). */
    private fun handlePlayFromSearch(intent: Intent?) {
        val extras = intent?.extras ?: return
        val query = extras.getString("query")
            ?: extras.getString(android.app.SearchManager.QUERY).orEmpty()
        val focus = extras.getString(MediaStore.EXTRA_MEDIA_FOCUS)
        if (query.isBlank() && focus.isNullOrBlank()) return
        serviceScope.launch(Dispatchers.IO) {
            try {
                val allSongs = getSongsForAuto()
                val results = performSmartVoiceSearch(
                    query = query,
                    artist = extras.getString(MediaStore.EXTRA_MEDIA_ARTIST),
                    album = extras.getString(MediaStore.EXTRA_MEDIA_ALBUM),
                    title = extras.getString(MediaStore.EXTRA_MEDIA_TITLE),
                    mediaFocus = focus,
                    allSongs = allSongs
                )
                if (results.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        if (requestAudioFocus()) {
                            val items = results.map { it.toMediaItem() }
                            playerA.stop()
                            playerA.clearMediaItems()
                            playerA.setMediaItems(items, 0, 0)
                            updateLocalEngine(playerA)
                            playerA.prepare()
                            playerA.play()
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("PlaybackService", "MEDIA_PLAY_FROM_SEARCH failed", e)
            }
        }
    }

}
