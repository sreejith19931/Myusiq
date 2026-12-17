package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The player transport row must fit on a narrow phone. Below 400 dp the six
 * icon buttons drop to 44 dp and the play button to 76 dp.
 */
class TransportLayoutTest {

    @Test
    fun `360 dp uses the 44 dp row`() {
        assertEquals(44, TransportLayout.iconSizeDp(360))
        assertEquals(76, TransportLayout.playSizeDp(360))
        assertEquals(84, TransportLayout.playContainerDp(360))
    }

    @Test
    fun `below 360 dp the row steps down again`() {
        assertEquals(40, TransportLayout.iconSizeDp(320))
        assertEquals(72, TransportLayout.playSizeDp(320))
        assertEquals(80, TransportLayout.playContainerDp(320))
    }

    @Test
    fun `the row fits at 360 dp`() {
        assertTrue(TransportLayout.fits(TransportLayout.NARROW_WIDTH_DP))
        assertEquals(348, TransportLayout.rowWidthDp(44, 84))
    }

    @Test
    fun `the row fits at 320 dp too`() {
        assertTrue(TransportLayout.fits(320))
        assertEquals(320, TransportLayout.rowWidthDp(TransportLayout.iconSizeDp(320), TransportLayout.playContainerDp(320)))
    }

    @Test
    fun `400 dp and wider use the full 48 dp row`() {
        assertEquals(48, TransportLayout.iconSizeDp(400))
        assertEquals(88, TransportLayout.playSizeDp(400))
        assertTrue(TransportLayout.fits(400))
        assertTrue(TransportLayout.fits(412))
    }

    @Test
    fun `a narrow row leaves a gap for the spread chain`() {
        assertEquals(12, TransportLayout.spareWidthDp(360))
        assertTrue(TransportLayout.spareWidthDp(360) > 0)
    }
}
