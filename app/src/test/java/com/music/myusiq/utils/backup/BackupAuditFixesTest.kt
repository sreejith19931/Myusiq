package com.music.myusiq.utils.backup

import com.music.myusiq.utils.BackupManager
import java.io.File
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Regression tests for the 2026-12-23 audit backup fixes:
 *  - H1 section-aware restore (presence flags),
 *  - H9 authenticated encryption v2 plus v1/legacy compatibility,
 *  - H10 ids with missing paths (including numeric hash ids),
 *  - H11 legacy encrypted detection,
 *  - plus source contracts for the Android-only pieces (H2/H3/H12/H15/M22/M23).
 */
class BackupAuditFixesTest {

    // ----------------------------------------------------------------- H1

    private fun only(
        playlists: Boolean = false,
        favorites: Boolean = false,
        history: Boolean = false,
        edits: Boolean = false,
        lyrics: Boolean = false,
        settings: Boolean = false,
    ) = BackupSections(playlists, favorites, history, edits, lyrics, settings)

    @Test
    fun `playlists-only payload marks only playlists present`() {
        val payload = BackupPayload(
            playlists = listOf(BackupPlaylist(name = "Mix")),
            sections = only(playlists = true).encode(),
        )
        val present = BackupSections.presentIn(payload)
        assertEquals(only(playlists = true), present)
        assertFalse(present.favorites)
        assertFalse(present.history)
        assertFalse(present.edits)
        assertFalse(present.lyrics)
        assertFalse(present.settings)
    }

    @Test
    fun `settings-off payload leaves every settings store untouched`() {
        val payload = BackupPayload(
            playlists = listOf(BackupPlaylist(name = "Mix")),
            tracks = listOf(BackupTrack(id = "1", title = "A", artist = "B", isFavorite = true)),
            sections = only(playlists = true, favorites = true, settings = false).encode(),
        )
        val present = BackupSections.presentIn(payload)
        assertTrue(present.playlists)
        assertTrue(present.favorites)
        assertFalse("settings were not exported, so prefs/folders/EQ stay", present.settings)
    }

    @Test
    fun `full replace payload marks every section present`() {
        val payload = BackupPayload(sections = BackupSections.ALL.encode())
        assertEquals(BackupSections.ALL, BackupSections.presentIn(payload))
    }

    @Test
    fun `an old file without a section marker infers only non-empty sections`() {
        val payload = BackupPayload(
            playlists = listOf(BackupPlaylist(name = "Mix")),
            tracks = listOf(BackupTrack(id = "1", title = "A", artist = "B", isFavorite = true)),
        )
        val present = BackupSections.presentIn(payload)
        assertTrue(present.playlists)
        assertTrue(present.favorites)
        assertFalse(present.history)
        assertFalse(present.edits)
        assertFalse(present.lyrics)
        assertFalse(present.settings)
    }

    @Test
    fun `an empty old file does not wipe anything`() {
        val present = BackupSections.presentIn(BackupPayload())
        assertTrue(present.isEmpty)
    }

    @Test
    fun `restore apply clears and restores per section and gates prefs on settings`() {
        val manager = source("app/src/main/java/com/music/myusiq/utils/BackupManager.kt")
        val apply = manager.substringAfter("private suspend fun apply(")
        listOf(
            "if (present.playlists) {",
            "if (present.favorites) {",
            "if (present.history) {",
            "if (present.edits)",
            "if (present.lyrics)",
            "if (mode == RestoreMode.REPLACE && present.settings) {",
            "BackupPrefPolicy.restoreableEq(payload.eqPrefs.orEmpty()), replace = true,",
        ).forEach { needle ->
            assertTrue("missing: $needle", apply.contains(needle))
        }
        val replaceCalls = Regex("applyPrefs\\(").findAll(apply).count()
        assertTrue("applyPrefs must be called for app/folders/EQ", replaceCalls >= 3)
        assertTrue(apply.contains("BackupPrefPolicy.restoreable(payload.prefs.orEmpty()), replace = true,"))
        assertTrue(apply.contains("BackupPrefPolicy.sanitizeFolders(payload.folders.orEmpty()), replace = true,"))
        assertTrue(apply.contains("BackupPrefPolicy.restoreableEq(payload.eqPrefs.orEmpty()), replace = true,"))
    }

    // ----------------------------------------------------------------- H9

    @Test
    fun `v2 encryption is authenticated and encodes the iteration count`() {
        val plain = """{"format":"myusiq-backup","formatVersion":3}""".toByteArray(Charsets.UTF_8)
        val first = BackupCrypto.encrypt(plain, "hunter2")
        val second = BackupCrypto.encrypt(plain, "hunter2")

        assertEquals("MYSQENC2", String(first, 0, 8, Charsets.US_ASCII))
        assertEquals(120_000, ByteBuffer.wrap(first, 8, 4).int)
        assertTrue(BackupCrypto.isEncrypted(first))
        assertFalse("random IV must make every file different", first.contentEquals(second))
        assertArrayEquals(plain, BackupCrypto.decrypt(first, "hunter2"))
        assertArrayEquals(plain, BackupCrypto.decrypt(second, "hunter2"))
    }

