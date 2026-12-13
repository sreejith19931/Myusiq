package com.music.myusiq.ui

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.View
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

    // ----------------------------------------------------------------- export

    private val createBackupLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) startExport(uri)
        }

    private fun startExport(uri: Uri) {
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
            )
            dialog.dismiss()
            if (!isAdded) return@launch
            val message = when (result) {
                BackupManager.ExportResult.Success -> R.string.backup_created
                BackupManager.ExportResult.Cancelled -> R.string.backup_cancelled
                is BackupManager.ExportResult.Failed -> R.string.backup_failed
            }
            Toast.makeText(requireContext(), getString(message), Toast.LENGTH_LONG).show()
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
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.restore_not_a_backup),
                        Toast.LENGTH_LONG,
                    ).show()
                    return@launch
                }
                showRestorePreviewDialog(uri, preview)
            }
        }

    /**
     * Shows what is in the file before anything is written: the date, the
     * version, the counts and the folders. A user can then see that this is the
     * wrong (or an old) backup before a replace wipes the current library.
     */
    private fun showRestorePreviewDialog(uri: Uri, preview: BackupManager.Preview) {
        val date = if (preview.createdAt > 0L) {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(preview.createdAt))
        } else {
            getString(R.string.restore_preview_unknown_date)
        }
        val version = preview.appVersion.ifBlank { getString(R.string.restore_preview_unknown_version) }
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
        ) + "\n\n" + getString(R.string.restore_mode_message)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.restore_preview_title)
            .setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.restore_mode_merge) { _, _ ->
                startRestore(uri, BackupManager.RestoreMode.MERGE)
            }
            .setPositiveButton(R.string.restore_mode_replace) { _, _ ->
                startRestore(uri, BackupManager.RestoreMode.REPLACE)
            }
            .show()
    }

    private fun startRestore(uri: Uri, mode: BackupManager.RestoreMode) {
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
            createBackupLauncher.launch("myusiq_backup.json")
        }

        view.findViewById<View>(R.id.rowRestoreData).setOnClickListener {
            restoreBackupLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
        }

        view.findViewById<View>(R.id.rowRecoveredData).setOnClickListener {
            showRecoveredDataDialog()
        }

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
