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
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.music.myusiq.DatabaseProvider
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.BackupManager
import com.music.myusiq.utils.BackupMessages
import com.music.myusiq.utils.ScheduledBackupPolicy
import com.music.myusiq.utils.ScheduledBackupScheduler
import com.music.myusiq.R
import java.io.File
import java.text.DateFormat
import java.util.Date

class MaintenanceSettingsFragment : Fragment(R.layout.fragment_settings_maintenance) {
    private val viewModel: PlaybackViewModel by activityViewModels()

    /** The progress dialog and job for a running export or restore. */
    private var transferDialog: AlertDialog? = null
    private var transferJob: Job? = null

    @Volatile
    private var transferCancelled = false

    /** The copy the user picked in the Recovered data dialog. */
    private var pendingRecoveryCopy: File? = null

    /** Password chosen in the export dialog, empty/null for a plain backup. */
    private var pendingExportPassword: String? = null

    /** Password, interval and retention waiting for the folder picker (F2). */
    private var pendingScheduledConfig: Triple<String, Int, Int>? = null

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
            ScheduledBackupScheduler.saveConfig(
                requireContext().applicationContext,
                enabled = true,
                treeUri = uri.toString(),
                backupPassword = pending.first,
                intervalDays = pending.second,
                keepCount = pending.third,
            )
            Toast.makeText(requireContext(), R.string.feature_scheduled_backup_saved, Toast.LENGTH_SHORT).show()
            updateScheduledSummary()
        }

    private fun showScheduledBackupDialog() {
        val ctx = requireContext()
        val appContext = ctx.applicationContext
        val currentTree = ScheduledBackupScheduler.treeUri(appContext)
        val passwordField = passwordInput().apply {
            hint = getString(R.string.feature_scheduled_backup_password)
            setText(ScheduledBackupScheduler.password(appContext).orEmpty())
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
            .setMessage(scheduledSummaryText(appContext))
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.feature_scheduled_backup_off_button) { _, _ ->
                ScheduledBackupScheduler.saveConfig(
                    appContext,
                    enabled = false,
                    treeUri = currentTree,
                    backupPassword = ScheduledBackupScheduler.password(appContext),
                    intervalDays = ScheduledBackupScheduler.intervalDays(appContext),
                    keepCount = ScheduledBackupScheduler.retention(appContext),
                )
                updateScheduledSummary()
            }
            .setPositiveButton(R.string.feature_scheduled_backup_save) { _, _ ->
                val pwd = passwordField.text?.toString().orEmpty()
                val days = intervalField.text?.toString()?.trim()?.toIntOrNull()
                val keep = retentionField.text?.toString()?.trim()?.toIntOrNull()
                if (pwd.isEmpty()) {
                    Toast.makeText(ctx, R.string.feature_scheduled_backup_missing_password, Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                if (days == null || keep == null ||
                    days !in ScheduledBackupPolicy.MIN_INTERVAL_DAYS..ScheduledBackupPolicy.MAX_INTERVAL_DAYS ||
                    keep !in ScheduledBackupPolicy.MIN_RETENTION..ScheduledBackupPolicy.MAX_RETENTION
                ) {
                    Toast.makeText(ctx, R.string.feature_scheduled_backup_invalid, Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                if (currentTree != null) {
                    ScheduledBackupScheduler.saveConfig(appContext, true, currentTree, pwd, days, keep)
                    Toast.makeText(ctx, R.string.feature_scheduled_backup_saved, Toast.LENGTH_SHORT).show()
                    updateScheduledSummary()
                } else {
                    pendingScheduledConfig = Triple(pwd, days, keep)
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
        value.text = scheduledSummaryText(requireContext().applicationContext)
    }

    // ----------------------------------------------------------------- export

    private val createBackupLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) startExport(uri, pendingExportPassword)
        }

    /**
     * Asks for an optional password before the file picker opens. The plain
     * choice is labelled as unprotected, so nobody shares the file believing
     * it is encrypted.
     */
    private fun showExportPasswordDialog() {
        val input = passwordInput()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.backup_password_title)
            .setMessage(R.string.backup_password_message)
            .setView(wrapInput(input))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.backup_export_button) { _, _ ->
                pendingExportPassword = input.text?.toString()?.takeIf { it.isNotEmpty() }
                val name = if (pendingExportPassword != null) "myusiq_backup.enc" else "myusiq_backup.json"
                createBackupLauncher.launch(name)
            }
            .show()
    }

    private fun startExport(uri: Uri, password: String?) {
        val appContext = requireContext().applicationContext
        val activity = requireActivity()
        val dialog = showTransferDialog(getString(R.string.backup_in_progress))
        // The activity scope keeps the work alive when the screen is rebuilt:
        // a cancelled or half-done export used to leave a broken file.
        transferJob = activity.lifecycleScope.launch {
            val result = BackupManager.exportToUri(
                appContext,
                uri,
                onProgress = { updateTransferProgress(dialog, it) },
                shouldContinue = { !transferCancelled },
                password = password,
            )
            dialog.dismiss()
            if (!isAdded) return@launch
            val message = when (result) {
                BackupManager.ExportResult.Success ->
                    if (password.isNullOrEmpty()) {
                        getString(R.string.backup_created) + " " + getString(R.string.backup_plain_sensitive_note)
                    } else {
                        getString(R.string.backup_created)
                    }
                BackupManager.ExportResult.Cancelled -> getString(R.string.backup_cancelled)
                is BackupManager.ExportResult.Failed -> getString(R.string.backup_failed)
            }
            Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
        }
    }

    // ---------------------------------------------------------------- restore

    private val restoreBackupLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            val appContext = requireContext().applicationContext
            requireActivity().lifecycleScope.launch {
                val preview = BackupManager.inspectBackup(appContext, uri)
                if (!isAdded) return@launch
                if (preview == null) {
                    if (BackupManager.isEncryptedBackup(appContext, uri)) {
                        showRestorePasswordDialog(uri)
                    } else {
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.restore_not_a_backup),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                    return@launch
                }
                showRestorePreviewDialog(uri, preview, null)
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
                    if (preview == null) {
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
        val plainNote = if (password.isNullOrEmpty()) "\n\n" + getString(R.string.backup_plain_sensitive_note) else ""
        val message = getString(
            R.string.restore_preview_message,
            date,
            version,
            preview.playlists,
            preview.playlistTracks,
            preview.favorites,
            preview.edits,
            preview.historyEntries,
            preview.folders,
        ) + plainNote + "\n\n" + getString(R.string.restore_mode_message)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.restore_preview_title)
            .setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.restore_mode_merge) { _, _ ->
                startRestore(uri, BackupManager.RestoreMode.MERGE, password)
            }
            .setPositiveButton(R.string.restore_mode_replace) { _, _ ->
                startRestore(uri, BackupManager.RestoreMode.REPLACE, password)
            }
            .show()
    }

    private fun startRestore(uri: Uri, mode: BackupManager.RestoreMode, password: String?) {
        val appContext = requireContext().applicationContext
        val activity = requireActivity()
        val dialog = showTransferDialog(getString(R.string.restore_in_progress))
        transferJob = activity.lifecycleScope.launch {
            val result = BackupManager.restoreFromUri(
                appContext,
                uri,
                mode,
                onProgress = { updateTransferProgress(dialog, it) },
                shouldContinue = { !transferCancelled },
                password = password,
            )
            dialog.dismiss()
            if (!isAdded) return@launch
            Toast.makeText(
                requireContext(),
                BackupMessages.of(requireContext(), result),
                Toast.LENGTH_LONG,
            ).show()
            // The database is new but the theme, language and EQ still come
            // from the running app, so offer the restart instead of making
            // the user find it.
            if (result is BackupManager.RestoreResult.Success && result.mode == BackupManager.RestoreMode.REPLACE) {
                showRestartDialog()
            }
        }
    }

    // --------------------------------------------------------------- progress

    private fun showTransferDialog(message: String): AlertDialog {
        transferDialog?.dismiss()
        val content = layoutInflater.inflate(R.layout.dialog_transfer_progress, null)
        content.findViewById<TextView>(R.id.tvTransferMessage).text = message
        transferCancelled = false
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(content)
            .setCancelable(false)
            .setNegativeButton(R.string.cancel) { _, _ ->
                // Cancel stops the copy between two chunks and rolls the
                // restore back, so no half-written state is left behind.
                transferCancelled = true
                transferJob?.cancel()
            }
            .show()
        transferDialog = dialog
        return dialog
    }

    private fun updateTransferProgress(dialog: AlertDialog, fraction: Float) {
        val bar = dialog.findViewById<ProgressBar>(R.id.progressTransfer) ?: return
        val percent = (fraction * 100f).toInt().coerceIn(0, 100)
        bar.post { if (dialog.isShowing) bar.progress = percent }
    }

    // ------------------------------------------------------------ recovered

    private val exportRecoveryLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            val source = pendingRecoveryCopy ?: return@registerForActivityResult
            if (uri == null) return@registerForActivityResult
            val appContext = requireContext().applicationContext
            requireActivity().lifecycleScope.launch {
                val ok = DatabaseProvider.exportCopy(appContext, source, uri)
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

        val header = view.findViewById<View>(R.id.maintenanceHeader)
        header.findViewById<TextView>(R.id.tvHeaderTitle).text = getString(R.string.backup_and_maintenance)
        header.findViewById<TextView>(R.id.tvHeaderSubtitle).visibility = View.GONE
        header.findViewById<View>(R.id.btnBack).apply {
            visibility = View.VISIBLE
            setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        }

        view.findViewById<View>(R.id.rowExportData).setOnClickListener {
            showExportPasswordDialog()
        }

        view.findViewById<View>(R.id.rowRestoreData).setOnClickListener {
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

    override fun onDestroyView() {
        // A dialog left on a dead window keeps the old fragment from being
        // collected and can be shown over another screen.
        transferDialog?.dismiss()
        transferDialog = null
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