    @Test
    fun `v2 tamper and wrong password both fail as wrong password`() {
        val plain = """{"format":"myusiq-backup","formatVersion":3}""".toByteArray(Charsets.UTF_8)
        val bytes = BackupCrypto.encrypt(plain, "hunter2")

        assertWrongPassword { BackupCrypto.decrypt(bytes, "wrong") }

        // Flip a ciphertext byte.
        val bodyTampered = bytes.copyOf()
        bodyTampered[bodyTampered.size - 1] = (bodyTampered[bodyTampered.size - 1].toInt() xor 0x01).toByte()
        assertWrongPassword { BackupCrypto.decrypt(bodyTampered, "hunter2") }

        // Change the authenticated header (iteration count).
        val headerTampered = bytes.copyOf()
        headerTampered[11] = (headerTampered[11].toInt() xor 0x01).toByte()
        assertWrongPassword { BackupCrypto.decrypt(headerTampered, "hunter2") }

        // Truncated file.
        assertWrongPassword { BackupCrypto.decrypt(bytes.copyOf(bytes.size - 4), "hunter2") }
    }

    @Test
    fun `v1 tagged files still open with their password`() {
        val plain = """{"format":"myusiq-backup","formatVersion":2}""".toByteArray(Charsets.UTF_8)
        val v1 = "MYSQENC1".toByteArray(Charsets.US_ASCII) + legacyBlob(plain, "old-pass")

        assertTrue(BackupCrypto.isEncrypted(v1))
        assertArrayEquals(plain, BackupCrypto.decrypt(v1, "old-pass"))
        assertWrongPassword { BackupCrypto.decrypt(v1, "wrong") }
        assertNull(BackupManager.readText(v1, null))
        assertEquals(String(plain), BackupManager.readText(v1, "old-pass"))
    }

    // ---------------------------------------------------------------- H11

    @Test
    fun `legacy untagged encrypted files are detected and open with their password`() {
        val json = """{"format":"myusiq-backup","formatVersion":2,"appVersion":"1.8.2"}"""
        val legacy = legacyBlob(json.toByteArray(Charsets.UTF_8), "legacy-pass")

        assertFalse(BackupCrypto.isEncrypted(legacy))
        assertTrue("legacy binary must look encrypted", BackupCrypto.looksLegacyEncrypted(legacy))
        assertArrayEquals(json.toByteArray(Charsets.UTF_8), BackupCrypto.decryptLegacy(legacy, "legacy-pass"))
        assertWrongPassword { BackupCrypto.decryptLegacy(legacy, "wrong") }

        // No password: readText says "locked" (null), not gibberish text.
        assertNull(BackupManager.readText(legacy, null))
        // Correct password: opens.
        assertEquals(json, BackupManager.readText(legacy, "legacy-pass"))
        // Wrong password: wrong password, not "not a backup".
        assertWrongPassword { BackupManager.readText(legacy, "wrong") }
    }

    @Test
    fun `plain json is not flagged as legacy encrypted`() {
        val json = """{"format":"myusiq-backup","formatVersion":3}""".toByteArray(Charsets.UTF_8)
        assertFalse(BackupCrypto.looksLegacyEncrypted(json))
        assertFalse(BackupCrypto.isEncrypted(json))
        assertEquals(String(json), BackupManager.readText(json, null))
        assertWrongPassword { BackupManager.readText(json, "typed-by-mistake") }
    }

    @Test
    fun `short files and plain text are not treated as legacy encrypted`() {
        assertFalse(BackupCrypto.looksLegacyEncrypted("hello world".toByteArray()))
        assertFalse(BackupCrypto.looksLegacyEncrypted(ByteArray(10) { 1 }))
    }

    // ---------------------------------------------------------------- H10

    @Test
    fun `ids with missing or blank paths are scanned regardless of numeric shape`() {
        val missing = BackupManager.idsMissingPath(
            referencedIds = listOf("123", "456", "789", "000"),
            pathById = mapOf("123" to "/music/a.mp3", "456" to "", "789" to "   "),
        )
        assertEquals(setOf("456", "789", "000"), missing)
    }

    // ------------------------------------------------------- M3 / source

    @Test
    fun `restore resolves paths only against the scanned library`() {
        val planner = source("app/src/main/java/com/music/myusiq/utils/backup/BackupRestorePlanner.kt")
        assertTrue(planner.contains("existingPaths: Set<String> = emptySet()"))
        assertTrue(planner.contains("if (key in existingPaths)"))
        val manager = source("app/src/main/java/com/music/myusiq/utils/BackupManager.kt")
        assertTrue(manager.contains("existingPaths"))
        assertTrue(manager.contains("scanAllSongs(deep = true)"))
    }

    // ---------------------------------------------- Android-only contracts

