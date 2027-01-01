package com.music.myusiq.utils

import android.content.Intent
import android.net.Uri
import com.music.myusiq.utils.AppLog as Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.music.myusiq.R
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Sideload channel only: fetches the latest GitHub release and offers an in-place
 * update. Play builds compile the stub in `src/play` instead, so no updater code,
 * no dialog and no install permission ship in the store build.
 *
 * Every dialog here can be closed, and the "downloading" state comes from
 * [UpdateDownloadState], which the worker always leaves when the work ends.
 */
object SideloadUpdates {

    private const val TAG = "SideloadUpdates"

    /** True while one of our dialogs is on screen. Cleared on dismiss, on error and on close. */
    @Volatile
    private var dialogOpen = false

    /** Called from [InAppUpdates] on launch and from the Settings entry. */
    fun check(activity: AppCompatActivity, automatic: Boolean) {
        activity.lifecycleScope.launch {
            if (UpdateDownloadState.isDownloading()) {
                showDownloadingDialog(activity)
                return@launch
            }
            if (UpdateDownloadState.phase.value == UpdateDownloadState.Phase.FAILED) {
                val failure = UpdateDownloadState.failure.value
                val detail = UpdateDownloadState.failureMessage.value
                UpdateDownloadState.reset()
                if (!automatic) showFailureDialog(activity, failure, detail)
                return@launch
            }
            if (!automatic) toast(activity, R.string.update_checking)
            val release = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { GitHubUpdates.fetchLatestRelease() }
            if (release == null) {
                if (!automatic) toast(activity, R.string.update_check_failed)
                return@launch
            }
            if (!GitHubUpdates.isNewerVersion(versionName(activity), release.versionName)) {
                if (!automatic) toast(activity, R.string.update_up_to_date)
                return@launch
            }
            showUpdateDialog(activity, release)
        }
    }

