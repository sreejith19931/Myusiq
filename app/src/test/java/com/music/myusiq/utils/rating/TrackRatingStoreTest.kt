package com.music.myusiq.utils.rating

import org.junit.Assert.assertEquals
import org.junit.Test

/** F4: pure rating rules. */
class TrackRatingStoreTest {

    @Test
    fun `rating is clamped between zero and five`() {
        assertEquals(0, RatingRules.clamp(-3))
        assertEquals(0, RatingRules.clamp(0))
        assertEquals(3, RatingRules.clamp(3))
        assertEquals(5, RatingRules.clamp(5))
        assertEquals(5, RatingRules.clamp(99))
    }

    @Test
    fun `rating keys are normalised lowercase`() {
        val normalise: (String) -> String = { it.replace("/sdcard", "/storage/emulated/0") }
        assertEquals(
            "/storage/emulated/0/music/a.mp3",
            RatingRules.keyFor("/sdcard/Music/A.mp3", normalise),
        )
    }

    @Test
    fun `top rated threshold is four stars`() {
        assertEquals(4, RatingRules.TOP_RATED_MIN)
    }
}
