package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The collapsed mini bar geometry on every phone width. */
class MiniBarGeometryTest {

    private val density = 2f

    @Test
    fun `title and artist sit 6 and 30 dp under the bar top`() {
        val barTop = 300f
        assertEquals(312f, MiniBarGeometry.titleTop(barTop, density), 0.001f)
        assertEquals(360f, MiniBarGeometry.artistTop(barTop, density), 0.001f)
    }

    @Test
    fun `art and play stay centred vertically in the 72 dp bar`() {
        val barTop = 100f
        val barHeight = 72f * density
        val artSize = 48f * density
        val playSize = 48f * density
        val artTop = MiniBarGeometry.centeredTop(barTop, barHeight, artSize)
        val playTop = MiniBarGeometry.centeredTop(barTop, barHeight, playSize)
        assertEquals(barTop + 12f * density, artTop, 0.001f)
        assertEquals(artTop, playTop, 0.001f)
        assertEquals(barTop + barHeight / 2f, artTop + artSize / 2f, 0.001f)
        assertEquals(barTop + barHeight / 2f, playTop + playSize / 2f, 0.001f)
    }

    @Test
    fun `text is centred between the album art and play on every phone width`() {
        listOf(280, 320, 360, 393, 412, 480).forEach { widthDp ->
            val barLeft = 0f
            val barWidth = widthDp * density
            val artSize = 48f * density
            val playSize = 48f * density
            val artLeft = MiniBarGeometry.artLeft(
                barLeft, MiniBarGeometry.ART_EDGE_DP, density,
            )
            val artRight = artLeft + artSize
            val playLeft = MiniBarGeometry.playLeft(
                barLeft, barWidth, playSize, MiniBarGeometry.PORTRAIT_PLAY_EDGE_DP, density,
            )
            val center = MiniBarGeometry.textCenterX(artRight, playLeft)
            assertEquals("width $widthDp", barWidth / 2f, center, 0.001f)
            // The art and play boxes sit symmetrically at the two bar edges.
            assertEquals("width $widthDp", artLeft, barWidth - (playLeft + playSize), 0.001f)
        }
    }

    @Test
    fun `long names are clipped to the space between art and play`() {
        listOf(320, 360, 412).forEach { widthDp ->
            val viewWidth = widthDp * density
            val artRight = 64f * density
            val playLeft = viewWidth - 64f * density
            val pad = MiniBarGeometry.textHorizontalPadding(
                viewWidth, artRight, playLeft, density,
            )
            val available = MiniBarGeometry.textWidth(artRight, playLeft, density)
            assertEquals("width $widthDp", available, viewWidth - 2f * pad, 0.01f)
            assertTrue("width $widthDp has room for text", available > 0f)
            // The content stays inside the art and play edges with an 8 dp gap.
            assertEquals("width $widthDp", artRight + 8f * density, pad, 0.01f)
            assertEquals("width $widthDp", playLeft - 8f * density, viewWidth - pad, 0.01f)
            // The collapsed padding is wider than the expanded 24 dp padding.
            assertTrue("width $widthDp", pad > 24f * density)
        }
    }
}