    @Test
    fun `h2 pending export and restore state survives instance state`() {
        val maintenance = source("app/src/main/java/com/music/myusiq/ui/MaintenanceSettingsFragment.kt")
        listOf(
            "pendingExportAuthorized",
            "pendingExportPasswordSet",
            "KEY_EXPORT_PASSWORD",
            "KEY_RESTORE_URI",
            "KEY_RECOVERY_COPY",
            "KEY_SCHEDULED_CONFIG",
            "restorePendingState",
            "BackupManager.deleteDocument",
        ).forEach { needle ->
            assertTrue("missing: $needle", maintenance.contains(needle))
        }
        val save = maintenance.substringAfter("override fun onSaveInstanceState")
            .substringBefore("private fun restorePendingState")
        assertTrue(save.contains("KEY_EXPORT_AUTHORIZED"))
    }

    @Test
    fun `h3 setup restore is single flight and cancels on destroy`() {
        val setup = source("app/src/main/java/com/music/myusiq/ui/SetupActivity.kt")
        assertTrue(setup.contains("setupRestoreInFlight"))
        val destroy = setup.substringAfter("override fun onDestroy()")
        assertTrue(destroy.contains("setupRestoreCancelled = true"))
        val start = setup.substringAfter("private fun startSetupRestore")
        assertTrue(start.contains("if (setupRestoreInFlight) return"))
        assertTrue(start.contains("finally"))
    }

    @Test
    fun `h12 quarantine keeps originals when any sidecar is not preserved`() {
        val db = source("app/src/main/java/com/music/myusiq/DatabaseProvider.kt")
        assertTrue(db.contains("QuarantineOutcome"))
        assertTrue(db.contains("allPreserved"))
        assertTrue(db.contains("if (!outcome.allPreserved)"))
        val quarantine = db.substringAfter("private fun quarantine(context: Context)")
        assertTrue(quarantine.contains("failed.add(source)"))
        assertTrue(quarantine.contains("handled"))
    }

    @Test
    fun `h15 metadata backups use private encrypted storage only`() {
        val utils = source("app/src/main/java/com/music/myusiq/utils/MetadataBackupUtils.kt")
        assertTrue(utils.contains("context.filesDir"))
        assertTrue(utils.contains("KeystoreSecretBox.encrypt"))
        assertTrue(utils.contains("KeystoreSecretBox.decrypt"))
        assertFalse(utils.contains("saveToPublicMediaStore"))
        assertFalse(utils.contains("readFromPublicMediaStore"))
        assertFalse(utils.contains("saveHistoryToPublicMediaStore"))
        assertFalse(utils.contains("readHistoryFromPublicMediaStore"))
        assertFalse(utils.contains("getPublicBackupFile"))
        assertFalse(utils.contains("getPublicHistoryFile"))
        assertFalse(utils.contains("getExternalStoragePublicDirectory"))
    }

    @Test
    fun `m22 scheduled password is encrypted at rest and not prefilled`() {
        val scheduler = source("app/src/main/java/com/music/myusiq/utils/ScheduledBackupScheduler.kt")
        assertTrue(scheduler.contains("KeystoreSecretBox.encrypt"))
        assertTrue(scheduler.contains("KeystoreSecretBox.decrypt"))
        val box = source("app/src/main/java/com/music/myusiq/utils/KeystoreSecretBox.kt")
        assertTrue(box.contains("AES/GCM/NoPadding"))
        assertTrue(box.contains("AndroidKeyStore"))
        val maintenance = source("app/src/main/java/com/music/myusiq/ui/MaintenanceSettingsFragment.kt")
        assertFalse(maintenance.contains("setText(ScheduledBackupScheduler.password"))
    }

    @Test
    fun `m23 scheduled export does not update the manual backup time`() {
        val worker = source("app/src/main/java/com/music/myusiq/service/ScheduledBackupWorker.kt")
        assertTrue(worker.contains("updateManualTimestamp = false"))
        val manager = source("app/src/main/java/com/music/myusiq/utils/BackupManager.kt")
        assertTrue(manager.contains("if (updateManualTimestamp)"))
    }

    // ------------------------------------------------------------- helpers

    private fun assertWrongPassword(block: () -> Unit) {
        try {
            block()
            fail("expected WrongPasswordException")
        } catch (expected: WrongPasswordException) {
            // pass
        }
    }

    private fun key(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    /** Builds the old untagged `salt | iv | AES-CBC ciphertext` layout. */
    private fun legacyBlob(plain: ByteArray, password: String): ByteArray {
        val salt = ByteArray(16) { (it + 1).toByte() }
        val iv = ByteArray(16) { (it + 17).toByte() }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, BackupCrypto.ITERATIONS_V1), IvParameterSpec(iv))
        return salt + iv + cipher.doFinal(plain)
    }

    private fun source(path: String): String {
        val candidates = listOf(File(path), File("../$path"))
        val file = candidates.firstOrNull { it.exists() } ?: error("Missing file: $path")
        return file.readText().replace("\r\n", "\n")
    }
}
