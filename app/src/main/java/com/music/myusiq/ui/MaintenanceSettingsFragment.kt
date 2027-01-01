package com.music.myusiq.ui

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.music.myusiq.DatabaseProvider
import com.music.myusiq.service.BackupFileProgress
import com.music.myusiq.service.BackupJobKind
import com.music.myusiq.service.BackupJobState
import com.music.myusiq.service.BackupJobStatus
import com.music.myusiq.service.BackupService
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.BackupManager
import com.music.myusiq.utils.BackupMessages
import com.music.myusiq.utils.MyusiqPrefs
import com.music.myusiq.utils.backup.BackupSections
import com.music.myusiq.utils.ScheduledBackupPolicy
import com.music.myusiq.utils.ScheduledBackupScheduler
import com.music.myusiq.utils.RestoreDialogText
import com.music.myusiq.utils.ThemeUtils
import com.music.myusiq.R
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Pending backup passwords and the scheduled-backup form survive rotation in
 * memory only. Nothing here is ever written to the saved-state Bundle, and
 * process death clears it naturally.
 */
private object RetainedSecrets {
    private val passwords = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Volatile
    var scheduled: Triple<String?, Int, Int>? = null

    fun get(key: String): String? = passwords[key]

    fun put(key: String, value: String?) {
        if (value == null) passwords.remove(key) else passwords[key] = value
    }
}

class MaintenanceSettingsFragment : Fragment(R.layout.fragment_settings_maintenance) {
    private val viewModel: PlaybackViewModel by activityViewModels()

    /** The dialog for a running export or restore. The job runs in BackupService. */
    private var transferDialog: AlertDialog? = null

    /** The job whose result was already shown, so a rotation cannot repeat it. */
    private var handledJobId: Long = 0L

    /**
     * The password typed for the export, kept until the picker returns.
     * Backed by a process-scoped holder so it survives rotation without ever
     * being written to the saved-state Bundle (which can persist to disk).
     */
    private var pendingExportPassword: String?
        get() = RetainedSecrets.get(KEY_EXPORT_PASSWORD)
        set(value) = RetainedSecrets.put(KEY_EXPORT_PASSWORD, value)

    /** True once the user confirmed the export dialog; survives rotation/death. */
    private var pendingExportAuthorized: Boolean = false

    /** True when the pending export must be encrypted, so a lost password aborts it. */
    private var pendingExportPasswordSet: Boolean = false

    /** What the user ticked for the next export. All sections by default. */
    private var pendingExportSections: BackupSections = BackupSections.ALL

    /** The file, mode and password a prompt or the preview will use. */
    private var pendingRestoreUri: Uri? = null
    private var pendingRestoreMode: BackupManager.RestoreMode? = null
    private var pendingRestorePassword: String?
        get() = RetainedSecrets.get(KEY_RESTORE_PASSWORD)
        set(value) = RetainedSecrets.put(KEY_RESTORE_PASSWORD, value)

    /** The copy the user picked in the Recovered data dialog. */
    private var pendingRecoveryCopy: File? = null

    /** Password (null keeps the saved one), interval and retention waiting for the folder picker (F2). */
    private var pendingScheduledConfig: Triple<String?, Int, Int>?
        get() = RetainedSecrets.scheduled
        set(value) { RetainedSecrets.scheduled = value }

    /** Auto-hides the short backup progress/success panel. */
    private val backupPanelHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var backupPanelHideRunnable: Runnable? = null

    // ------------------------------------------- scheduled encrypted backup

    private val scheduledFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            val pending = pendingScheduledConfig
            pendingScheduledConfig = null
            if (uri == null || pending == null) return@registerForActivityResult
            try {
                requireContext().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (_: Exception) {
                Toast.makeText(
                    requireContext(),
                    R.string.feature_scheduled_backup_folder_failed,
                    Toast.LENGTH_LONG,
                ).show()
                return@registerForActivityResult
            }
            val saved = ScheduledBackupScheduler.saveConfig(
                requireContext().applicationContext,
                enabled = true,
                treeUri = uri.toString(),
                backupPassword = pending.first,
                intervalDays = pending.second,
                keepCount = pending.third,
            )
            Toast.makeText(
                requireContext(),
                if (saved) R.string.feature_scheduled_backup_saved else R.string.backup_failed,
                Toast.LENGTH_SHORT,
            ).show()
            updateScheduledSummary()
        }

