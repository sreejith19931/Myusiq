package com.music.myusiq.utils

import kotlin.math.abs

/**
 * I6: timing rules for the player position tick.
 *
 * The old loop woke the main thread every 32 ms, even when paused or when the
 * app was in the background. Position is now polled with a throttled tick;
 * seek/play transitions still call [com.music.myusiq.ui.viewmodels.PlaybackViewModel.syncServiceStateWithLiveData]
 * from the Media3 Player.Listener callbacks, so the UI reacts at once without a
 * fast spin loop.
 */
object ProgressTickPolicy {

    /** While music plays and the screen is visible: four ticks a second. */
    const val ACTIVE_INTERVAL_MS = 250L

    /** While paused or stopped: only check for an external change. */
    const val IDLE_INTERVAL_MS = 500L

    /** App not visible: keep position saving alive at a low rate. */
    const val BACKGROUND_INTERVAL_MS = 1_000L

    /** How many ms a persisted position must move before writing again. */
    const val SAVE_DELTA_MS = 5_000

    fun tickIntervalMs(isPlaying: Boolean, uiVisible: Boolean): Long = when {
        !uiVisible -> BACKGROUND_INTERVAL_MS
        !isPlaying -> IDLE_INTERVAL_MS
        else -> ACTIVE_INTERVAL_MS
    }

    /** StateFlow updates only matter when playback runs and a screen can see them. */
    fun shouldPublishUi(isPlaying: Boolean, uiVisible: Boolean): Boolean =
        isPlaying && uiVisible

    /** Persistence still runs in the background, just no more often than the delta. */
    fun shouldPersistPosition(previousMs: Int, currentMs: Int, minDeltaMs: Int = SAVE_DELTA_MS): Boolean =
        previousMs < 0 || abs(currentMs - previousMs) > minDeltaMs
}
