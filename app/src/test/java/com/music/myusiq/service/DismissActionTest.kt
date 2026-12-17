package com.music.myusiq.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only the dismissal intent stops the service. */
class DismissActionTest {

    @Test
    fun `the dismissal action stops the service`() {
        assertTrue(DismissAction.shouldStopService(DismissAction.ACTION))
    }

    @Test
    fun `other intents do not`() {
        assertFalse(DismissAction.shouldStopService(null))
        assertFalse(DismissAction.shouldStopService("TOGGLE_PLAY_PAUSE"))
        assertFalse(DismissAction.shouldStopService("STOP"))
    }
}
