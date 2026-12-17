package com.music.myusiq.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rules that choose the day or night resources for the active theme mode. */
class ThemeNightPolicyTest {

    @Test
    fun `light and dark modes ignore the phone uiMode`() {
        assertEquals(ThemeNightPolicy.NIGHT_NO, ThemeNightPolicy.nightBits("light", ThemeNightPolicy.NIGHT_YES))
        assertEquals(ThemeNightPolicy.NIGHT_YES, ThemeNightPolicy.nightBits("dark", ThemeNightPolicy.NIGHT_NO))
    }

    @Test
    fun `system mode follows the phone uiMode`() {
        assertEquals(ThemeNightPolicy.NIGHT_NO, ThemeNightPolicy.nightBits("system", 0x01 or ThemeNightPolicy.NIGHT_NO))
        assertEquals(ThemeNightPolicy.NIGHT_YES, ThemeNightPolicy.nightBits("system", 0x01 or ThemeNightPolicy.NIGHT_YES))
    }

    @Test
    fun `stale night bits are detected and replaced without touching other bits`() {
        val current = 0x01 or ThemeNightPolicy.NIGHT_YES
        assertTrue(ThemeNightPolicy.needsUpdate(current, ThemeNightPolicy.NIGHT_NO))
        assertFalse(ThemeNightPolicy.needsUpdate(current, ThemeNightPolicy.NIGHT_YES))
        val updated = ThemeNightPolicy.withNightBits(current, ThemeNightPolicy.NIGHT_NO)
        assertEquals(0x01 or ThemeNightPolicy.NIGHT_NO, updated)
    }
}
