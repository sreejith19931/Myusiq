package com.music.myusiq.utils.backup

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The password did not open this file. */
class WrongPasswordException : Exception("Backup password does not match")

/**
 * Encryption for backup files, in a form a plain JVM test can run.
 *
 * Current format (v2), authenticated with AES-GCM:
 *   "MYSQENC2" (8) | iterations (4, big endian) | salt (16) | iv (12) |
 *   AES/GCM ciphertext + 128-bit tag
 * The 40-byte header is authenticated as AAD, so changing the iteration count,
 * salt or IV invalidates the file. A wrong password and a tampered body both
 * fail with [WrongPasswordException].
 *
 * Old formats still open:
 *   v1:    "MYSQENC1" (8) | salt (16) | iv (16) | AES/CBC/PKCS5 ciphertext
 *   legacy: salt (16) | iv (16) | AES/CBC/PKCS5 ciphertext (no tag)
 */
object BackupCrypto {

    internal const val TAG_V2 = "MYSQENC2"
    internal const val TAG_V1 = "MYSQENC1"
    internal const val ITERATIONS_V2 = 120_000
    internal const val ITERATIONS_V1 = 65_536
    internal const val SALT_SIZE = 16
    internal const val IV_SIZE_V2 = 12
    internal const val IV_SIZE_V1 = 16
    internal const val TAG_BITS = 128
    internal const val HEADER_SIZE = 8
    /** Smallest legacy file: salt + iv + one AES-CBC block. */
    internal const val LEGACY_MIN_SIZE = SALT_SIZE + IV_SIZE_V1 + 16
    private const val KEY_BITS = 256
    private const val MIN_ITERATIONS = 10_000
    private const val MAX_ITERATIONS = 2_000_000

    private val TAG_V2_BYTES = TAG_V2.toByteArray(Charsets.US_ASCII)
    private val TAG_V1_BYTES = TAG_V1.toByteArray(Charsets.US_ASCII)

    /** True for a file written with the v1 or v2 header. */
    fun isEncrypted(bytes: ByteArray): Boolean = isV2(bytes) || isV1(bytes)

    private fun isV2(bytes: ByteArray): Boolean =
        bytes.size > HEADER_SIZE && TAG_V2_BYTES.indices.all { bytes[it] == TAG_V2_BYTES[it] }

    private fun isV1(bytes: ByteArray): Boolean =
        bytes.size > HEADER_SIZE && TAG_V1_BYTES.indices.all { bytes[it] == TAG_V1_BYTES[it] }

