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
 * A failed attempt is retried once. The shared [UpdateDownloadState] always
 * leaves [UpdateDownloadState.Phase.DOWNLOADING] when the work ends, so the UI
 * can never stay stuck on "downloading".
 */
class UpdateDownloadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val url = inputData.getString(KEY_URL)
        if (url.isNullOrBlank()) {
            UpdateDownloadState.set(UpdateDownloadState.Phase.FAILED)
            return Result.failure()
        }
        val size = inputData.getLong(KEY_SIZE, 0L)
        UpdateDownloadState.set(UpdateDownloadState.Phase.DOWNLOADING)

        var handedToInstaller = false
        var attempt = 0
        while (!handedToInstaller && attempt < MAX_ATTEMPTS) {
            attempt++
            handedToInstaller = GitHubUpdates.downloadAndInstall(applicationContext, url, size)
            if (!handedToInstaller && attempt < MAX_ATTEMPTS) delay(RETRY_DELAY_MS)
        }

        return if (handedToInstaller) {
            UpdateDownloadState.set(UpdateDownloadState.Phase.HANDED_TO_INSTALLER)
            toast(R.string.update_installing)
            Result.success()
        } else {
            UpdateDownloadState.set(UpdateDownloadState.Phase.FAILED)
            toast(R.string.update_failed_message)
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
        const val WORK_NAME = "myusiq_update_download"

        /** One attempt, then one retry. */
        const val MAX_ATTEMPTS = 2
        private const val RETRY_DELAY_MS = 1500L
    }
}
