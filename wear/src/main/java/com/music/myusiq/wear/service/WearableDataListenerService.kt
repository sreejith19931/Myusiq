package com.music.myusiq.wear.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.music.myusiq.wear.R
import com.music.myusiq.wear.ui.WearUpdatePromptActivity
import java.io.File

class WearableDataListenerService : WearableListenerService() {

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        for (event in dataEvents) {
            if (event.type == DataEvent.TYPE_CHANGED && event.dataItem.uri.path == "/myusiq/wear_apk") {
                try {
                    val dataMap = DataMapItem.fromDataItem(event.dataItem).dataMap
                    val asset = dataMap.getAsset("apkAsset")
                    val expectedSize = dataMap.getLong("apkSize", -1L)
                    val expectedSha = dataMap.getString("apkSha256")
                    if (asset == null) continue
                    if (expectedSize <= 0L || !WearApkVerifier.isDigest(expectedSha)) {
                        // A file without a size and hash cannot be checked, so
                        // it is not offered for install.
                        Log.w("WearDataListener", "Ignored a Wear update without apkSize/apkSha256")
                        continue
                    }
                    val fdTask = Wearable.getDataClient(this).getFdForAsset(asset)
                    val fd = Tasks.await(fdTask)
                    val tempFile = File(cacheDir, "myusiq_wear_update.tmp")
                    val cacheFile = File(cacheDir, "myusiq_wear_update.apk")
                    fd.inputStream.use { input ->
                        tempFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }

                    // Check the bytes that arrived before the file can be
                    // offered: a short or changed download is removed.
                    val actualSize = tempFile.length()
                    val actualHash = WearApkVerifier.sha256Hex(tempFile)
                    val ok = WearApkVerifier.verify(expectedSize, expectedSha, actualSize, actualHash)
                    if (!ok) {
                        Log.w(
                            "WearDataListener",
                            "Rejected Wear update: size $actualSize (expected $expectedSize), sha $actualHash",
                        )
                        tempFile.delete()
                        continue
                    }
                    if (cacheFile.exists()) cacheFile.delete()
                    if (!tempFile.renameTo(cacheFile)) {
                        tempFile.copyTo(cacheFile, overwrite = true)
                        tempFile.delete()
                    }

                    showUpdateNotification(cacheFile, expectedSize, expectedSha!!.trim().lowercase())
                } catch (e: Exception) {
                    Log.e("WearDataListener", "Error receiving Wear APK update asset", e)
                }
            }
        }
    }

    /**
     * Background activity starts are blocked on Android 10+, so the update is
     * offered only through a notification the user taps.
     */
    private fun showUpdateNotification(cacheFile: File, expectedSize: Long, expectedSha256: String) {
        val intent = Intent(this, WearUpdatePromptActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("apk_path", cacheFile.absolutePath)
            putExtra("apk_size", expectedSize)
            putExtra("apk_sha256", expectedSha256)
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            1001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val channelId = "wear_app_updates"
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val channel = NotificationChannel(
            channelId,
            getString(R.string.update_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.update_channel_desc)
        }
        notificationManager.createNotificationChannel(channel)

        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.update_notification_title))
            .setContentText(getString(R.string.update_notification_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        notificationManager.notify(1001, notification)
    }
}
