package com.music.myusiq.wear

import com.music.myusiq.wear.controller.WearVolume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** A volume press on the watch sends one step and shows no panel. */
class WearVolumeTest {

    @Test
    fun `no system UI flag is used`() {
        assertEquals(0, WearVolume.FLAGS)
    }

    @Test
    fun `the up button sends the up path`() {
        assertEquals(1, WearVolume.deltaFor(up = true))
        assertEquals("/myusiq/vol_up", WearVolume.pathFor(WearVolume.deltaFor(up = true)))
    }

    @Test
    fun `the down button sends the down path`() {
        assertEquals(-1, WearVolume.deltaFor(up = false))
        assertEquals("/myusiq/vol_down", WearVolume.pathFor(WearVolume.deltaFor(up = false)))
    }

    @Test
    fun `the two directions never share a path`() {
        assertNotEquals(WearVolume.pathFor(1), WearVolume.pathFor(-1))
    }
}