    private fun showScheduledBackupDialog() {
        val ctx = requireContext()
        val appContext = ctx.applicationContext
        val currentTree = ScheduledBackupScheduler.treeUri(appContext)
        val hasSavedPassword = ScheduledBackupScheduler.hasStoredPassword(appContext)
        val passwordFailed = ScheduledBackupScheduler.passwordDecryptFailed(appContext)
        // Never prefill the saved password: a blank field keeps it as it is.
        val passwordField = passwordInput().apply {
            hint = getString(R.string.feature_scheduled_backup_password)
        }
        val intervalField = EditText(ctx).apply {
            hint = getString(R.string.feature_scheduled_backup_interval)
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            setText(ScheduledBackupScheduler.intervalDays(appContext).toString())
        }
        val retentionField = EditText(ctx).apply {
            hint = getString(R.string.feature_scheduled_backup_retention)
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            setText(ScheduledBackupScheduler.retention(appContext).toString())
        }
        val density = resources.displayMetrics.density
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * density).toInt(), (8 * density).toInt(), (20 * density).toInt(), 0)
            addView(passwordField)
            addView(intervalField)
            addView(retentionField)
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.feature_scheduled_backup_title)
            .setMessage(
                scheduledSummaryText(appContext) + if (passwordFailed) {
                    "\n" + getString(R.string.i18n_scheduled_password_decrypt_failed)
                } else ""
            )
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.feature_scheduled_backup_off_button) { _, _ ->
                val saved = ScheduledBackupScheduler.saveConfig(
                    appContext,
                    enabled = false,
                    treeUri = currentTree,
                    // Null keeps the saved (encrypted) password untouched.
                    backupPassword = null,
                    intervalDays = ScheduledBackupScheduler.intervalDays(appContext),
                    keepCount = ScheduledBackupScheduler.retention(appContext),
                )
                if (!saved) Toast.makeText(ctx, R.string.backup_failed, Toast.LENGTH_SHORT).show()
                updateScheduledSummary()
            }
            .setPositiveButton(R.string.feature_scheduled_backup_save) { _, _ ->
                val pwd = passwordField.text?.toString().orEmpty()
                val days = intervalField.text?.toString()?.trim()?.toIntOrNull()
                val keep = retentionField.text?.toString()?.trim()?.toIntOrNull()
                // A blank field keeps an existing saved password; only a first
                // setup needs one typed.
                if (pwd.isEmpty() && (!hasSavedPassword || passwordFailed)) {
                    val msg = if (passwordFailed) R.string.i18n_scheduled_password_decrypt_failed
                        else R.string.feature_scheduled_backup_missing_password
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                if (days == null || keep == null ||
                    days !in ScheduledBackupPolicy.MIN_INTERVAL_DAYS..ScheduledBackupPolicy.MAX_INTERVAL_DAYS ||
                    keep !in ScheduledBackupPolicy.MIN_RETENTION..ScheduledBackupPolicy.MAX_RETENTION
                ) {
                    Toast.makeText(ctx, R.string.feature_scheduled_backup_invalid, Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val newPassword = pwd.takeIf { it.isNotEmpty() }
                if (currentTree != null) {
                    val saved = ScheduledBackupScheduler.saveConfig(appContext, true, currentTree, newPassword, days, keep)
                    Toast.makeText(
                        ctx,
                        if (saved) R.string.feature_scheduled_backup_saved else R.string.backup_failed,
                        Toast.LENGTH_SHORT,
                    ).show()
                    updateScheduledSummary()
                } else {
                    pendingScheduledConfig = Triple(newPassword, days, keep)
                    try {
                        scheduledFolderLauncher.launch(null)
                    } catch (_: Exception) {
                        pendingScheduledConfig = null
                        Toast.makeText(ctx, R.string.feature_scheduled_backup_folder_failed, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun scheduledSummaryText(appContext: Context): String {
        if (!ScheduledBackupScheduler.isEnabled(appContext)) {
            return appContext.getString(R.string.feature_scheduled_backup_off)
        }
        val parts = mutableListOf<String>()
        if (ScheduledBackupScheduler.passwordDecryptFailed(appContext)) {
            parts.add(appContext.getString(R.string.i18n_scheduled_password_decrypt_failed))
        }
        parts.add(
            appContext.getString(
                R.string.feature_scheduled_backup_on,
                ScheduledBackupScheduler.intervalDays(appContext),
                ScheduledBackupScheduler.retention(appContext),
            )
        )
        ScheduledBackupScheduler.treeUri(appContext)?.let { raw ->
            val name = runCatching {
                androidx.documentfile.provider.DocumentFile.fromTreeUri(appContext, Uri.parse(raw))?.name
            }.getOrNull()
            if (!name.isNullOrBlank()) {
                parts.add(appContext.getString(R.string.feature_scheduled_backup_folder, name))
            }
        }
        val lastAt = ScheduledBackupScheduler.lastRunAt(appContext)
        if (lastAt > 0L) {
            val whenText = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(lastAt))
            val ok = ScheduledBackupScheduler.lastRunOk(appContext) ?: false
            val message = ScheduledBackupScheduler.lastMessage(appContext)
            parts.add(
                appContext.getString(
                    if (ok) R.string.feature_scheduled_backup_last_ok else R.string.feature_scheduled_backup_last_fail,
                    whenText,
                    message,
                )
            )
        } else {
            parts.add(appContext.getString(R.string.feature_scheduled_backup_never))
        }
        return parts.joinToString("\n")
    }

    private fun updateScheduledSummary() {
        val value = view?.findViewById<TextView>(R.id.tvScheduledBackupValue) ?: return
        val appCtx = requireContext().applicationContext
        val text = scheduledSummaryText(appCtx)
        val lastManual = MyusiqPrefs.lastBackupAt(appCtx)
        value.text = if (lastManual > 0L) {
            val whenText = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(lastManual))
            text + "\n" + appCtx.getString(R.string.backup_last_manual, whenText)
        } else text
    }

    // ----------------------------------------------------------------- export

    private val createBackupLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            val authorized = pendingExportAuthorized
            val passwordSet = pendingExportPasswordSet
            val password = pendingExportPassword
            pendingExportAuthorized = false
            pendingExportPasswordSet = false
            pendingExportPassword = null
            if (uri == null) {
                pendingExportSections = BackupSections.ALL
                return@registerForActivityResult
            }
            if (!authorized || (passwordSet && password == null)) {
                // The confirm state was lost (for example after process death):
                // never fall through to an unencrypted export. Remove the empty
                // document the picker created and report the failure.
                runCatching { BackupManager.deleteDocument(requireContext().applicationContext, uri) }
                pendingExportSections = BackupSections.ALL
                showBackupPanel(R.string.backup_failed, percent = null)
                hideBackupPanelLater()
                Toast.makeText(requireContext(), R.string.backup_failed, Toast.LENGTH_LONG).show()
                return@registerForActivityResult
            }
            startExport(uri, password)
        }

    /**
     * A password is optional. The dialog says, in one plain line, that a file
     * without one can be read by anyone who opens it.
     */
    private fun askPasswordThenExport() {
        // Step one: pick what goes into the file. Step two: optional password.
        val ctx = requireContext()
        val checks = listOf(
            R.string.backup_section_playlists to true,
            R.string.backup_section_favorites to true,
            R.string.backup_section_history to true,
            R.string.backup_section_edits to true,
            R.string.backup_section_lyrics to true,
            R.string.backup_section_settings to true,
        ).map { (labelRes, checked) ->
            android.widget.CheckBox(ctx).apply {
                text = ctx.getString(labelRes)
                isChecked = checked
                setPadding(0, 8, 0, 8)
            }
        }
        val density = resources.displayMetrics.density
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * density).toInt(), (8 * density).toInt(), (20 * density).toInt(), 0)
            checks.forEach { addView(it) }
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.backup_pick_title)
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.backup_pick_next) { _, _ ->
                val sections = BackupSections(
                    playlists = checks[0].isChecked,
                    favorites = checks[1].isChecked,
                    history = checks[2].isChecked,
                    edits = checks[3].isChecked,
                    lyrics = checks[4].isChecked,
                    settings = checks[5].isChecked,
                )
                if (sections.isEmpty) {
                    Toast.makeText(ctx, R.string.backup_pick_empty, Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                pendingExportSections = sections
                showPasswordDialog(
                    titleRes = R.string.backup_password_title,
                    messageRes = R.string.backup_password_message,
                    positiveRes = R.string.backup_password_export,
                    optionalLine = true,
                ) { password ->
                    pendingExportPassword = password.takeIf { it.isNotEmpty() }
                    pendingExportPasswordSet = pendingExportPassword != null
                    pendingExportAuthorized = true
                    createBackupLauncher.launch("myusiq_backup.json")
                }
            }
            .show()
    }

    private fun startExport(uri: Uri, password: String?) {
        showBackupPanel(R.string.backup_in_progress, percent = 0)
        val dialog = showTransferDialog(getString(R.string.backup_in_progress))
        val sections = pendingExportSections
        pendingExportSections = BackupSections.ALL
        if (!BackupService.startExport(requireContext().applicationContext, uri, password, sections)) {
            dialog.dismiss()
            transferDialog = null
            showBackupPanel(R.string.backup_failed, percent = null)
            hideBackupPanelLater()
            Toast.makeText(requireContext(), R.string.backup_failed, Toast.LENGTH_LONG).show()
        }
    }

    // ---------------------------------------------------------------- restore

    private val restoreBackupLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) {
                pendingRestorePassword = null
                return@registerForActivityResult
            }
            openRestorePreview(uri)
        }

    /**
     * Reads the file for the preview. A locked file asks for its password
     * first, so the preview and the restore can both use it.
     */
    private fun openRestorePreview(uri: Uri, password: String? = null) {
        val appContext = requireContext().applicationContext
        requireActivity().lifecycleScope.launch {
            val preview = BackupManager.inspectBackup(appContext, uri, password)
            if (!isAdded) return@launch
            if (preview == null) {
                Toast.makeText(
                    requireContext(),
                    getString(
                        if (password != null) R.string.restore_wrong_password
                        else R.string.restore_not_a_backup
                    ),
                    Toast.LENGTH_LONG,
                ).show()
                return@launch
            }
            if (preview.passwordRequired) {
                if (password != null) {
                    // A password was already tried and did not open the file
                    // (including legacy encrypted backups): say so rather than
                    // asking the same question again.
                    Toast.makeText(
                        requireContext(),
                        R.string.restore_wrong_password,
                        Toast.LENGTH_LONG,
                    ).show()
                    return@launch
                }
                showPasswordDialog(
                    titleRes = R.string.backup_password_restore_title,
                    messageRes = R.string.backup_password_restore_message,
                    positiveRes = R.string.restore_data,
                    optionalLine = false,
                ) { typed -> openRestorePreview(uri, typed) }
                return@launch
            }
            pendingRestoreUri = uri
            pendingRestorePassword = password
            showRestorePreviewDialog(uri, preview, password)
        }
    }

    /** Asks for the password of an encrypted backup before showing its preview. */
    private fun showRestorePasswordDialog(uri: Uri) {
        val input = passwordInput()
        val appContext = requireContext().applicationContext
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.restore_password_title)
            .setMessage(R.string.restore_password_message)
            .setView(wrapInput(input))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val password = input.text?.toString().orEmpty()
                requireActivity().lifecycleScope.launch {
                    val preview = BackupManager.inspectBackup(appContext, uri, password)
                    if (!isAdded) return@launch
                    if (preview == null || preview.passwordRequired) {
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.restore_wrong_password),
                            Toast.LENGTH_LONG,
                        ).show()
                    } else {
                        showRestorePreviewDialog(uri, preview, password)
                    }
                }
            }
            .show()
    }

    private fun passwordInput(): EditText = EditText(requireContext()).apply {
        hint = getString(R.string.backup_password_hint)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        isSingleLine = true
    }

    private fun wrapInput(input: EditText): View {
        val density = resources.displayMetrics.density
        return LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * density).toInt(), (8 * density).toInt(), (20 * density).toInt(), 0)
            addView(input)
        }
    }

    /**
     * Shows what is in the file before anything is written: the date, the
     * version, the counts and the folders. A user can then see that this is the
     * wrong (or an old) backup before a replace wipes the current library.
     */
    private fun showRestorePreviewDialog(uri: Uri, preview: BackupManager.Preview, password: String?) {
        val date = if (preview.createdAt > 0L) {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(preview.createdAt))
        } else {
            getString(R.string.restore_preview_unknown_date)
        }
        val version = preview.appVersion.ifBlank { getString(R.string.restore_preview_unknown_version) }
        val body = getString(
            R.string.restore_preview_message,
            date,
            version,
            preview.playlists,
            preview.playlistTracks,
            preview.favorites,
            preview.edits,
            preview.historyEntries,
            preview.folders,
            preview.lyricOverrides,
        )
        // Say this before a replace wipes the library, not after.
        val unreadable = if (preview.unreadableFolders > 0) {
            getString(R.string.restore_preview_unreadable, preview.unreadableFolders)
        } else {
            null
        }
        val message = RestoreDialogText.message(
            body = body,
            sortDataNotice = getString(R.string.restore_clears_sort_data),
            modeLine = getString(R.string.restore_mode_message),
            unreadableFoldersLine = unreadable,
        )

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.restore_preview_title)
            .setMessage(message)
            .setNegativeButton(R.string.cancel) { _, _ -> pendingRestorePassword = null }
            .setNeutralButton(R.string.restore_mode_merge) { _, _ ->
                startRestore(uri, BackupManager.RestoreMode.MERGE, pendingRestorePassword)
            }
            .setPositiveButton(R.string.restore_mode_replace, null)
            .show()
        // Replace wipes the current library: give touch feedback and disable
        // the button before the restore starts, so a second tap cannot fire.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.let { button ->
            button.setOnClickListener {
                button.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                button.isEnabled = false
                button.text = getString(R.string.restore_in_progress)
                startRestore(uri, BackupManager.RestoreMode.REPLACE, pendingRestorePassword)
                dialog.dismiss()
            }
        }
    }

    private fun startRestore(
        uri: Uri,
        mode: BackupManager.RestoreMode,
        password: String? = null,
    ) {
        pendingRestoreUri = uri
        pendingRestoreMode = mode
        pendingRestorePassword = password
        val dialog = showTransferDialog(getString(R.string.restore_in_progress))
        val started = BackupService.startRestore(requireContext().applicationContext, uri, password, mode)
        // The service owns the password for the running job; never keep the
        // plaintext copy reachable in the fragment/process after hand-off.
        pendingRestorePassword = null
        if (!started) {
            dialog.dismiss()
            transferDialog = null
            Toast.makeText(requireContext(), R.string.backup_failed, Toast.LENGTH_LONG).show()
        }
    }

    // ------------------------------------------------------------ job status

    /**
     * The job outlives this screen. The screen follows its state when it is
     * visible and shows the result once; the ongoing notification shows the
     * progress while the user is away.
     */
    private fun handleJobStatus(status: BackupJobStatus) {
        if (!isAdded) return
        if (status.running) {
            val dialog = transferDialog?.takeIf { it.isShowing }
                ?: showTransferDialog(
                    getString(
                        if (status.kind == BackupJobKind.RESTORE) R.string.restore_in_progress
                        else R.string.backup_in_progress
                    )
                )
            updateTransferProgress(dialog, status.progress / 100f, status.files)
            if (status.kind == BackupJobKind.EXPORT) {
                showBackupPanel(R.string.backup_in_progress, percent = status.progress)
            }
            return
        }
        if (status.id == 0L || status.id == handledJobId) return
        handledJobId = status.id
        transferDialog?.dismiss()
        transferDialog = null
        when (status.kind) {
            BackupJobKind.EXPORT -> showExportResult(status.exportResult)
            BackupJobKind.RESTORE -> showRestoreResult(status.restoreResult)
            null -> Unit
        }
    }

    private fun showExportResult(result: BackupManager.ExportResult?) {
        if (!isAdded) return
        val message = when (result) {
            BackupManager.ExportResult.Success -> R.string.backup_created
            BackupManager.ExportResult.Cancelled -> R.string.backup_cancelled
            else -> R.string.backup_failed
        }
        // The export just saved the new time, so show it without a screen reopen.
        if (result == BackupManager.ExportResult.Success) updateScheduledSummary()
        showBackupPanel(message, percent = null)
        hideBackupPanelLater()
        Toast.makeText(requireContext(), getString(message), Toast.LENGTH_LONG).show()
    }

    /** Short inline panel so a backup result is visible without catching a toast. */
    private fun showBackupPanel(titleRes: Int, percent: Int?) {
        val root = view ?: return
        val card = root.findViewById<View>(R.id.backupStatusCard) ?: return
        val title = root.findViewById<TextView>(R.id.tvBackupStatusTitle)
        val detail = root.findViewById<TextView>(R.id.tvBackupStatusDetail)
        val progress = root.findViewById<ProgressBar>(R.id.backupStatusProgress)
        backupPanelHideRunnable?.let { backupPanelHandler.removeCallbacks(it) }
        backupPanelHideRunnable = null
        card.isVisible = true
        title.text = getString(titleRes)
        if (percent != null) {
            val safe = percent.coerceIn(0, 100)
            progress.isVisible = true
            progress.progress = safe
            detail.isVisible = true
            detail.text = getString(R.string.backup_job_progress, safe)
        } else {
            progress.isVisible = false
            detail.isVisible = false
        }
    }

    private fun hideBackupPanelLater(delayMs: Long = 4500L) {
        val root = view ?: return
        backupPanelHideRunnable?.let { backupPanelHandler.removeCallbacks(it) }
        val hide = Runnable {
            root.findViewById<View>(R.id.backupStatusCard)?.isVisible = false
        }
        backupPanelHideRunnable = hide
        backupPanelHandler.postDelayed(hide, delayMs)
    }

    private fun showRestoreResult(result: BackupManager.RestoreResult?) {
        // Every terminal state drops the restore password.
        pendingRestorePassword = null
        if (!isAdded) return
        if (result == null) return
        // A locked file needs one more thing from the user, not a failure note.
        if (result == BackupManager.RestoreResult.PasswordRequired) {
            askRestorePassword()
            return
        }
        Toast.makeText(
            requireContext(),
            BackupMessages.of(requireContext(), result),
            Toast.LENGTH_LONG,
        ).show()
        // The database is new but the theme, language and EQ still come from
        // the running app, so offer the restart instead of making the user
        // find it.
        if (result is BackupManager.RestoreResult.Success &&
            result.mode == BackupManager.RestoreMode.REPLACE
        ) {
            showRestartDialog()
        }
    }

    private fun askRestorePassword() {
        val uri = pendingRestoreUri ?: return
        val mode = pendingRestoreMode ?: BackupManager.RestoreMode.REPLACE
        showPasswordDialog(
            titleRes = R.string.backup_password_restore_title,
            messageRes = R.string.backup_password_restore_message,
            positiveRes = R.string.restore_data,
            optionalLine = false,
        ) { password -> startRestore(uri, mode, password) }
    }

    // --------------------------------------------------------------- progress

    private fun showTransferDialog(message: String): AlertDialog {
        transferDialog?.dismiss()
        val content = layoutInflater.inflate(R.layout.dialog_transfer_progress, null)
        content.findViewById<TextView>(R.id.tvTransferMessage).text = message
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(content)
            .setCancelable(false)
            .setNegativeButton(R.string.cancel) { _, _ ->
                // Cancel stops the job between two chunks and rolls a restore
                // back. A half export is deleted by BackupManager.
                BackupService.cancel(requireContext().applicationContext)
            }
            .show()
        transferDialog = dialog
        return dialog
    }

    private fun updateTransferProgress(
        dialog: AlertDialog,
        fraction: Float,
        files: List<BackupFileProgress> = emptyList(),
    ) {
        val bar = dialog.findViewById<ProgressBar>(R.id.progressTransfer) ?: return
        val percent = (fraction * 100f).toInt().coerceIn(0, 100)
        bar.post {
            if (!dialog.isShowing) return@post
            bar.progress = percent
            val container = dialog.findViewById<LinearLayout>(R.id.layoutFileProgress) ?: return@post
            if (container.childCount != files.size) {
                container.removeAllViews()
                val density = resources.displayMetrics.density
                val pad = (8 * density).toInt()
                files.forEachIndexed { index, file ->
                    val row = LinearLayout(requireContext()).apply {
                        orientation = LinearLayout.VERTICAL
                        tag = "file_$index"
                        setPadding(0, pad, 0, 0)
                    }
                    val label = TextView(requireContext()).apply {
                        setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
                        setTextColor(ThemeUtils.getThemeColor(requireContext(), com.google.android.material.R.attr.colorOnSurfaceVariant))
                        text = file.name
                    }
                    val fileBar = ProgressBar(requireContext(), null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100
                        progress = file.progress
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        )
                    }
                    row.addView(label)
                    row.addView(fileBar)
                    container.addView(row)
                }
            }
            files.forEachIndexed { index, file ->
                val row = container.getChildAt(index) as? LinearLayout ?: return@forEachIndexed
                (row.getChildAt(0) as? TextView)?.text = file.name
                (row.getChildAt(1) as? ProgressBar)?.progress = file.progress.coerceIn(0, 100)
            }
        }
    }

    /**
     * One password field for the export and for a locked backup. Nothing is
     * stored: the text leaves with the dialog.
     */
    private fun showPasswordDialog(
        titleRes: Int,
        messageRes: Int,
        positiveRes: Int,
        optionalLine: Boolean,
        onPassword: (String) -> Unit,
    ) {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        val input = TextInputEditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val field = TextInputLayout(ctx).apply {
            hint = getString(R.string.backup_password_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            addView(input)
        }
        val warning = TextView(ctx).apply {
            setText(R.string.backup_password_none)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(
                ThemeUtils.getThemeColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant)
            )
            isVisible = optionalLine
        }
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * density).toInt()
            setPadding(pad, 0, pad, 0)
            addView(field)
            addView(
                warning,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = (8 * density).toInt() },
            )
        }
        input.doAfterTextChanged { text ->
            // The line is about exactly this field: hide it once a password is
            // typed, and bring it back when the field is empty again.
            if (optionalLine) warning.isVisible = text.isNullOrEmpty()
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(titleRes)
            .setMessage(messageRes)
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(positiveRes) { _, _ ->
                onPassword(input.text?.toString().orEmpty())
            }
            .show()
    }

    // ------------------------------------------------------------ recovered

    private val exportRecoveryLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            val source = pendingRecoveryCopy ?: return@registerForActivityResult
            if (uri == null) return@registerForActivityResult
            val appContext = requireContext().applicationContext
            val fileName = uri.lastPathSegment ?: source.name
            requireActivity().lifecycleScope.launch {
                val content = layoutInflater.inflate(R.layout.dialog_transfer_progress, null)
                content.findViewById<TextView>(R.id.tvTransferMessage).text = getString(R.string.backup_in_progress)
                val dialog = MaterialAlertDialogBuilder(requireContext())
                    .setView(content)
                    .setCancelable(false)
                    .show()
                updateTransferProgress(dialog, 0f, listOf(BackupFileProgress(fileName, 0)))
                val ok = withContext(Dispatchers.IO) { DatabaseProvider.exportCopy(appContext, source, uri) }
                updateTransferProgress(dialog, 1f, listOf(BackupFileProgress(fileName, 100)))
                dialog.dismiss()
                if (!isAdded) return@launch
                Toast.makeText(
                    requireContext(),
                    getString(if (ok) R.string.recovered_data_exported else R.string.backup_failed),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }

    /**
     * Lists the database copies kept for recovery, so a reset or a failed
     * upgrade becomes something the user can export instead of a file path in
     * a notice that nothing can open.
     */
    private fun showRecoveredDataDialog() {
        val copies = DatabaseProvider.recoveryCopies(requireContext())
        if (copies.isEmpty()) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.recovered_data_title)
                .setMessage(R.string.recovered_data_none)
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }

        val labels = copies.map { copy ->
            "${copy.name}\n${Formatter.formatShortFileSize(requireContext(), copy.length())} · " +
                DateUtils.getRelativeTimeSpanString(
                    copy.lastModified(),
                    System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS,
                )
        }.toTypedArray()

        var checked = 0
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.recovered_data_title)
            .setMessage(R.string.recovered_data_message)
            .setSingleChoiceItems(labels, 0) { _, which -> checked = which }
            .setPositiveButton(R.string.recovered_data_export) { _, _ ->
                val copy = copies.getOrNull(checked) ?: return@setPositiveButton
                pendingRecoveryCopy = copy
                exportRecoveryLauncher.launch(copy.name)
            }
            .setNeutralButton(R.string.recovered_data_delete_old) { _, _ ->
                val deleted = DatabaseProvider.deleteOldCopies(requireContext())
                Toast.makeText(
                    requireContext(),
                    getString(R.string.recovered_data_deleted, deleted),
                    Toast.LENGTH_SHORT,
                ).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------- view

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        handledJobId = savedInstanceState?.getLong("handled_job_id", 0L) ?: 0L
        restorePendingState(savedInstanceState)

        val header = view.findViewById<View>(R.id.maintenanceHeader)
        header.findViewById<TextView>(R.id.tvHeaderTitle).text = getString(R.string.backup_and_maintenance)
        header.findViewById<TextView>(R.id.tvHeaderSubtitle).visibility = View.GONE
        header.findViewById<View>(R.id.btnBack).apply {
            visibility = View.VISIBLE
            setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        }

        view.findViewById<View>(R.id.rowExportData).setOnClickListener {
            askPasswordThenExport()
        }

        view.findViewById<View>(R.id.rowRestoreData).setOnClickListener {
            restoreBackupLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
        }

        view.findViewById<View>(R.id.rowBackupRestoreSetup)?.setOnClickListener {
            restoreBackupLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
        }

        view.findViewById<View>(R.id.rowRecoveredData).setOnClickListener {
            showRecoveredDataDialog()
        }

        view.findViewById<View>(R.id.rowScheduledBackup)?.setOnClickListener {
            showScheduledBackupDialog()
        }

        view.findViewById<View>(R.id.rowBatchRename)?.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .setCustomAnimations(R.anim.slide_in_right, R.anim.slide_out_left, R.anim.slide_in_left, R.anim.slide_out_right)
                .add(R.id.navHostFragment, BatchRenameFragment())
                .hide(this)
                .addToBackStack(null)
                .commit()
        }
        updateScheduledSummary()

        view.findViewById<View>(R.id.rowClearHistory).setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.clear_history_title)
                .setMessage(R.string.clear_history_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.clear) { _, _ ->
                    viewModel.clearPlaybackHistory()
                    Toast.makeText(requireContext(), R.string.playback_history_cleared, Toast.LENGTH_SHORT).show()
                }
                .show()
        }

        view.findViewById<View>(R.id.rowClearLyrics)?.setOnClickListener {
            showClearLyricsOptionsDialog()
        }

        // Offline only and the automatic mood genre lookup. Turning Offline
        // only on greys out the mood switch but keeps its saved value.
        val switchOfflineOnly = view.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.switchOfflineOnly)
        val switchMoodOnline = view.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.switchMoodOnlineLookup)
        val appCtx = requireContext().applicationContext
        switchOfflineOnly.isChecked = MyusiqPrefs.isOfflineOnly(appCtx)
        switchMoodOnline.isChecked = MyusiqPrefs.isMoodOnlineLookupEnabled(appCtx)
        switchMoodOnline.isEnabled = !switchOfflineOnly.isChecked
        switchOfflineOnly.setOnCheckedChangeListener { _, isChecked ->
            MyusiqPrefs.setOfflineOnly(appCtx, isChecked)
            switchMoodOnline.isEnabled = !isChecked
            switchMoodOnline.isChecked = MyusiqPrefs.isMoodOnlineLookupEnabled(appCtx)
        }
        switchMoodOnline.setOnCheckedChangeListener { _, isChecked ->
            MyusiqPrefs.setMoodOnlineLookupEnabled(appCtx, isChecked)
        }
        view.findViewById<View>(R.id.rowOfflineOnly)?.let { row ->
            row.setOnClickListener { switchOfflineOnly.toggle() }
        }
        view.findViewById<View>(R.id.rowMoodOnlineLookup)?.let { row ->
            row.setOnClickListener { if (switchMoodOnline.isEnabled) switchMoodOnline.toggle() }
        }
        view.bindSwitchRows()

        // The job runs in BackupService, so this collector only draws its
        // state. Rotating or leaving the screen does not stop the job.
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                BackupJobState.status.collectLatest { status -> handleJobStatus(status) }
            }
        }

        updateAppLanguageSummary()
        view.findViewById<View>(R.id.rowAppLanguage).setOnClickListener { showLanguagePicker() }

        // The Play build has no updater, so the entry is not shown there.
        view.findViewById<View>(R.id.rowCheckForUpdates)?.apply {
            if (resources.getBoolean(R.bool.updater_enabled)) {
                setOnClickListener { (activity as? MainActivity)?.inAppUpdates?.checkManually() }
            } else {
                visibility = View.GONE
            }
        }

        view.findViewById<View>(R.id.rowResetApp).setOnClickListener { showResetConfirmationDialog() }
    }

    override fun onResume() {
        super.onResume()
        updateScheduledSummary()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("handled_job_id", handledJobId)
        outState.putBoolean(KEY_EXPORT_AUTHORIZED, pendingExportAuthorized)
        outState.putBoolean(KEY_EXPORT_PASSWORD_SET, pendingExportPasswordSet)
        // Passwords are never put in the Bundle: it can be persisted to disk
        // for process-death restore. They stay in RetainedSecrets in memory;
        // after process death the flags above route to the abort/prompt path.
        outState.putString(KEY_EXPORT_SECTIONS, pendingExportSections.encode())
        pendingRestoreUri?.let { outState.putString(KEY_RESTORE_URI, it.toString()) }
        pendingRestoreMode?.let { outState.putString(KEY_RESTORE_MODE, it.name) }
        pendingRecoveryCopy?.let { outState.putString(KEY_RECOVERY_COPY, it.absolutePath) }
        pendingScheduledConfig?.let { (pwd, days, keep) ->
            outState.putStringArray(KEY_SCHEDULED_CONFIG, arrayOf("", days.toString(), keep.toString()))
            outState.putBoolean(KEY_SCHEDULED_HAS_PASSWORD, pwd != null)
        }
    }

    /**
     * Puts the pending export, restore and recovery choices back after a
     * rotation or process death, so the picker result lands on the same plan.
     */
    private fun restorePendingState(state: Bundle?) {
        if (state == null) return
        pendingExportAuthorized = state.getBoolean(KEY_EXPORT_AUTHORIZED, false)
        pendingExportPasswordSet = state.getBoolean(KEY_EXPORT_PASSWORD_SET, false)
        // The password is not restored from the Bundle; on rotation the
        // in-memory holder still has it, after process death it stays null.
        state.getString(KEY_EXPORT_SECTIONS)?.let { pendingExportSections = BackupSections.decode(it) }
        pendingRestoreUri = state.getString(KEY_RESTORE_URI)?.let(Uri::parse)
        pendingRestoreMode = state.getString(KEY_RESTORE_MODE)?.let { name ->
            runCatching { BackupManager.RestoreMode.valueOf(name) }.getOrNull()
        }
        pendingRecoveryCopy = state.getString(KEY_RECOVERY_COPY)?.let(::File)
        val scheduled = state.getStringArray(KEY_SCHEDULED_CONFIG)
        if (scheduled != null && scheduled.size == 3) {
            val days = scheduled[1].toIntOrNull()
            val keep = scheduled[2].toIntOrNull()
            val hadPassword = state.getBoolean(KEY_SCHEDULED_HAS_PASSWORD, false)
            if (days != null && keep != null) {
                val retained = pendingScheduledConfig
                if (retained != null && (retained.first != null) == hadPassword) {
                    // Rotation: the in-memory holder still carries the password.
                    pendingScheduledConfig = Triple(retained.first, days, keep)
                } else if (!hadPassword) {
                    pendingScheduledConfig = Triple(null, days, keep)
                } else {
                    // Process death lost the password: do not continue silently.
                    pendingScheduledConfig = null
                }
            }
        }
    }

    private companion object {
        const val KEY_EXPORT_AUTHORIZED = "pending_export_authorized"
        const val KEY_EXPORT_PASSWORD_SET = "pending_export_password_set"
        // In-memory holder keys (legacy Bundle key names; never serialized now).
        const val KEY_EXPORT_PASSWORD = "pending_export_password"
        const val KEY_EXPORT_SECTIONS = "pending_export_sections"
        const val KEY_RESTORE_URI = "pending_restore_uri"
        const val KEY_RESTORE_MODE = "pending_restore_mode"
        const val KEY_RESTORE_PASSWORD = "pending_restore_password"
        const val KEY_RECOVERY_COPY = "pending_recovery_copy"
        const val KEY_SCHEDULED_CONFIG = "pending_scheduled_config"
        const val KEY_SCHEDULED_HAS_PASSWORD = "pending_scheduled_has_password"
    }
    override fun onDestroyView() {
        // A dialog left on a dead window keeps the old fragment from being
        // collected and can be shown over another screen.
        transferDialog?.dismiss()
        transferDialog = null
        backupPanelHideRunnable?.let { backupPanelHandler.removeCallbacks(it) }
        backupPanelHideRunnable = null
        super.onDestroyView()
    }

    private fun showLanguagePicker() {
        val tags = arrayOf("", "en", "hi", "ta", "ml")
        val labels = arrayOf(
            getString(R.string.language_system_default),
            getString(R.string.language_english),
            getString(R.string.language_hindi),
            getString(R.string.language_tamil),
            getString(R.string.language_malayalam),
        )
        val checked = tags.indexOf(currentLanguageTag()).coerceAtLeast(0)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.app_language)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                // Dismiss first: AppCompat recreates the activity to apply the locale.
                dialog.dismiss()
                val tag = tags[which]
                AppCompatDelegate.setApplicationLocales(
                    if (tag.isEmpty()) {
                        LocaleListCompat.getEmptyLocaleList()
                    } else {
                        LocaleListCompat.forLanguageTags(tag)
                    }
                )
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun currentLanguageTag(): String {
        val locales = AppCompatDelegate.getApplicationLocales()
        if (locales.isEmpty) return ""
        return locales.get(0)?.language?.lowercase() ?: ""
    }

    private fun updateAppLanguageSummary() {
        val value = view?.findViewById<TextView>(R.id.tvAppLanguageValue) ?: return
        value.text = when (currentLanguageTag()) {
            "" -> getString(R.string.language_system_default)
            "en" -> getString(R.string.language_english)
            "hi" -> getString(R.string.language_hindi)
            "ta" -> getString(R.string.language_tamil)
            "ml" -> getString(R.string.language_malayalam)
            else -> getString(R.string.language_system_default)
        }
    }

    private fun showClearLyricsOptionsDialog() {
        val options = arrayOf(
            getString(R.string.clear_lyrics_option_all),
            getString(R.string.clear_lyrics_option_select),
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.settings_row_clear_lyrics_files)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> confirmClearAllLyrics()
                    1 -> showSelectLyricsToRemoveDialog()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmClearAllLyrics() {
        lifecycleScope.launch {
            val plan = viewModel.lyricsCleanupPlan()
            if (plan.count == 0) {
                Toast.makeText(requireContext(), R.string.no_local_lyrics_found, Toast.LENGTH_SHORT).show()
                return@launch
            }
            // The count and the folders come first, so nothing is deleted unseen.
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.clear_all_lyrics_title)
                .setMessage(
                    getString(
                        R.string.clear_all_lyrics_plan_message,
                        plan.count,
                        plan.folderLabel(),
                    )
                )
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.clear_all_lyrics_button) { _, _ ->
                    lifecycleScope.launch {
                        val deleted = viewModel.clearAllLyrics()
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.local_lyrics_cleared_count, deleted),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
                .show()
        }
    }

    private fun showSelectLyricsToRemoveDialog() {
        lifecycleScope.launch {
            val songsWithLyrics = viewModel.getSongsWithLyrics()
            if (songsWithLyrics.isEmpty()) {
                Toast.makeText(requireContext(), R.string.no_local_lyrics_found, Toast.LENGTH_SHORT).show()
                return@launch
            }

            val items = songsWithLyrics.map { "${it.title} - ${it.artist}" }.toTypedArray()
            val checked = BooleanArray(songsWithLyrics.size) { true }

            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.select_lyrics_to_remove)
                .setMultiChoiceItems(items, checked) { _, which, isChecked ->
                    checked[which] = isChecked
                }
                .setPositiveButton(R.string.remove_selected) { _, _ ->
                    val selected = songsWithLyrics.filterIndexed { index, _ -> checked[index] }
                    if (selected.isNotEmpty()) {
                        lifecycleScope.launch {
                            viewModel.deleteLyricsForSongs(selected)
                            Toast.makeText(
                                requireContext(),
                                getString(R.string.lyrics_removed_count, selected.size),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun showRestartDialog() {
        if (!isAdded) return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.restart_needed_title)
            .setMessage(R.string.restart_needed_message)
            .setNegativeButton(R.string.later, null)
            .setPositiveButton(R.string.restart_now) { _, _ -> requireActivity().recreate() }
            .show()
    }

    private fun showResetConfirmationDialog() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.reset_app_title)
            .setMessage(R.string.reset_app_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.reset_app_button) { _, _ -> executeFactoryReset() }
            .show()
    }

    private fun executeFactoryReset() {
        try {
            val activityManager = requireContext().getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            activityManager.clearApplicationUserData()
        } catch (_: Exception) {
            activity?.finishAffinity()
        }
    }
}
