package com.music.myusiq.wear

import com.music.myusiq.wear.surface.WearAmbientStyle
import com.music.myusiq.wear.surface.WearNowPlayingSnapshot
import com.music.myusiq.wear.surface.WearSurfaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F9: tile, complication and ambient mappings stay short and readable. */
class WearSurfaceStateTest {

    @Test
    fun `empty state shows the app name and the phone hint`() {
        val empty = WearSurfaceState.snapshot(false, null, null)
        assertEquals(WearNowPlayingSnapshot.NO_TRACK, empty.title)
        assertFalse(WearSurfaceState.hasTrack(empty))
        assertEquals("Myusiq", WearSurfaceState.tileTitle(empty))
        assertEquals(WearSurfaceState.EMPTY_HINT, WearSurfaceState.tileSubtitle(empty))
        assertEquals("Myusiq", WearSurfaceState.complicationStatus(empty))
    }

    @Test
    fun `a playing track shows title, artist and playing status`() {
        val playing = WearSurfaceState.snapshot(true, "Midnight City", "M83")
        assertTrue(WearSurfaceState.hasTrack(playing))
        assertEquals("Midnight City", WearSurfaceState.tileTitle(playing))
        assertEquals("M83", WearSurfaceState.tileSubtitle(playing))
        assertEquals("Playing", WearSurfaceState.complicationStatus(playing))
        assertEquals("Midnight City", WearSurfaceState.complicationTitle(playing))
        assertTrue(WearSurfaceState.complicationDescription(playing).contains("playing"))
        assertTrue(WearSurfaceState.complicationDescription(playing).contains("Midnight City"))
    }

    @Test
    fun `paused status differs from playing status`() {
        val paused = WearSurfaceState.snapshot(false, "Song", "Artist")
        assertEquals("Paused", WearSurfaceState.complicationStatus(paused))
    }

    @Test
    fun `complication status never exceeds the short text limit`() {
        val states = listOf(
            WearSurfaceState.snapshot(false, null, null),
            WearSurfaceState.snapshot(false, "Song", "Artist"),
            WearSurfaceState.snapshot(true, "Song", "Artist"),
        )
        for (state in states) {
            val text = WearSurfaceState.complicationStatus(state)
            assertTrue(
                "complication text '$text' is ${text.length} characters",
                text.length <= WearSurfaceState.MAX_COMPLICATION_TEXT,
            )
        }
    }

    @Test
    fun `blank fields fall back to the empty screen`() {
        val state = WearSurfaceState.snapshot(true, "   ", "")
        assertEquals(WearNowPlayingSnapshot.NO_TRACK, state.title)
        assertEquals(WearNowPlayingSnapshot.DEFAULT_ARTIST, state.artist)
        assertFalse(WearSurfaceState.hasTrack(state))
    }

    @Test
    fun `ambient pass hides artwork and controls and keeps black and dim grey only`() {
        assertFalse(WearAmbientStyle.showArtwork(true))
        assertFalse(WearAmbientStyle.showControls(true))
        assertTrue(WearAmbientStyle.showProgress(true))
        assertTrue(WearAmbientStyle.showArtwork(false))
        assertTrue(WearAmbientStyle.showControls(false))
        assertFalse(WearAmbientStyle.showProgress(false))

        assertEquals(0xFF000000.toInt(), WearAmbientStyle.BACKGROUND)
        // All ambient inks are dim grey (no bright white, no saturated accent).
        for (ink in listOf(WearAmbientStyle.TEXT, WearAmbientStyle.SECONDARY, WearAmbientStyle.PROGRESS)) {
            val r = (ink shr 16) and 0xFF
            val g = (ink shr 8) and 0xFF
            val b = ink and 0xFF
            assertTrue("ambient ink $ink is too bright for low-power mode", r in 96..200)
            assertTrue("ambient ink $ink is not grey", r == g && g == b)
        }
    }

    @Test
    fun `tile and complication services are registered in the watch manifest`() {
        val manifest = listOf(
            java.io.File("wear/src/main/AndroidManifest.xml"),
            java.io.File("../wear/src/main/AndroidManifest.xml"),
            java.io.File("../../wear/src/main/AndroidManifest.xml"),
        ).first { it.exists() }.readText()
        assertTrue(manifest.contains("MyusiqTileService"))
        assertTrue(manifest.contains("androidx.wear.tiles.action.BIND_TILE_PROVIDER"))
        assertTrue(manifest.contains("com.google.android.wearable.permission.BIND_TILE_PROVIDER"))
        assertTrue(manifest.contains("NowPlayingComplicationService"))
        assertTrue(manifest.contains("SHORT_TEXT"))
        assertTrue(manifest.contains("WearTileActionActivity"))
    }
}
