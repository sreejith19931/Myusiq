package com.music.myusiq.data.platform

import com.music.myusiq.utils.PathNormalizer
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** R20 + I4: the extra file walk visits nested folders and only new files. */
class ScanWalkPolicyTest {

    private val storage = "/storage/emulated/0"
    private fun forwardSlashes(path: String): String {
        val slashed = path.replace('\\', '/')
        return if (slashed.length >= 2 && slashed[1] == ':' && slashed[0].isLetter()) slashed.substring(2) else slashed
    }
    private fun norm(path: String) = PathNormalizer.normalize(forwardSlashes(path), storage).lowercase().trimEnd('/')

    @Test
    fun `a nested root is not walked twice`() {
        val roots = listOf(
            File("$storage/Music"),
            File(storage),
            File("$storage/Music/Album/Disc"),
            File("$storage/Download"),
        )

        val planned = ScanWalkPolicy.planRoots(roots) { norm(it) }.map { forwardSlashes(it.absolutePath) }

        // The whole primary storage root already covers Music/ and Download/.
        assertEquals(listOf(storage), planned)
    }

    @Test
    fun `a nested root is skipped when its parent folder is a root`() {
        val roots = listOf(
            File("$storage/Music"),
            File("$storage/Music/Album/Disc"),
            File("$storage/Download"),
        )

        val planned = ScanWalkPolicy.planRoots(roots) { norm(it) }.map { forwardSlashes(it.absolutePath) }

        assertEquals(listOf("$storage/Music", "$storage/Download"), planned)
    }

    @Test
    fun `sibling roots are all kept and duplicates collapse`() {
        val roots = listOf(
            File("$storage/Music"),
            File("$storage/Music"),
            File("$storage/Download"),
        )

        val planned = ScanWalkPolicy.planRoots(roots) { norm(it) }.map { forwardSlashes(it.absolutePath) }

        assertEquals(listOf("$storage/Music", "$storage/Download"), planned)
    }

    @Test
    fun `a new file in a folder MediaStore already covered is still included`() {
        val known = setOf("$storage/music/indexed.mp3")

        assertFalse(ScanWalkPolicy.isNewFile("$storage/Music/indexed.mp3", known))
        assertTrue(ScanWalkPolicy.isNewFile("$storage/Music/Sub/new.mp3", known))
        assertTrue(ScanWalkPolicy.isNewFile("$storage/Music/other.mp3", known))
    }

    @Test
    fun `a nested subfolder file is included once normalised`() {
        val known = setOf("$storage/music/a.mp3")
        val nested = PathNormalizer.normalize("/sdcard/Music/Artist/Album/Disc/track.flac", storage)

        assertEquals("$storage/Music/Artist/Album/Disc/track.flac", nested)
        assertTrue(ScanWalkPolicy.isNewFile(nested, known))
    }
}
