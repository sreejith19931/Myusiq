package com.music.myusiq.ui.viewmodels

import org.junit.Assert.assertEquals
import org.junit.Test

/** The player sub-state survives a rotation, including the lyric tab. */
class PlayerUiStateTest {

    @Test
    fun `the lyric tab is saved and restored`() {
        val saved = PlayerUiState(
            lyricsFace = true,
            offsetMs = -1500L,
            transliterated = true,
            remainingTime = true,
            lyricsTab = 2,
        )
        assertEquals(saved, PlayerUiState.decode(saved.encode()))
    }

    @Test
    fun `a state from before the lyric tab still decodes`() {
        val old = "1|-500|0|1"
        val restored = PlayerUiState.decode(old)
        assertEquals(true, restored.lyricsFace)
        assertEquals(-500L, restored.offsetMs)
        assertEquals(0, restored.lyricsTab)
    }

    @Test
    fun `a bad lyric tab falls back to the list`() {
        assertEquals(0, PlayerUiState.decode("0|0|0|0|9").lyricsTab)
        assertEquals(0, PlayerUiState.decode("0|0|0|0|x").lyricsTab)
    }
}
