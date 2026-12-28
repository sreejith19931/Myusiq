package com.music.myusiq.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** R19: internal PlaybackService control intents must carry the install token. */
class InternalIntentGuardTest {

    @Test
    fun `token comparison accepts only the exact non-empty token`() {
        assertTrue(InternalIntentGuard.verifyToken("abc123", "abc123"))
        assertFalse(InternalIntentGuard.verifyToken("abc123", "abc124"))
        assertFalse(InternalIntentGuard.verifyToken("abc123", null))
        assertFalse(InternalIntentGuard.verifyToken("abc123", ""))
        assertFalse(InternalIntentGuard.verifyToken(null, "abc123"))
        assertFalse(InternalIntentGuard.verifyToken("", ""))
    }

    @Test
    fun `control actions are identified and system search is not a control action`() {
        listOf(
            "TOGGLE_PLAY_PAUSE",
            "NEXT",
            "PREV",
            "REPEAT",
            "SHUFFLE",
            "UPDATE_WIDGET",
            "com.music.myusiq.ACTION_WEAR_COMMAND",
            "com.music.myusiq.action.NOTIFICATION_DISMISSED",
            "STOP",
        ).forEach { action ->
            assertTrue("expected control action: $action", InternalIntentGuard.isControlAction(action))
        }
        assertFalse(InternalIntentGuard.isControlAction("android.media.action.MEDIA_PLAY_FROM_SEARCH"))
        assertFalse(InternalIntentGuard.isControlAction(null))
        assertFalse(InternalIntentGuard.isControlAction("android.intent.action.MAIN"))
    }
}
