package com.music.myusiq.utils

import com.music.myusiq.utils.backup.BackupLimits
import com.music.myusiq.utils.backup.WrongPasswordException
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/**
 * Pins two restore fixes: a picked file that is too big is refused with a
 * message, and a wrong password on a 1.8.2 file is reported as a wrong
 * password, not as "not a backup".
 */
class BackupSafetyTest {

    @Test
    fun `a file above the cap is refused`() {
        val bytes = ByteArray(200) { 1 }
        try {
            BackupLimits.readAll(ByteArrayInputStream(bytes), max = 100)
            fail("expected TooLargeException")
        } catch (expected: BackupLimits.TooLargeException) {
            // pass
        }
    }

    @Test
    fun `a file under the cap is read whole`() {
        val bytes = ByteArray(100) { 7 }
        assertEquals(100, BackupLimits.readAll(ByteArrayInputStream(bytes), max = 100).size)
    }

    @Test
    fun `a wrong password on an old file is a wrong password`() {
        // Neither a tagged file, nor plain JSON, nor decryptable with this password.
        val bytes = ByteArray(96) { (it * 31 + 5).toByte() }
        try {
            BackupManager.readText(bytes, "hunter2")
            fail("expected WrongPasswordException")
        } catch (expected: WrongPasswordException) {
            // pass
        }
    }

    @Test
    fun `a plain json file is refused when a password is typed`() {
        // The password-protected workflow must not silently accept plaintext.
        val json = """{"format":"myusiq-backup","formatVersion":2}"""
        try {
            BackupManager.readText(json.toByteArray(), "typed-by-mistake")
            fail("expected WrongPasswordException")
        } catch (expected: WrongPasswordException) {
            // pass
        }
    }

    @Test
    fun `a plain json file with no password still opens`() {
        val json = """{"format":"myusiq-backup","formatVersion":2}"""
        assertEquals(json, BackupManager.readText(json.toByteArray(), null))
    }
}
