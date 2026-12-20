package com.music.myusiq.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.music.myusiq.R
import com.music.myusiq.utils.AppLog as Log
import com.music.myusiq.utils.BackupManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Which transfer is running. */
enum class BackupJobKind { EXPORT, RESTORE }

/** Progress for one file shown below the main transfer bar. */
data class BackupFileProgress(
    val name: String = "",
    /** 0 to 100. */
    val progress: Int = 0,
)

/**
 * What the backup job is doing now. The screen watches this, and the job keeps
 * running when the screen is gone.
 */
data class BackupJobStatus(
    val id: Long = 0L,
    val running: Boolean = false,
    val kind: BackupJobKind? = null,
    /** 0 to 100. */
    val progress: Int = 0,
    /** One row for each file in the transfer. */
    val files: List<BackupFileProgress> = emptyList(),
    val exportResult: BackupManager.ExportResult? = null,
    val restoreResult: BackupManager.RestoreResult? = null,
)

/**
 * One process-wide place for the running job. The service writes it, the
 * settings screen reads it, so a rotation or a closed screen does not lose the
 * job or its result.
 */
object BackupJobState {
    private val _status = MutableStateFlow(BackupJobStatus())
    val status: StateFlow<BackupJobStatus> = _status.asStateFlow()

    private var counter = 0L

    internal fun nextId(): Long = ++counter

    internal fun start(id: Long, kind: BackupJobKind, fileName: String? = null) {
        _status.value = BackupJobStatus(
            id = id,
            running = true,
            kind = kind,
            progress = 0,
            files = listOfNotNull(fileName?.takeIf { it.isNotBlank() }?.let { BackupFileProgress(it, 0) }),
        )
    }

    internal fun progress(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        val current = _status.value
        _status.value = current.copy(
            progress = clamped,
            files = current.files.map { it.copy(progress = clamped) },
        )
    }

    internal fun finish(
        id: Long,
        kind: BackupJobKind,
        exportResult: BackupManager.ExportResult? = null,
        restoreResult: BackupManager.RestoreResult? = null,
    ) {
        _status.value = BackupJobStatus(
            id = id,
            running = false,
            kind = kind,
            progress = 100,
            exportResult = exportResult,
            restoreResult = restoreResult,
        )
    }
}

/**
 * Runs a backup export or a restore as a foreground job.
 *
 * A backup of a large library can take longer than the screen the user
 * started it from. As a foreground job it keeps going, and the ongoing
 * notification shows the progress after the user leaves the screen. The
 * export file is deleted by [BackupManager] when the job does not finish.
 */
