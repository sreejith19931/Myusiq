package com.music.myusiq.service

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.music.myusiq.R
import com.music.myusiq.utils.BackupManager
import com.music.myusiq.utils.ScheduledBackupPolicy
import com.music.myusiq.utils.ScheduledBackupScheduler
import com.music.myusiq.utils.AppLog as Log

/**
 * Writes one encrypted local backup into the SAF folder the user picked and
 * keeps only the newest N copies (F2). Runs fully offline.
 */
class ScheduledBackupWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        if (!ScheduledBackupScheduler.isEnabled(context)) return Result.success()

        val tree = ScheduledBackupScheduler.treeUri(context)
            ?: return failPermanent(context, context.getString(R.string.i18n_scheduled_no_folder))
        val password = ScheduledBackupScheduler.password(context)
        if (password == null) {
            val message = if (ScheduledBackupScheduler.passwordDecryptFailed(context)) {
                context.getString(R.string.i18n_scheduled_password_decrypt_failed)
            } else {
                context.getString(R.string.i18n_scheduled_no_password)
            }
            return failPermanent(context, message)
        }

        return try {
            val folder = DocumentFile.fromTreeUri(context, Uri.parse(tree))
            if (folder == null || !folder.exists() || !folder.canWrite()) {
                return failPermanent(context, context.getString(R.string.i18n_scheduled_folder_unwritable))
            }

            val newName = ScheduledBackupPolicy.fileName(System.currentTimeMillis())
            val existingNames = folder.listFiles()
                .mapNotNull { it.name }
                .filter(ScheduledBackupPolicy::isBackupName)

            val document = folder.createFile("application/octet-stream", newName)
                ?: return fail(context, context.getString(R.string.i18n_scheduled_create_failed))
            val written = BackupManager.exportToUri(
                context,
                document.uri,
                password = password,
                updateManualTimestamp = false,
            )
            if (written !is BackupManager.ExportResult.Success) {
                runCatching { document.delete() }
                val reason = (written as? BackupManager.ExportResult.Failed)?.message ?: context.getString(R.string.i18n_scheduled_export_failed)
                return fail(context, reason)
            }

            val actualName = document.name ?: newName
            val keep = ScheduledBackupScheduler.retention(context)
            val toDelete = ScheduledBackupPolicy.planRetention(existingNames, actualName, keep)
            val deleted = toDelete.count { name ->
                val old = folder.findFile(name)
                old != null && runCatching { old.delete() }.getOrDefault(false)
            }

            ScheduledBackupScheduler.markResult(
                context,
                ok = true,
                message = if (deleted > 0) {
                    context.getString(R.string.i18n_scheduled_saved_with_removed, actualName, deleted)
                } else {
                    context.getString(R.string.i18n_scheduled_saved, actualName)
                },
            )
            Result.success()
        } catch (e: Exception) {
            Log.w("ScheduledBackup", "Scheduled backup failed", e)
            fail(context, e.message ?: e.javaClass.simpleName)
        }
    }

    private fun fail(context: Context, message: String): Result {
        val streak = ScheduledBackupScheduler.recordFailure(context)
        ScheduledBackupScheduler.markResult(context, ok = false, message = message)
        // Transient I/O errors retry, but not forever.
        return if (streak >= MAX_TRANSIENT_RETRIES) Result.failure() else Result.retry()
    }

    /** Configuration errors cannot fix themselves; stop retrying and report. */
    private fun failPermanent(context: Context, message: String): Result {
        ScheduledBackupScheduler.markResult(context, ok = false, message = message)
        return Result.failure()
    }

    private companion object {
        const val MAX_TRANSIENT_RETRIES = 3
    }
}
