package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Test

/** The equalizer export button must write real JSON, not Map.toString. */
class EqualizerPresetJsonTest {

    @Test
    fun `build writes valid JSON with sorted band keys`() {
        val json = EqualizerPresetJson.build(
            profileName = "Studio",
            bands = mapOf(5 to 120, 0 to -150, 1 to 0),
            bassBoost = 4,
            virtualizer = 2,
        )
        assertEquals(
            "{\"profile\":\"Studio\",\"bands\":{\"0\":-150,\"1\":0,\"5\":120},\"bassBoost\":4,\"virtualizer\":2}",
            json,
        )
    }

    @Test
    fun `profile quotes, slashes and newlines are escaped`() {
        val json = EqualizerPresetJson.build(
            profileName = "My \"Rock\"\nA\\B\tC",
            bands = emptyMap(),
            bassBoost = 0,
            virtualizer = 0,
        )
        assertEquals(
            "{\"profile\":\"My \\\"Rock\\\"\\nA\\\\B\\tC\",\"bands\":{},\"bassBoost\":0,\"virtualizer\":0}",
            json,
        )
    }

    @Test
    fun `equalizer export uses the builder`() {
        val path = "app/src/main/java/com/music/myusiq/ui/EqualizerFragment.kt"
        val f = if (java.io.File(path).exists()) java.io.File(path) else java.io.File(path.removePrefix("app/"))
        val source = f.readText()
        assertTrue(source.contains("EqualizerPresetJson.build("))
        assertTrue(!source.contains("\"bands\": \$bands}"))
    }

    private fun assertTrue(condition: Boolean) {
        org.junit.Assert.assertTrue(condition)
    }
}