    /**
     * True when the bytes could be an old untagged encrypted file (1.8.2 and
     * older) rather than JSON. Those files start with random salt bytes, so
     * they are not valid UTF-8 or contain binary control characters.
     */
    fun looksLegacyEncrypted(bytes: ByteArray): Boolean {
        if (bytes.size < LEGACY_MIN_SIZE) return false
        if (isEncrypted(bytes)) return false
        val text = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            return true
        }
        val trimmed = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (trimmed.startsWith("{")) return false
        return text.any { ch ->
            val code = ch.code
            code < 0x09 || (code in 0x0E..0x1F)
        }
    }

    fun encrypt(plain: ByteArray, password: String): ByteArray {
        val salt = ByteArray(SALT_SIZE).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_SIZE_V2).also { SecureRandom().nextBytes(it) }
        val header = ByteArray(HEADER_SIZE + 4 + SALT_SIZE + IV_SIZE_V2)
        System.arraycopy(TAG_V2_BYTES, 0, header, 0, HEADER_SIZE)
        ByteBuffer.wrap(header, HEADER_SIZE, 4).putInt(ITERATIONS_V2)
        System.arraycopy(salt, 0, header, HEADER_SIZE + 4, SALT_SIZE)
        System.arraycopy(iv, 0, header, HEADER_SIZE + 4 + SALT_SIZE, IV_SIZE_V2)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            key(password, salt, ITERATIONS_V2),
            GCMParameterSpec(TAG_BITS, iv),
        )
        cipher.updateAAD(header)
        val body = cipher.doFinal(plain)

        val out = ByteArray(header.size + body.size)
        System.arraycopy(header, 0, out, 0, header.size)
        System.arraycopy(body, 0, out, header.size, body.size)
        return out
    }

    /** @throws WrongPasswordException when the password or the file is bad. */
    fun decrypt(bytes: ByteArray, password: String): ByteArray {
        return when {
            isV2(bytes) -> decryptV2(bytes, password)
            isV1(bytes) -> decryptV1(bytes, password)
            else -> throw WrongPasswordException()
        }
    }

    private fun decryptV2(bytes: ByteArray, password: String): ByteArray {
        val headerSize = HEADER_SIZE + 4 + SALT_SIZE + IV_SIZE_V2
        if (bytes.size < headerSize + TAG_BITS / 8) throw WrongPasswordException()
        val iterations = ByteBuffer.wrap(bytes, HEADER_SIZE, 4).int
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) throw WrongPasswordException()
        val salt = bytes.copyOfRange(HEADER_SIZE + 4, HEADER_SIZE + 4 + SALT_SIZE)
        val iv = bytes.copyOfRange(HEADER_SIZE + 4 + SALT_SIZE, headerSize)
        val header = bytes.copyOfRange(0, headerSize)
        val body = bytes.copyOfRange(headerSize, bytes.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(password, salt, iterations),
                GCMParameterSpec(TAG_BITS, iv),
            )
            cipher.updateAAD(header)
            cipher.doFinal(body)
        } catch (e: Exception) {
            throw WrongPasswordException()
        }
    }

    private fun decryptV1(bytes: ByteArray, password: String): ByteArray {
        val headerSize = HEADER_SIZE + SALT_SIZE + IV_SIZE_V1
        if (bytes.size <= headerSize) throw WrongPasswordException()
        val salt = bytes.copyOfRange(HEADER_SIZE, HEADER_SIZE + SALT_SIZE)
        val iv = bytes.copyOfRange(HEADER_SIZE + SALT_SIZE, headerSize)
        val body = bytes.copyOfRange(headerSize, bytes.size)
        return try {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, key(password, salt, ITERATIONS_V1), IvParameterSpec(iv))
            val plain = cipher.doFinal(body)
            // CBC padding is only 1 byte of check: a wrong key can pass it and
            // return random bytes. A backup body is always a JSON object.
            val text = String(plain, Charsets.UTF_8).trim()
            if (!text.startsWith("{") || !text.endsWith("}")) throw WrongPasswordException()
            plain
        } catch (e: WrongPasswordException) {
            throw e
        } catch (e: Exception) {
            throw WrongPasswordException()
        }
    }

    /**
     * Reads a file written by 1.8.2 and older: salt | iv | ciphertext, no tag.
     * Those files give no way to check the password, so a bad password fails here.
     */
    fun decryptLegacy(bytes: ByteArray, password: String): ByteArray {
        if (bytes.size <= SALT_SIZE + IV_SIZE_V1) throw WrongPasswordException()
        val salt = bytes.copyOfRange(0, SALT_SIZE)
        val iv = bytes.copyOfRange(SALT_SIZE, SALT_SIZE + IV_SIZE_V1)
        val body = bytes.copyOfRange(SALT_SIZE + IV_SIZE_V1, bytes.size)
        return try {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, key(password, salt, ITERATIONS_V1), IvParameterSpec(iv))
            val plain = cipher.doFinal(body)
            val text = String(plain, Charsets.UTF_8).trim()
            if (!text.startsWith("{") || !text.endsWith("}")) throw WrongPasswordException()
            plain
        } catch (e: WrongPasswordException) {
            throw e
        } catch (e: Exception) {
            throw WrongPasswordException()
        }
    }

    private fun key(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }
}
