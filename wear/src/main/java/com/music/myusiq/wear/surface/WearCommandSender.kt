package com.music.myusiq.wear.surface

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import com.music.myusiq.shared.WearCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Sends one playback command to the phone from a surface (tile, complication
 * tap) that has no live controller connection. Mirrors the node lookup the
 * controller uses so the tile works with both connected nodes and the phone's
 * advertised capability.
 */
object WearCommandSender {

    private const val TAG = "WearCommandSender"
    private const val PATH_PLAY_PAUSE = "/myusiq/play_pause"

    fun sendPlayPause(context: Context) {
        send(context.applicationContext, PATH_PLAY_PAUSE)
    }

    fun send(context: Context, path: String) {
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val nodes = mutableSetOf<String>()
                try {
                    val connected = Tasks.await(
                        Wearable.getNodeClient(appContext).connectedNodes,
                        5,
                        TimeUnit.SECONDS,
                    )
                    for (node in connected) nodes.add(node.id)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not list connected nodes", e)
                }
                try {
                    val capability = Tasks.await(
                        Wearable.getCapabilityClient(appContext)
                            .getCapability(WearCapabilities.PHONE_APP, CapabilityClient.FILTER_ALL),
                        5,
                        TimeUnit.SECONDS,
                    )
                    for (node in capability.nodes) nodes.add(node.id)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not query the phone capability", e)
                }
                val messageClient = Wearable.getMessageClient(appContext)
                for (nodeId in nodes) {
                    messageClient.sendMessage(nodeId, path, ByteArray(0))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not send $path to the phone", e)
            }
        }
    }
}
