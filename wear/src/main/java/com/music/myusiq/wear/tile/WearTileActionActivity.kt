package com.music.myusiq.wear.tile

import android.app.Activity
import android.os.Bundle
import com.music.myusiq.wear.surface.WearCommandSender

/**
 * Invisible target of the tile tap. It forwards play/pause to the phone and
 * closes at once, so tapping the tile does not open the app screen.
 */
class WearTileActionActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getStringExtra(EXTRA_ACTION) == ACTION_PLAY_PAUSE) {
            WearCommandSender.sendPlayPause(applicationContext)
        }
        finish()
    }

    companion object {
        const val EXTRA_ACTION = "wear_tile_action"
        const val ACTION_PLAY_PAUSE = "play_pause"
    }
}
