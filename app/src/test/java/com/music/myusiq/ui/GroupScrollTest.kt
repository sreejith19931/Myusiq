package com.music.myusiq.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class GroupScrollTest {

    @Test
    fun `the section that owns the first row is the active one`() {
        val anchors = intArrayOf(0, 12, 30, 31)

        assertEquals(0, GroupScroll.activeSection(anchors, 0))
        assertEquals(0, GroupScroll.activeSection(anchors, 11))
        assertEquals(1, GroupScroll.activeSection(anchors, 12))
        assertEquals(2, GroupScroll.activeSection(anchors, 30))
        assertEquals(3, GroupScroll.activeSection(anchors, 31))
        assertEquals(3, GroupScroll.activeSection(anchors, 400))
    }

    @Test
    fun `a flat list has no active section`() {
        assertEquals(GroupScroll.NO_SECTION, GroupScroll.activeSection(IntArray(0), 5))
    }

    @Test
    fun `a chip tap lands below the list padding so the header is fully visible`() {
        assertEquals(8, GroupScroll.chipScrollOffset(8))
        assertEquals(0, GroupScroll.chipScrollOffset(0))
        assertEquals(0, GroupScroll.chipScrollOffset(-4))
    }
}
