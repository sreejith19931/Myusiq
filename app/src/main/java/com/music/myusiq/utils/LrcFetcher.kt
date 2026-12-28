package com.music.myusiq.utils

import com.google.gson.JsonParser
import com.music.myusiq.utils.AppLog as Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

class LrcFetcher(private val client: OkHttpClient = defaultClient) {

    /**
     * Fetches synced (or plain) lyrics asynchronously from LRCLIB using OkHttp and Coroutines.
     *
     * @param artist Artist name
     * @param title Track/Song title
     * @param album Optional album name
     * @param durationSeconds Optional song duration in seconds
     * @return Synced lyrics string if available, falling back to plain lyrics, or null if not found.
     */
    suspend fun fetchSyncedLyrics(
        artist: String,
        title: String,
        album: String? = null,
        durationSeconds: Int? = null
    ): String? = withContext(Dispatchers.IO) {
        if (!OfflineGate.networkAllowed()) return@withContext null
        val urlBuilder = HttpUrl.Builder()
            .scheme("https")
            .host("lrclib.net")
            .addPathSegments("api/get")
            .addQueryParameter("artist_name", artist)
            .addQueryParameter("track_name", title)

        if (!album.isNullOrBlank()) urlBuilder.addQueryParameter("album_name", album)
        if (durationSeconds != null && durationSeconds > 0) {
            urlBuilder.addQueryParameter("duration", durationSeconds.toString())
        }

        val request = Request.Builder().url(urlBuilder.build()).build()

        try {
            // Enqueue instead of blocking execute(): cancelling the coroutine
            // cancels the HTTP call, and the tuned client bounds the wait.
            suspendCancellableCoroutine { cont ->
                val call = client.newCall(request)
                cont.invokeOnCancellation { runCatching { call.cancel() } }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (!cont.isActive) return
                        Log.d("LrcFetcher", "Lyrics request failed: ${e.message}")
                        if (cont.isActive) cont.resume(null)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val parsed = try {
                            response.use { r ->
                                if (!r.isSuccessful) {
                                    null
                                } else {
                                    val responseBody = r.body?.string()
                                    if (responseBody == null) {
                                        null
                                    } else {
                                        val json = JsonParser.parseString(responseBody).asJsonObject
                                        // Return synced lyrics if available, fallback to plain lyrics
                                        json.get("syncedLyrics")?.takeIf { !it.isJsonNull }?.asString
                                            ?: json.get("plainLyrics")?.takeIf { !it.isJsonNull }?.asString
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            Log.d("LrcFetcher", "Could not parse lyrics response: ${e.message}")
                            null
                        }
                        if (cont.isActive) cont.resume(parsed)
                    }
                })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d("LrcFetcher", "Lyrics request failed: ${e.message}")
            null
        }
    }

    private companion object {
        val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
