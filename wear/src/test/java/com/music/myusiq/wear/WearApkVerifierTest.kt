package com.music.myusiq.wear

import com.music.myusiq.wear.service.WearApkVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** A watch update is offered only when its size and SHA-256 match the phone's values. */
class WearApkVerifierTest {

    private val payload = "myusiq wear apk bytes".toByteArray()
    private val payloadSha256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855" // sha256("")

    @Test
    fun `a matching size and digest passes`() {
        val sha = WearApkVerifier.sha256Hex(payload)
        assertTrue(WearApkVerifier.verify(payload.size.toLong(), sha, payload.size.toLong(), sha))
    }

    @Test
    fun `uppercase hex from the phone is accepted`() {
        val sha = WearApkVerifier.sha256Hex(payload)
        assertTrue(WearApkVerifier.verify(payload.size.toLong(), sha.uppercase(), payload.size.toLong(), sha))
    }

    @Test
    fun `a short download fails`() {
        val sha = WearApkVerifier.sha256Hex(payload)
        assertFalse(WearApkVerifier.verify(payload.size.toLong(), sha, (payload.size - 1).toLong(), sha))
    }

    @Test
    fun `a changed digest fails`() {
        val sha = WearApkVerifier.sha256Hex(payload)
        assertFalse(WearApkVerifier.verify(payload.size.toLong(), payloadSha256, payload.size.toLong(), sha))
    }

    @Test
    fun `missing or malformed metadata is rejected`() {
        val sha = WearApkVerifier.sha256Hex(payload)
        assertFalse(WearApkVerifier.verify(payload.size.toLong(), null, payload.size.toLong(), sha))
        assertFalse(WearApkVerifier.verify(payload.size.toLong(), "not-a-hash", payload.size.toLong(), sha))
        assertFalse(WearApkVerifier.verify(0L, sha, payload.size.toLong(), sha))
        assertFalse(WearApkVerifier.isDigest(""))
        assertFalse(WearApkVerifier.isDigest(null))
        assertTrue(WearApkVerifier.isDigest(sha))
    }

    @Test
    fun `file digest matches the bytes`() {
        val file = Files.createTempFile("myusiq-wear-apk", ".apk").toFile()
        try {
            file.writeBytes(payload)
            assertEquals(WearApkVerifier.sha256Hex(payload), WearApkVerifier.sha256Hex(file))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `missing file has no digest`() {
        assertNull(WearApkVerifier.sha256Hex(File("/no/such/wear-update.apk")))
    }
}