class BackupService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var cancelRequested = false

    @Volatile
    private var running = false

    private var jobId = 0L
    private var kind: BackupJobKind = BackupJobKind.EXPORT

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                cancelRequested = true
                if (!running) stopSelf()
                return START_NOT_STICKY
            }
            ACTION_EXPORT, ACTION_RESTORE -> {
                if (running) return START_NOT_STICKY
                val uri = intent.getStringExtra(EXTRA_URI)?.toUri()
                if (uri == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                kind = if (intent.action == ACTION_EXPORT) {
                    BackupJobKind.EXPORT
                } else {
                    BackupJobKind.RESTORE
                }
                val password = intent.getStringExtra(EXTRA_PASSWORD)
                val sections = com.music.myusiq.utils.backup.BackupSections.decode(
                    intent.getStringExtra(EXTRA_SECTIONS)
                )
                val mode = intent.getStringExtra(EXTRA_MODE)
                    ?.let { name -> runCatching { BackupManager.RestoreMode.valueOf(name) }.getOrNull() }
                    ?: BackupManager.RestoreMode.REPLACE

                running = true
                cancelRequested = false
                jobId = BackupJobState.nextId()
                val fileName = intent.getStringExtra(EXTRA_FILE_NAME)?.takeIf { it.isNotBlank() }
                    ?: uri.lastPathSegment ?: if (kind == BackupJobKind.EXPORT) "myusiq_backup.json" else "backup.json"
                BackupJobState.start(jobId, kind, fileName)
                startInForeground(0)
                scope.launch { runJob(uri, password, mode, sections) }
                return START_NOT_STICKY
            }
        }
        stopSelf()
        return START_NOT_STICKY
    }

    private suspend fun runJob(uri: Uri, password: String?, mode: BackupManager.RestoreMode, sections: com.music.myusiq.utils.backup.BackupSections = com.music.myusiq.utils.backup.BackupSections.ALL) {
        var exportResult: BackupManager.ExportResult? = null
        var restoreResult: BackupManager.RestoreResult? = null
        try {
            if (kind == BackupJobKind.EXPORT) {
                exportResult = BackupManager.exportToUri(
                    this,
                    uri,
                    password = password,
                    onProgress = { fraction -> publish((fraction * 100).toInt()) },
                    shouldContinue = { !cancelRequested },
                    sections = sections,
                )
            } else {
                restoreResult = BackupManager.restoreFromUri(
                    this,
                    uri,
                    mode,
                    password = password,
                    onProgress = { fraction -> publish((fraction * 100).toInt()) },
                    shouldContinue = { !cancelRequested },
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (kind == BackupJobKind.EXPORT) {
                exportResult = BackupManager.ExportResult.Cancelled
            } else {
                restoreResult = BackupManager.RestoreResult.Cancelled
            }
        } catch (e: Exception) {
            Log.e(TAG, "Backup job failed", e)
            if (kind == BackupJobKind.EXPORT) {
                exportResult = BackupManager.ExportResult.Failed(e.message ?: e.javaClass.simpleName)
            } else {
                restoreResult = BackupManager.RestoreResult.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
        BackupJobState.finish(jobId, kind, exportResult, restoreResult)
        postResult(exportResult, restoreResult)
        running = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun publish(percent: Int) {
        BackupJobState.progress(percent)
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, progressNotification(percent))
        } catch (e: SecurityException) {
            // Notifications are off: the job still runs and the screen still
            // shows the bar.
            Log.w(TAG, "Could not update the backup notification", e)
        }
    }

    private fun startInForeground(percent: Int) {
        try {
            startForeground(NOTIFICATION_ID, progressNotification(percent))
        } catch (e: Exception) {
            Log.e(TAG, "Could not start the backup job in the foreground", e)
        }
    }

    private fun progressNotification(percent: Int): Notification {
        ensureChannel()
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(
                getString(
                    if (kind == BackupJobKind.EXPORT) R.string.backup_job_export_title
                    else R.string.backup_job_restore_title
                )
            )
            .setContentText(getString(R.string.backup_job_progress, percent.coerceIn(0, 100)))
            .setProgress(100, percent.coerceIn(0, 100), false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.backup_job_cancel), cancelPendingIntent())
            .build()
    }

    private fun postResult(
        exportResult: BackupManager.ExportResult?,
        restoreResult: BackupManager.RestoreResult?,
    ) {
        ensureChannel()
        val text = when {
            kind == BackupJobKind.EXPORT -> when (exportResult) {
                BackupManager.ExportResult.Success -> getString(R.string.backup_job_export_done)
                BackupManager.ExportResult.Cancelled -> getString(R.string.backup_cancelled)
                else -> getString(R.string.backup_job_failed_title)
            }
            else -> when (restoreResult) {
                is BackupManager.RestoreResult.Success -> getString(R.string.backup_job_restore_done)
                BackupManager.RestoreResult.Cancelled -> getString(R.string.restore_cancelled)
                else -> getString(R.string.backup_job_failed_title)
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            try {
                NotificationManagerCompat.from(this).notify(
                    RESULT_NOTIFICATION_ID,
                    NotificationCompat.Builder(this, CHANNEL_ID)
                        .setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentTitle(text)
                        .setAutoCancel(true)
                        .setPriority(NotificationCompat.PRIORITY_LOW)
                        .build(),
                )
            } catch (e: Exception) {
                Log.w(TAG, "Could not post the backup result", e)
            }
        }
    }

    private fun cancelPendingIntent(): PendingIntent = PendingIntent.getService(
        this,
        CANCEL_REQUEST_CODE,
        Intent(this, BackupService::class.java).setAction(ACTION_CANCEL),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun ensureChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.backup_job_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.backup_job_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        if (running) {
            val exportResult = if (kind == BackupJobKind.EXPORT) BackupManager.ExportResult.Cancelled else null
            val restoreResult = if (kind == BackupJobKind.RESTORE) BackupManager.RestoreResult.Cancelled else null
            BackupJobState.finish(jobId, kind, exportResult, restoreResult)
            running = false
            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "BackupService"
        private const val CHANNEL_ID = "backup_job"
        private const val NOTIFICATION_ID = 4201
        private const val RESULT_NOTIFICATION_ID = 4202
        private const val CANCEL_REQUEST_CODE = 4203

        private const val ACTION_EXPORT = "com.music.myusiq.action.BACKUP_EXPORT"
        private const val ACTION_RESTORE = "com.music.myusiq.action.BACKUP_RESTORE"
        private const val ACTION_CANCEL = "com.music.myusiq.action.BACKUP_CANCEL"

        private const val EXTRA_URI = "backup_uri"
        private const val EXTRA_PASSWORD = "backup_password"
        private const val EXTRA_MODE = "backup_mode"
        private const val EXTRA_FILE_NAME = "backup_file_name"
        private const val EXTRA_SECTIONS = "backup_sections"

        fun startExport(
            context: Context,
            uri: Uri,
            password: String?,
            sections: com.music.myusiq.utils.backup.BackupSections =
                com.music.myusiq.utils.backup.BackupSections.ALL,
        ): Boolean = start(context, ACTION_EXPORT, uri, password, null, sections)

        fun startRestore(
            context: Context,
            uri: Uri,
            password: String?,
            mode: BackupManager.RestoreMode,
        ): Boolean = start(context, ACTION_RESTORE, uri, password, mode)

        /** Asks the running job to stop between two chunks. */
        fun cancel(context: Context) {
            try {
                context.startService(Intent(context, BackupService::class.java).setAction(ACTION_CANCEL))
            } catch (e: Exception) {
                Log.w(TAG, "Could not cancel the backup job", e)
            }
        }

        private fun start(
            context: Context,
            action: String,
            uri: Uri,
            password: String?,
            mode: BackupManager.RestoreMode?,
            sections: com.music.myusiq.utils.backup.BackupSections =
                com.music.myusiq.utils.backup.BackupSections.ALL,
        ): Boolean {
            val fileName = if (action == ACTION_EXPORT) "myusiq_backup.json" else (uri.lastPathSegment ?: "backup.json")
            val intent = Intent(context, BackupService::class.java).apply {
                this.action = action
                putExtra(EXTRA_URI, uri.toString())
                putExtra(EXTRA_PASSWORD, password)
                putExtra(EXTRA_FILE_NAME, fileName)
                mode?.let { putExtra(EXTRA_MODE, it.name) }
                putExtra(EXTRA_SECTIONS, sections.encode())
            }
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (e: Exception) {
                Log.e(TAG, "Could not start the backup job", e)
                false
            }
        }
    }
}
