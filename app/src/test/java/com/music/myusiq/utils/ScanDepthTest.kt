package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The folder walk stops at six levels, so a big card cannot slow the scan. */
class ScanDepthTest {

    @Test
    fun `six levels are allowed`() {
        assertEquals(6, ScanDepth.MAX_DEPTH)
        for (depth in 0 until 6) {
            assertTrue("depth $depth", ScanDepth.mayEnter(depth))
        }
    }

    @Test
    fun `the seventh level is refused`() {
        assertFalse(ScanDepth.mayEnter(6))
        assertFalse(ScanDepth.mayEnter(20))
    }
}
