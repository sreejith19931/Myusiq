package com.music.myusiq.utils

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.music.myusiq.utils.AppLog as Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Small AES-GCM box keyed by an Android Keystore key, for local secrets kept
 * in app-private storage (scheduled-backup password, metadata backups).
 *
 * The stored value is `ke1:` + base64(iv (12) | ciphertext + 128-bit tag).
 * The key material never leaves the Keystore. Every call fails soft: [encrypt]
 * returns null when the Keystore is unavailable so callers can decide (they
 * must not silently store plaintext), and [decrypt] returns null when the
 * value cannot be opened.
 */
object KeystoreSecretBox {

    private const val TAG = "KeystoreSecretBox"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "myusiq_local_secret_v1"
    private const val PREFIX = "ke1:"
    private const val IV_SIZE = 12
    private const val TAG_BITS = 128

    fun isEncrypted(value: String?): Boolean = value?.startsWith(PREFIX) == true

    /** Returns the encrypted text, or null when the Keystore cannot encrypt. */
    fun encrypt(plain: String?): String? {
        if (plain.isNullOrEmpty()) return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val iv = cipher.iv
            val body = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val packed = ByteArray(iv.size + body.size)
            System.arraycopy(iv, 0, packed, 0, iv.size)
            System.arraycopy(body, 0, packed, iv.size, body.size)
            PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP)
        } catch (e: Exception) {
            Log.w(TAG, "Could not encrypt a local secret", e)
            null
        }
    }

    /** Returns the plaintext of a `ke1:` value, or null when it cannot be opened. */
    fun decrypt(value: String?): String? {
        if (value.isNullOrEmpty() || !isEncrypted(value)) return null
        return try {
            val raw = Base64.decode(value.removePrefix(PREFIX), Base64.NO_WRAP)
            if (raw.size <= IV_SIZE) return null
            val iv = raw.copyOfRange(0, IV_SIZE)
            val body = raw.copyOfRange(IV_SIZE, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(body), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "Could not decrypt a local secret", e)
            null
        }
    }

    /** Key lookups/creation are serialized: two first-use calls must not race generation. */
    @Synchronized
    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
