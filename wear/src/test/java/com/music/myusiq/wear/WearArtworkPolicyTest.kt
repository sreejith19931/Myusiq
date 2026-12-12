package com.music.myusiq.wear

import com.music.myusiq.wear.controller.WearArtworkPolicy
import com.music.myusiq.wear.controller.WearArtworkPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Test

/** Album art must not blink during playback: a repeated state keeps the bitmap. */
class WearArtworkPolicyTest {

    @Test
    fun `repeated state of the same track keeps the art`() {
        // This is the bug: the art was dropped when the same track came again.
        assertEquals(Action.KEEP, WearArtworkPolicy.action(hasAsset = true, trackChanged = false, hasArtwork = true))
    }

    @Test
    fun `same track with no art yet loads it`() {
        assertEquals(Action.LOAD, WearArtworkPolicy.action(hasAsset = true, trackChanged = false, hasArtwork = false))
    }

    @Test
    fun `a new track loads its art`() {
        assertEquals(Action.LOAD, WearArtworkPolicy.action(hasAsset = true, trackChanged = true, hasArtwork = true))
        assertEquals(Action.LOAD, WearArtworkPolicy.action(hasAsset = true, trackChanged = true, hasArtwork = false))
    }

    @Test
    fun `a new track without art clears the old cover`() {
        assertEquals(Action.CLEAR, WearArtworkPolicy.action(hasAsset = false, trackChanged = true, hasArtwork = true))
    }

    @Test
    fun `same track without art keeps what is on screen`() {
        assertEquals(Action.KEEP, WearArtworkPolicy.action(hasAsset = false, trackChanged = false, hasArtwork = true))
        assertEquals(Action.KEEP, WearArtworkPolicy.action(hasAsset = false, trackChanged = false, hasArtwork = false))
    }
}
