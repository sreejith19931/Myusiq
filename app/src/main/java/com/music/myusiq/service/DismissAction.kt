package com.music.myusiq.service

/**
 * The intent action that the media notification sends when the user swipes it
 * away. Playback stops and the service leaves the foreground, so a dismissed
 * card cannot leave a silent service running.
 */
object DismissAction {

    const val ACTION = "com.music.myusiq.action.NOTIFICATION_DISMISSED"

    fun shouldStopService(action: String?): Boolean = action == ACTION
}
