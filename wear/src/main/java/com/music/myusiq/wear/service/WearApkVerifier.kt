package com.music.myusiq.wear.service

import java.io.File
import java.security.MessageDigest

/**
 * Checks a watch update APK against the size and SHA-256 the phone published
 * before it is offered to the user. Pure JVM, so the watch unit tests cover it.
 */
object WearApkVerifier {

    private val HEX_SHA256 = Regex("^[0-9a-f]{64}$")
    private const val BUFFER = 64 * 1024

    fun sha256Hex(bytes: ByteArray): String = toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun sha256Hex(file: File): String? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        toHex(digest.digest())
    } catch (_: Exception) {
        null
    }

    /** True only when the digest is a real SHA-256 value. */
    fun isDigest(value: String?): Boolean =
        value?.trim()?.lowercase()?.let { HEX_SHA256.matches(it) } == true

    fun verify(
        expectedSize: Long,
        expectedSha256: String?,
        actualSize: Long,
        actualSha256: String?,
    ): Boolean {
        if (expectedSize <= 0L || actualSize != expectedSize) return false
        if (!isDigest(expectedSha256)) return false
        val want = expectedSha256!!.trim().lowercase()
        val got = actualSha256?.trim()?.lowercase().orEmpty()
        return got == want
    }

    private fun toHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }
}
