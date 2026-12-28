package com.music.myusiq.utils

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Two Janitor fixes from his answers: the processed record lives in app
 * storage only, and the cloud resolver no longer downloads lyrics that the
 * review sheet cannot show.
 */
class JanitorStorageTest {

    private val cache = file("app/src/main/java/com/music/myusiq/utils/JanitorProcessedCache.kt").readText()
    private val resolver = file("app/src/main/java/com/music/myusiq/utils/CloudMetadataResolver.kt").readText()

    @Test
    fun `the processed record never goes to Downloads`() {
        assertFalse(cache.contains("DIRECTORY_DOWNLOADS"))
        assertFalse(cache.contains("getExternalStoragePublicDirectory"))
        assertTrue("it must still be saved", cache.contains("getExternalFilesDir"))
    }

    @Test
    fun `the resolver fetches no lyrics`() {
        // The unused lyrics fetch was removed completely; any mention would
        // mean the download path came back.
        val calls = Regex("fetchLrcLibLyrics\\s*\\(").findAll(resolver).count()
        assertTrue("the resolver still mentions the lyrics fetch", calls == 0)
        assertFalse(resolver.contains("metadata.copy(lyrics"))
        assertFalse("the resolver must not call lrclib", resolver.contains("lrclib.net"))
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File("../$path")
}
