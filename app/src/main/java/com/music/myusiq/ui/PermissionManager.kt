package com.music.myusiq.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * Asks for the runtime permissions and reports every answer back, so the UI can
 * explain a refusal and offer the app settings page.
 */
class PermissionManager(private val activity: AppCompatActivity) {

    private companion object {
        const val PREFS = "permission_prefs"
    }

    var onStoragePermissionGranted: (() -> Unit)? = null
    var onStoragePermissionDenied: (() -> Unit)? = null
    var onNotificationPermissionResult: ((Boolean) -> Unit)? = null
    var onBluetoothPermissionResult: ((Boolean) -> Unit)? = null

    private val storageWriteLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { isGranted ->
        if (isGranted) onStoragePermissionGranted?.invoke() else onStoragePermissionDenied?.invoke()
    }

    val storagePermissionLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { isGranted ->
        if (!isGranted) {
            onStoragePermissionDenied?.invoke()
        } else if (needsLegacyWritePermission()) {
            // Android 8 and 9 need WRITE_EXTERNAL_STORAGE to edit tags or delete
            // duplicate files. Ask for it right after the read grant (R12).
            markPromptShown(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            storageWriteLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            onStoragePermissionGranted?.invoke()
        }
    }

    /** Android 8-10 (API 26-29) needs the write permission for tag edits and deletes. */
    private fun needsLegacyWritePermission(): Boolean =
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(activity, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED

    val notificationPermissionLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { isGranted ->
        onNotificationPermissionResult?.invoke(isGranted)
    }

    val bluetoothPermissionLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { isGranted ->
        onBluetoothPermissionResult?.invoke(isGranted)
    }

    fun mediaPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    fun checkAndRequestStoragePermission() {
        val permission = mediaPermission()
        if (ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED) {
            if (needsLegacyWritePermission()) {
                markPromptShown(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                storageWriteLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                onStoragePermissionGranted?.invoke()
            }
        } else {
            markPromptShown(permission)
            storagePermissionLauncher.launch(permission)
        }
    }

    fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun checkNotificationPermission() {
        if (hasNotificationPermission()) {
            onNotificationPermissionResult?.invoke(true)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            markPromptShown(Manifest.permission.POST_NOTIFICATIONS)
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /**
     * False only when Android will no longer show the dialog.
     *
     * `shouldShowRequestPermissionRationale` is false both before the first ask
     * and after a permanent refusal, so a first "no" used to look permanent.
     * The record of the prompt separates the two cases.
     */
    fun canAskAgain(permission: String): Boolean =
        ActivityCompat.shouldShowRequestPermissionRationale(activity, permission) ||
            !wasPromptShown(permission)

    /** Asks again after a refusal, and notes that the dialog was shown. */
    fun requestAgain(permission: String) {
        markPromptShown(permission)
        // Each launcher reports its own answer, so the media and the
        // notification permission must go back to their own one.
        if (permission == Manifest.permission.POST_NOTIFICATIONS) {
            notificationPermissionLauncher.launch(permission)
        } else if (permission == Manifest.permission.WRITE_EXTERNAL_STORAGE) {
            storageWriteLauncher.launch(permission)
        } else {
            storagePermissionLauncher.launch(permission)
        }
    }

    private fun prefs() = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun promptKey(permission: String) = "prompt_shown_" + permission.substringAfterLast('.')

    private fun wasPromptShown(permission: String): Boolean =
        prefs().getBoolean(promptKey(permission), false)

    private fun markPromptShown(permission: String) {
        prefs().edit().putBoolean(promptKey(permission), true).apply()
    }

    fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", activity.packageName, null),
        )
        activity.startActivity(intent)
    }
}
