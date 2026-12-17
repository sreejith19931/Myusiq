package com.music.myusiq.service

/**
 * Custom session commands the app's own screens send to [PlaybackService].
 *
 * Media3 rejects a custom command with ERROR_NOT_SUPPORTED unless the action
 * was advertised in the session's onConnect result. Keeping the list here
 * makes the advertised commands and the settings senders share one source,
 * so a live setting (pitch, skip silence, ...) cannot silently stop sending.
 */
object PlaybackSessionCommands {
    const val ACTION_REFRESH_SETTINGS = "REFRESH_SETTINGS"

    /** Actions available only to the app itself and trusted system controllers. */
    val TRUSTED_CUSTOM_ACTIONS: List<String> = listOf(
        "ACTION_TOGGLE_FAVORITE",
        "ACTION_TOGGLE_SHUFFLE",
        "ACTION_TOGGLE_REPEAT",
        "ACTION_CYCLE_EQ",
        "GET_AUDIO_SESSION_ID",
        "SET_REVERB",
        ACTION_REFRESH_SETTINGS,
        "SET_STOP_AFTER_CURRENT",
        "SET_SLEEP_END_MODE",
        "CANCEL_SLEEP_TIMER",
        "START_SLEEP_TIMER",
        "SET_SLEEP_TIMER",
        "START_SLEEP_FADE",
        "CANCEL_SLEEP_FADE",
        "SET_METADATA_UPDATING",
        "REFRESH_CURRENT_METADATA",
    )
}
