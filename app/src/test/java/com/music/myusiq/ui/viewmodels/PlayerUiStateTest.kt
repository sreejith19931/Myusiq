package com.music.myusiq.ui.viewmodels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A rotation must not send the player back to the art face at offset 0. */
class PlayerUiStateTest {

    @Test
    fun `the face and the offset survive a round trip`() {
        val saved = PlayerUiState(
            lyricsFace = true,
            offsetMs = 1_000L,
            transliterated = true,
            remainingTime = true,
        )

        val restored = PlayerUiState.decode(saved.encode())

        assertTrue(restored.lyricsFace)
        assertEquals(1_000L, restored.offsetMs)
        assertTrue(restored.transliterated)
        assertTrue(restored.remainingTime)
    }

    @Test
    fun `a negative offset survives`() {
        val restored = PlayerUiState.decode(PlayerUiState(lyricsFace = true, offsetMs = -1_500L).encode())

        assertTrue(restored.lyricsFace)
        assertEquals(-1_500L, restored.offsetMs)
    }

    @Test
    fun `an empty or broken value gives the default state`() {
        listOf(null, "", "   ", "1|2", "x|y|z|w").forEach { raw ->
            val state = PlayerUiState.decode(raw)
            assertFalse(raw.toString(), state.lyricsFace)
            assertEquals(raw.toString(), 0L, state.offsetMs)
            assertFalse(raw.toString(), state.transliterated)
            assertFalse(raw.toString(), state.remainingTime)
        }
    }

    @Test
    fun `the default state is the album art face at zero`() {
        assertEquals(PlayerUiState.EMPTY, PlayerUiState())
        assertEquals("0|0|0|0", PlayerUiState.EMPTY.encode())
    }
}
