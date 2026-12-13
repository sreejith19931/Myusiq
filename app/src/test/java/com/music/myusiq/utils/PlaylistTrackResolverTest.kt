package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaylistTrackResolverTest {

    @Test
    fun `a path wins over the id of the phone that wrote the backup`() {
        val ids = mapOf("music/album/song.mp3" to "41")

        // Same file, new MediaStore id on this phone: the path finds it, the
        // id the backup was written with would join nothing.
        assertEquals(
            "41",
            PlaylistTrackResolver.resolveTrackId("Music/Album/song.mp3", "999", ids),
        )
    }

    @Test
    fun `a path the media store does not know falls back to the scanner id`() {
        val resolved = PlaylistTrackResolver.resolveTrackId("/storage/emulated/0/Other/a.mp3", "999", emptyMap())

        assertEquals(PlaylistTrackResolver.hashedIdFor("/storage/emulated/0/Other/a.mp3"), resolved)
        assertNotEquals("999", resolved)
    }

    @Test
    fun `a row without a path keeps the id it was written with`() {
        assertEquals("77", PlaylistTrackResolver.resolveTrackId(null, "77", emptyMap()))
        assertEquals("77", PlaylistTrackResolver.resolveTrackId("   ", "77", emptyMap()))
        assertNull(PlaylistTrackResolver.resolveTrackId(null, "", emptyMap()))
        assertNull(PlaylistTrackResolver.resolveTrackId(null, null, emptyMap()))
    }
}
