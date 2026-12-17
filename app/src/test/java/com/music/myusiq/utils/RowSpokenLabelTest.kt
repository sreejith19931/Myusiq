package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class RowSpokenLabelTest {

    @Test
    fun `a quiet row says the title and the artist`() {
        assertEquals(
            "Kesariya, Arijit Singh",
            RowSpokenLabel.of("Kesariya", "Arijit Singh", false, false, "Playing", "Selected"),
        )
    }

    @Test
    fun `the playing row says it is playing`() {
        assertEquals(
            "Kesariya, Arijit Singh, Playing",
            RowSpokenLabel.of("Kesariya", "Arijit Singh", playing = true, selected = false, "Playing", "Selected"),
        )
    }

    @Test
    fun `a ticked row says it is selected`() {
        assertEquals(
            "Kesariya, Arijit Singh, Selected",
            RowSpokenLabel.of("Kesariya", "Arijit Singh", playing = false, selected = true, "Playing", "Selected"),
        )
    }

    @Test
    fun `a ticked row that plays says both`() {
        assertEquals(
            "Kesariya, Arijit Singh, Playing, Selected",
            RowSpokenLabel.of("Kesariya", "Arijit Singh", playing = true, selected = true, "Playing", "Selected"),
        )
    }

    @Test
    fun `an empty part is left out`() {
        assertEquals("Kesariya", RowSpokenLabel.of("Kesariya", "  ", false, false, "Playing", "Selected"))
    }
}
