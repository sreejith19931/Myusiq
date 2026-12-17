package com.music.myusiq.utils

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.music.myusiq.R
import kotlinx.coroutines.delay

/**
 * Downloads the GitHub APK and hands it to the system installer.
 *
 * WorkManager owns the job, so leaving the app, closing the dialog or losing the
 * activity no longer cancels the download. The APK still goes straight into a
 * PackageInstaller session and never touches storage.
 *
 * The download must match the release size and SHA-256 digest before it can be
 * committed. A network error is retried once; a size or hash mismatch is not
 * retried, and tells the user that nothing was installed. The shared
 * [UpdateDownloadState] always leaves [UpdateDownloadState.Phase.DOWNLOADING]
 * when the work ends, so the UI can never stay stuck on "downloading".
 */
class UpdateDownloadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val url = inputData.getString(KEY_URL)
        if (url.isNullOrBlank()) {
            UpdateDownloadState.set(UpdateDownloadState.Phase.FAILED, UpdateFailure.BAD_SOURCE)
            return Result.failure()
        }
        val size = inputData.getLong(KEY_SIZE, 0L)
        val digest = inputData.getString(KEY_SHA256)
        UpdateDownloadState.set(UpdateDownloadState.Phase.DOWNLOADING)

        var outcome = InstallOutcome.NETWORK_ERROR
        var attempt = 0
        while (attempt < MAX_ATTEMPTS) {
            attempt++
            outcome = GitHubUpdates.downloadAndInstall(applicationContext, url, size, digest)
            if (outcome == InstallOutcome.SUCCESS || !outcome.retryable) break
            if (attempt < MAX_ATTEMPTS) delay(RETRY_DELAY_MS)
        }

        return if (outcome == InstallOutcome.SUCCESS) {
            UpdateDownloadState.set(UpdateDownloadState.Phase.HANDED_TO_INSTALLER)
            toast(R.string.update_installing)
            Result.success()
        } else {
            val failure = outcome.failure ?: UpdateFailure.NETWORK
            UpdateDownloadState.set(UpdateDownloadState.Phase.FAILED, failure)
            toast(
                when (failure) {
                    UpdateFailure.SIZE_MISMATCH, UpdateFailure.HASH_MISMATCH -> R.string.update_failed_integrity
                    UpdateFailure.BAD_SOURCE -> R.string.update_failed_source
                    UpdateFailure.INSTALLER -> R.string.update_failed_installer
                    UpdateFailure.NETWORK -> R.string.update_failed_message
                }
            )
            Result.failure()
        }
    }

    private fun toast(messageRes: Int) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(applicationContext, messageRes, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        const val KEY_URL = "apk_url"
        const val KEY_SIZE = "apk_size"
        const val KEY_SHA256 = "apk_sha256"
        const val WORK_NAME = "myusiq_update_download"
        const val WORK_NAME_PREFIX = "myusiq_update_download_"

        /** One attempt, then one retry for a network error. */
        const val MAX_ATTEMPTS = 2
        private const val RETRY_DELAY_MS = 1500L

        /**
         * A distinct work name per release version and digest, so a later
         * release never replaces or collides with a queued download. Pure, so
         * a plain JVM test covers it.
         */
        fun workNameFor(versionName: String, sha256: String?): String {
            val safeVersion = versionName.trim()
                .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
                .ifBlank { "unknown" }
            val shortDigest = sha256?.trim()?.lowercase()?.take(12).orEmpty()
            return WORK_NAME_PREFIX + safeVersion + if (shortDigest.isEmpty()) "" else "_$shortDigest"
        }
    }
}
