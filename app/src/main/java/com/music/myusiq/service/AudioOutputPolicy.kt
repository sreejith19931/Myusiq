package com.music.myusiq.service

/**
 * What Myusiq does when the sound output goes away, for example when the
 * headphones are pulled out or a Bluetooth speaker disconnects.
 *
 * The one hard rule: a lost output must never start playback. Starting the
 * music on the phone speaker after the headphones are gone is the bug this
 * fixes. With "stop on unplug" off the music pauses and keeps its place; with
 * it on the music also gives the sound focus back to the other apps.
 *
 * No Android types here, so a plain JVM test covers every case.
 */
object AudioOutputPolicy {

    enum class Action {
        /** Playback was already paused, so there is nothing to do. */
        NONE,

        /** Pause and keep the position and the sound focus. */
        PAUSE,

        /** Pause, keep the position, and let another app take the sound. */
        PAUSE_AND_RELEASE_FOCUS,
    }

    fun onOutputLost(stopOnUnplug: Boolean, isPlaying: Boolean): Action = when {
        !isPlaying -> Action.NONE
        stopOnUnplug -> Action.PAUSE_AND_RELEASE_FOCUS
        else -> Action.PAUSE
    }

    /** A lost output never starts playback, whatever the settings say. */
    fun mayStartPlayback(): Boolean = false

    /** True only for a Bluetooth device whose major class is audio/video. */
    fun isBluetoothAudioMajorClass(majorClass: Int?): Boolean = majorClass == 0x0400
}
