package com.music.myusiq

import com.music.myusiq.utils.PathMatch
import com.music.myusiq.utils.PathNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** R8 + I3: URI schemes survive normalisation and one canonical id rule is used. */
class PlatformPathTest {

    private val storage = "/storage/emulated/0"

    private fun norm(path: String) = PathNormalizer.normalize(path, storage)

    @Test
    fun `a content uri is kept untouched`() {
        val uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2Fsong.mp3"
        assertEquals(uri, norm(uri))
        assertTrue(PathNormalizer.isUri(uri))
    }

    @Test
    fun `a file uri keeps its scheme`() {
        val uri = "file:///storage/emulated/0/Music/a.mp3"
        assertEquals(uri, norm(uri))
        assertTrue(PathNormalizer.isUri(uri))
    }

    @Test
    fun `the standard storage aliases resolve to the external root`() {
        assertEquals("$storage/Music/a.mp3", norm("/sdcard/Music/a.mp3"))
        assertEquals("$storage/Music/a.mp3", norm("/mnt/sdcard/Music/a.mp3"))
        assertEquals("$storage/Music/a.mp3", norm("/storage/self/primary/Music/a.mp3"))
        assertEquals("$storage/Music/a.mp3", norm("/storage/emulated/0/Music/a.mp3"))
    }

    @Test
    fun `aliases are case insensitive and match on a path boundary`() {
        assertEquals("$storage/Music/a.mp3", norm("/SDCARD/Music/a.mp3"))
        assertEquals("/sdcard2/Music/a.mp3", norm("/sdcard2/Music/a.mp3"))
        assertEquals("/mnt/sdcardx/a.mp3", norm("/mnt/sdcardx/a.mp3"))
    }

    @Test
    fun `trailing and repeated slashes are cleaned for file paths`() {
        assertEquals("$storage/Music", norm("$storage//Music/"))
        assertEquals("/", norm("///"))
        assertEquals("", norm("   "))
    }

    @Test
    fun `aliased paths produce the same canonical id`() {
        val viaAlias = norm("/sdcard/Music/a.mp3")
        val direct = norm("$storage/Music/a.mp3")
        assertEquals(viaAlias, direct)
        assertEquals(PathNormalizer.canonicalId(viaAlias), PathNormalizer.canonicalId(direct))
    }

    @Test
    fun `a content uri path matches its allowed tree uri and not a sibling tree`() {
        val tree = "content://com.android.externalstorage.documents/tree/primary%3amusic"
        val song = "content://com.android.externalstorage.documents/tree/primary%3amusic/document/primary%3amusic%2fsong.mp3"
        val sibling = "content://com.android.externalstorage.documents/tree/primary%3amusic2/document/primary%3amusic2%2fsong.mp3"
        assertTrue(PathMatch.isUnder(song, tree))
        assertFalse(PathMatch.isUnder(sibling, tree))
        assertTrue(PathMatch.isUnder("$storage/music/a.mp3", "$storage/music"))
        assertFalse(PathMatch.isUnder(song, "$storage/music"))
    }
}
