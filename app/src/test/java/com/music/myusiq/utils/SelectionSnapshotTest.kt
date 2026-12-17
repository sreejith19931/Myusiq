package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The library selection survives a rotation. */
class SelectionSnapshotTest {

    @Test
    fun `the selection and the mode come back`() {
        val saved = SelectionSnapshot(true, setOf(9L, 3L, 41L))
        val restored = SelectionSnapshot.decode(saved.encode())
        assertEquals(saved, restored)
        assertTrue(restored!!.selectionMode)
    }

    @Test
    fun `an empty selection is saved as an empty set`() {
        val restored = SelectionSnapshot.decode(SelectionSnapshot(false, emptySet()).encode())
        assertEquals(emptySet<Long>(), restored!!.ids)
        assertFalse(restored.selectionMode)
    }

    @Test
    fun `nothing saved gives null`() {
        assertNull(SelectionSnapshot.decode(null))
        assertNull(SelectionSnapshot.decode(""))
        assertNull(SelectionSnapshot.decode("1"))
    }

    @Test
    fun `a broken id is dropped, not the whole selection`() {
        val restored = SelectionSnapshot.decode("1|4,oops,7")
        assertEquals(setOf(4L, 7L), restored!!.ids)
    }
}
