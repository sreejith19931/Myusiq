package com.music.myusiq.utils

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared state of the sideload update download.
 *
 * It lives in memory on purpose: a new app start always begins at [Phase.IDLE],
 * so a stuck "downloading" state cannot survive a restart. The worker owns the
 * transition out of [Phase.DOWNLOADING]; the UI only reads it.
 */
object UpdateDownloadState {

    enum class Phase {
        IDLE,
        DOWNLOADING,
        HANDED_TO_INSTALLER,
        FAILED,
    }

    private val _phase = MutableStateFlow(Phase.IDLE)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    fun set(phase: Phase) {
        _phase.value = phase
    }

    fun isDownloading(): Boolean = _phase.value == Phase.DOWNLOADING

    /** Clears the download state so the next check starts clean. */
    fun reset() {
        _phase.value = Phase.IDLE
    }
}
