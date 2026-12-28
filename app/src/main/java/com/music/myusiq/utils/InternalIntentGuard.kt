package com.music.myusiq.utils

import android.content.Context
import android.content.Intent
import android.util.Base64
import com.music.myusiq.service.DismissAction
import com.music.myusiq.service.PlaybackService
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Protects PlaybackService from explicit start intents sent by other apps.
 *
 * The service is exported because Android needs that for media buttons and
 * MediaBrowser clients. Its direct control actions (widget buttons and watch
 * messages) are app-internal, so every in-app sender signs the intent with a
 * random per-install token kept in app-private storage. The service ignores
 * control actions without a matching token. System inputs (MediaSession,
 * media buttons, assistant search) do not use these actions.
 */
object InternalIntentGuard {

    const val EXTRA_INTERNAL_TOKEN = "com.music.myusiq.extra.INTERNAL_TOKEN"

    private const val PREFS_NAME = "myusiq_internal_guard"
    private const val KEY_TOKEN = "token"

    private val CONTROL_ACTIONS = setOf(
        "TOGGLE_PLAY_PAUSE",
        "NEXT",
        "PREV",
        "REPEAT",
        "SHUFFLE",
        "UPDATE_WIDGET",
        PlaybackService.ACTION_WEAR_COMMAND,
        // Destructive service actions: stopping/cancelling playback is
        // app-internal (the media card's delete intent is signed) and must
        // never be honoured from another app. MEDIA_PLAY_FROM_SEARCH stays
        // open because the system assistant sends it without this token and
        // it only starts a track from the user's own library.
        DismissAction.ACTION,
        "STOP",
    )

    /** True for actions that only this app may send to the service. */
    fun isControlAction(action: String?): Boolean = action in CONTROL_ACTIONS

    /** Adds this install's token to [intent] and returns it. */
    fun sign(context: Context, intent: Intent): Intent = intent.apply {
        putExtra(EXTRA_INTERNAL_TOKEN, token(context))
    }

    /** Builds a signed explicit service intent for [action]. */
    fun serviceIntent(context: Context, action: String): Intent =
        sign(context, Intent(context, PlaybackService::class.java).apply { this.action = action })

    /** True when [intent] carries the token of this install. */
    fun isAuthorized(context: Context, intent: Intent?): Boolean =
        verifyToken(token(context), intent?.getStringExtra(EXTRA_INTERNAL_TOKEN))

    /** Pure token comparison; safe for unit tests without an Android context. */
    fun verifyToken(expected: String?, provided: String?): Boolean {
        if (expected.isNullOrEmpty() || provided.isNullOrEmpty()) return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8),
        )
    }

    @Synchronized
    private fun token(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_TOKEN, null)
        if (!existing.isNullOrEmpty()) return existing
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val created = Base64.encodeToString(bytes, Base64.NO_WRAP)
        prefs.edit().putString(KEY_TOKEN, created).commit()
        return prefs.getString(KEY_TOKEN, null)?.takeIf { it.isNotEmpty() } ?: created
    }
}
