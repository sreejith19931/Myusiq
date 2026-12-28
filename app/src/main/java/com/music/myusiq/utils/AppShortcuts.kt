package com.music.myusiq.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.music.myusiq.R
import com.music.myusiq.ui.MainActivity

/**
 * Publishes the launcher long-press shortcuts at runtime so every shortcut
 * intent carries this install's internal action token.
 *
 * The old static shortcuts.xml intents were unsigned. MainActivity is
 * exported, so another app could replay those URIs against the running
 * activity. Launcher attribution (launchedFromPackage/referrer) is only valid
 * for the first launch, so it cannot authenticate a warm onNewIntent().
 */
object AppShortcuts {

    private const val ID_PLAY = "play_pause"
    private const val ID_SHUFFLE = "shuffle_all"
    private const val URI_PLAY = "myusiq://action/play"
    private const val URI_SHUFFLE = "myusiq://action/shuffle_all"

    fun publish(context: Context) {
        try {
            val app = context.applicationContext
            val shortcuts = listOf(
                shortcut(app, ID_PLAY, R.string.shortcut_play, R.drawable.ic_play, URI_PLAY),
                shortcut(app, ID_SHUFFLE, R.string.shortcut_shuffle, R.drawable.ic_shuffle, URI_SHUFFLE),
            )
            ShortcutManagerCompat.setDynamicShortcuts(app, shortcuts)
        } catch (_: Exception) {
            // A launcher that does not support dynamic shortcuts must not
            // crash app start; the shortcuts simply stay unavailable.
        }
    }

    fun shortcutIds(): List<String> = listOf(ID_PLAY, ID_SHUFFLE)

    private fun shortcut(
        context: Context,
        id: String,
        labelRes: Int,
        iconRes: Int,
        uri: String,
    ): ShortcutInfoCompat {
        val intent = InternalIntentGuard.sign(
            context,
            Intent(Intent.ACTION_VIEW).apply {
                setClassName(context.packageName, MainActivity::class.java.name)
                data = Uri.parse(uri)
            },
        )
        val label = context.getString(labelRes)
        return ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(IconCompat.createWithResource(context, iconRes))
            .setIntent(intent)
            .build()
    }
}
