package com.music.myusiq.utils.backup

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupLimitsTest {

    private fun sample(bytes: Int) = ByteArray(bytes) { index -> (index % 120).toByte() }

    @Test
    fun `progress runs from zero to one`() {
        val data = sample(300_000)
        val seen = mutableListOf<Float>()
        val read = BackupLimits.readAll(
            ByteArrayInputStream(data),
            total = data.size.toLong(),
            onProgress = { seen.add(it) },
        )

        assertEquals(data.size, read.size)
        assertEquals(0f, seen.first(), 0.0001f)
        assertEquals(1f, seen.last(), 0.0001f)
        // A determinate bar needs more than the two ends on a file this size.
        assertTrue(seen.size > 3)
    }

    @Test
    fun `cancel stops the read`() {
        var chunks = 0
        try {
            BackupLimits.readAll(
                ByteArrayInputStream(sample(500_000)),
                shouldContinue = { chunks++ < 1 },
            )
            fail("expected CancelledException")
        } catch (expected: BackupLimits.CancelledException) {
            // pass: the loop stopped instead of reading the whole file
        }
        assertTrue(chunks < 5)
    }

    @Test
    fun `a file above the cap is refused`() {
        try {
            BackupLimits.readAll(ByteArrayInputStream(sample(2_000)), max = 1_000)
            fail("expected TooLargeException")
        } catch (expected: BackupLimits.TooLargeException) {
            // pass
        }
    }
}
