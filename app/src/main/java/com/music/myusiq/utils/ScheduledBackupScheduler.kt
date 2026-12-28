package com.music.myusiq.utils

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.music.myusiq.service.ScheduledBackupWorker
import java.util.concurrent.TimeUnit

/**
 * Settings and WorkManager scheduling for the scheduled local encrypted backup
 * (F2). The backup goes to a folder the user picked with the SAF tree picker;
 * no new permission is needed.
 */
object ScheduledBackupScheduler {

    const val WORK_NAME = "MyusiqScheduledBackup"
    const val PREFS_NAME = "scheduled_backup_prefs"

    const val KEY_ENABLED = "enabled"
    const val KEY_TREE_URI = "tree_uri"
    const val KEY_PASSWORD = "password"
    const val KEY_INTERVAL_DAYS = "interval_days"
    const val KEY_RETENTION = "retention"
    const val KEY_LAST_RUN_AT = "last_run_at"
    const val KEY_LAST_OK = "last_ok"
    const val KEY_LAST_MESSAGE = "last_message"
    const val KEY_FAIL_STREAK = "fail_streak"

    fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun treeUri(context: Context): String? =
        prefs(context).getString(KEY_TREE_URI, null)?.takeIf { it.isNotBlank() }

    fun password(context: Context): String? {
        val stored = prefs(context).getString(KEY_PASSWORD, null)?.takeIf { it.isNotEmpty() }
            ?: return null
        if (KeystoreSecretBox.isEncrypted(stored)) {
            return KeystoreSecretBox.decrypt(stored)
        }
        // Legacy plaintext value: migrate it to the Keystore-backed box.
        val encrypted = KeystoreSecretBox.encrypt(stored)
        if (encrypted != null) {
            prefs(context).edit().putString(KEY_PASSWORD, encrypted).apply()
        }
        return stored
    }

    /** True when a password value is stored, even if it can no longer be decrypted. */
    fun hasStoredPassword(context: Context): Boolean =
        !prefs(context).getString(KEY_PASSWORD, null).isNullOrEmpty()

    /**
     * True when a password was saved but the Keystore can no longer decrypt it
     * (for example after a backup restore onto a new device). Shown separately
     * from "no password set" so the user knows to enter it again.
     */
    fun passwordDecryptFailed(context: Context): Boolean =
        hasStoredPassword(context) && password(context) == null

    fun intervalDays(context: Context): Int =
        ScheduledBackupPolicy.sanitizeIntervalDays(
            prefs(context).getInt(KEY_INTERVAL_DAYS, ScheduledBackupPolicy.DEFAULT_INTERVAL_DAYS)
        )

    fun retention(context: Context): Int =
        ScheduledBackupPolicy.sanitizeRetention(
            prefs(context).getInt(KEY_RETENTION, ScheduledBackupPolicy.DEFAULT_RETENTION)
        )

    fun lastRunAt(context: Context): Long = prefs(context).getLong(KEY_LAST_RUN_AT, 0L)

    fun lastRunOk(context: Context): Boolean? =
        if (prefs(context).contains(KEY_LAST_OK)) prefs(context).getBoolean(KEY_LAST_OK, false) else null

    fun lastMessage(context: Context): String =
        prefs(context).getString(KEY_LAST_MESSAGE, "").orEmpty()

    /**
     * Saves the settings and starts or stops the periodic work.
     * Returns false without changing anything when a password was given but
     * the Keystore could not encrypt it — the password is never stored as
     * plaintext.
     */
    fun saveConfig(
        context: Context,
        enabled: Boolean,
        treeUri: String?,
        backupPassword: String?,
        intervalDays: Int,
        keepCount: Int,
    ): Boolean {
        val existingStored = prefs(context).getString(KEY_PASSWORD, null)?.takeIf { it.isNotEmpty() }
        // A blank password means "keep the saved one"; it is never rewritten as plaintext.
        val newPassword = backupPassword?.takeIf { it.isNotEmpty() }
        val encrypted = newPassword?.let { KeystoreSecretBox.encrypt(it) }
        if (newPassword != null && encrypted == null) {
            AppLog.w("ScheduledBackupScheduler", "Keystore unavailable; not saving backup config")
            return false
        }
        val storedPassword = encrypted ?: existingStored
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putString(KEY_TREE_URI, treeUri?.takeIf { it.isNotBlank() })
            .putString(KEY_PASSWORD, storedPassword)
            .putInt(KEY_INTERVAL_DAYS, ScheduledBackupPolicy.sanitizeIntervalDays(intervalDays))
            .putInt(KEY_RETENTION, ScheduledBackupPolicy.sanitizeRetention(keepCount))
            .apply()
        if (enabled) schedule(context) else cancel(context)
        return true
    }

    fun schedule(context: Context) {
        val days = intervalDays(context).toLong()
        val request = PeriodicWorkRequestBuilder<ScheduledBackupWorker>(days, TimeUnit.DAYS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiresBatteryNotLow(true)
                    .build()
            )
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(WORK_NAME)
    }

    fun markResult(context: Context, ok: Boolean, message: String) {
        val editor = prefs(context).edit()
            .putLong(KEY_LAST_RUN_AT, System.currentTimeMillis())
            .putBoolean(KEY_LAST_OK, ok)
            .putString(KEY_LAST_MESSAGE, message.take(300))
        if (ok) editor.remove(KEY_FAIL_STREAK)
        editor.apply()
    }

    /** Counts consecutive transient failures so retries are capped. */
    fun recordFailure(context: Context): Int {
        val prefs = prefs(context)
        val streak = prefs.getInt(KEY_FAIL_STREAK, 0) + 1
        prefs.edit().putInt(KEY_FAIL_STREAK, streak).apply()
        return streak
    }
}