    /** The offer dialog. Its only failure mode is a dialog that cannot show. */
    private fun showUpdateDialog(activity: AppCompatActivity, release: GitHubUpdates.Release) {
        if (dialogOpen) return
        dialogOpen = true
        try {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.update_available_title)
                .setMessage(
                    activity.getString(
                        R.string.update_available_message,
                        release.versionName,
                        release.sizeBytes / (1024L * 1024L),
                    )
                )
                .setPositiveButton(R.string.update_download) { _, _ ->
                    dialogOpen = false
                    startDownload(activity, release)
                }
                .setNeutralButton(R.string.update_view_releases) { _, _ ->
                    dialogOpen = false
                    openReleasesPage(activity)
                }
                .setNegativeButton(R.string.update_later) { _, _ -> dialogOpen = false }
                .setOnDismissListener { dialogOpen = false }
                .show()
        } catch (e: Exception) {
            // Never leave the flag set: the next check must be able to ask again.
            dialogOpen = false
            Log.w(TAG, "Update dialog could not open: ${e.message}")
            toast(activity, R.string.update_check_failed)
        }
    }

    /** Says that a download is already running, and lets the user close it. */
    private fun showDownloadingDialog(activity: AppCompatActivity) {
        if (dialogOpen) return
        dialogOpen = true
        try {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.update_downloading_title)
                .setMessage(R.string.update_downloading_message)
                .setPositiveButton(R.string.close, null)
                .setOnDismissListener { dialogOpen = false }
                .show()
        } catch (e: Exception) {
            dialogOpen = false
            Log.w(TAG, "Download notice could not open: ${e.message}")
        }
    }

    /** A clear failure with a retry, and a working Close button. */
    private fun showRetryDialog(activity: AppCompatActivity, release: GitHubUpdates.Release) {
        if (dialogOpen) return
        dialogOpen = true
        try {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.update_failed)
                .setMessage(failureMessage(activity, UpdateDownloadState.failure.value, UpdateDownloadState.failureMessage.value))
                .setPositiveButton(R.string.update_retry) { _, _ ->
                    dialogOpen = false
                    startDownload(activity, release)
                }
                .setNegativeButton(R.string.update_close, null)
                .setOnDismissListener { dialogOpen = false }
                .show()
        } catch (e: Exception) {
            dialogOpen = false
            Log.w(TAG, "Retry dialog could not open: ${e.message}")
            toast(activity, R.string.update_failed_message)
        }
    }

    /** Tells the user why the last install did not finish, with no retry offer. */
    private fun showFailureDialog(
        activity: AppCompatActivity,
        failure: UpdateFailure?,
        detail: String?,
    ) {
        if (dialogOpen) return
        dialogOpen = true
        try {
            val message = failureMessage(activity, failure, detail)
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.update_failed)
                .setMessage(message)
                .setPositiveButton(R.string.update_view_releases) { _, _ -> openReleasesPage(activity) }
                .setNegativeButton(R.string.update_close, null)
                .setOnDismissListener { dialogOpen = false }
                .show()
        } catch (e: Exception) {
            dialogOpen = false
            Log.w(TAG, "Failure dialog could not open: ${e.message}")
        }
    }

    /** Chooses a message that says what failed, not just "it failed". */
    private fun failureMessage(activity: AppCompatActivity, failure: UpdateFailure?, detail: String?): String =
        when (failure) {
            UpdateFailure.SIZE_MISMATCH, UpdateFailure.HASH_MISMATCH ->
                activity.getString(R.string.update_failed_integrity)
            UpdateFailure.BAD_SOURCE -> activity.getString(R.string.update_failed_source)
            UpdateFailure.INSTALLER -> detail?.takeIf { it.isNotBlank() }
                ?: activity.getString(R.string.update_failed_installer)
            UpdateFailure.NETWORK, null -> activity.getString(R.string.update_failed_message)
        }

    /**
     * Starts the download and watches the shared state. The watch ends as soon
     * as the worker leaves DOWNLOADING, so the UI cannot keep showing progress.
     */
    private fun startDownload(activity: AppCompatActivity, release: GitHubUpdates.Release) {
        UpdateDownloadState.set(UpdateDownloadState.Phase.DOWNLOADING)
        enqueueDownload(activity, release)
        activity.lifecycleScope.launch {
            val end = UpdateDownloadState.phase.first { it != UpdateDownloadState.Phase.DOWNLOADING }
            when (end) {
                UpdateDownloadState.Phase.FAILED -> {
                    val failure = UpdateDownloadState.failure.value
                    val detail = UpdateDownloadState.failureMessage.value
                    UpdateDownloadState.reset()
                    showRetryOrFailure(activity, release, failure, detail)
                }
                UpdateDownloadState.Phase.HANDED_TO_INSTALLER -> {
                    // Keep watching while the installer prompt is open: the
                    // receiver marks FAILED when the system rejects the APK.
                    val later = UpdateDownloadState.phase.first { it == UpdateDownloadState.Phase.FAILED }
                    if (later == UpdateDownloadState.Phase.FAILED) {
                        val failure = UpdateDownloadState.failure.value
                        val detail = UpdateDownloadState.failureMessage.value
                        UpdateDownloadState.reset()
                        showFailureDialog(activity, failure, detail)
                    }
                }
                else -> Unit
            }
        }
    }

    /** Integrity failures are not fixed by downloading the same bytes again. */
    private fun showRetryOrFailure(
        activity: AppCompatActivity,
        release: GitHubUpdates.Release,
        failure: UpdateFailure?,
        detail: String?,
    ) {
        if (failure == UpdateFailure.SIZE_MISMATCH ||
            failure == UpdateFailure.HASH_MISMATCH ||
            failure == UpdateFailure.BAD_SOURCE ||
            failure == UpdateFailure.INSTALLER
        ) {
            showFailureDialog(activity, failure, detail)
        } else {
            showRetryDialog(activity, release)
        }
    }

    /**
     * Opens the public GitHub releases page in the phone's browser. A plain
     * ACTION_VIEW intent hands the page to the browser, never to a web view.
     */
    private fun openReleasesPage(activity: AppCompatActivity) {
        try {
            activity.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(GitHubUpdates.RELEASES_URL))
            )
        } catch (e: Exception) {
            Log.w(TAG, "No browser for the releases page: ${e.message}")
            toast(activity, R.string.update_check_failed)
        }
    }

    /**
     * The download runs as WorkManager work, not in the activity scope, so closing
     * the app does not cancel it. The work name is unique per version and digest.
     */
    private fun enqueueDownload(activity: AppCompatActivity, release: GitHubUpdates.Release) {
        val request = OneTimeWorkRequestBuilder<UpdateDownloadWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setInputData(
                workDataOf(
                    UpdateDownloadWorker.KEY_URL to release.apkUrl,
                    UpdateDownloadWorker.KEY_SIZE to release.sizeBytes,
                    UpdateDownloadWorker.KEY_SHA256 to (release.sha256 ?: ""),
                )
            )
            .build()
        WorkManager.getInstance(activity.applicationContext)
            .enqueueUniqueWork(
                UpdateDownloadWorker.workNameFor(release.versionName, release.sha256),
                ExistingWorkPolicy.REPLACE,
                request,
            )
    }

    private fun versionName(activity: AppCompatActivity): String = try {
        activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: ""
    } catch (_: Exception) {
        ""
    }

    private fun toast(activity: AppCompatActivity, messageRes: Int) {
        Toast.makeText(activity, messageRes, Toast.LENGTH_SHORT).show()
    }
}
