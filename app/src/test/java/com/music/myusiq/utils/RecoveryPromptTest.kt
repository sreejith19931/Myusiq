package com.music.myusiq.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The recovery offer shows only on an empty library that has a copy. */
class RecoveryPromptTest {

    @Test
    fun `an empty library with a copy offers recovery`() {
        assertTrue(RecoveryPrompt.shouldShow(isEmpty = true, searching = false, copies = 1))
    }

    @Test
    fun `a search with no match does not offer recovery`() {
        assertFalse(RecoveryPrompt.shouldShow(isEmpty = true, searching = true, copies = 2))
    }

    @Test
    fun `no copy means no offer`() {
        assertFalse(RecoveryPrompt.shouldShow(isEmpty = true, searching = false, copies = 0))
    }

    @Test
    fun `a full library never shows the offer`() {
        assertFalse(RecoveryPrompt.shouldShow(isEmpty = false, searching = false, copies = 3))
    }
}
