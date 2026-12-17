package com.music.myusiq.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A group chip must be a 48 dp touch target with a 12 sp label. */
class GroupChipTest {

    @Test
    fun `the chip size passes the touch rule`() {
        assertTrue(GroupChip.isAccessible(GroupChip.MIN_HEIGHT_DP, GroupChip.TEXT_SP))
        assertTrue(GroupChip.MIN_HEIGHT_DP >= 48)
        assertTrue(GroupChip.TEXT_SP >= 12f)
    }

    @Test
    fun `the old small chip fails the rule`() {
        assertFalse(GroupChip.isAccessible(30, 12f))
        assertFalse(GroupChip.isAccessible(48, 10f))
    }
}
