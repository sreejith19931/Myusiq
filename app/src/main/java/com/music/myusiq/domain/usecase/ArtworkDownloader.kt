package com.music.myusiq.domain.usecase

import android.content.Context
import android.net.Uri
import com.music.myusiq.utils.AppLog as Log
import com.music.myusiq.utils.OfflineGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/**
 * Downloads album covers from the metadata providers into the app cache.
 *
 * Only HTTPS URLs on the known provider hosts are fetched, every redirect is
 * checked against the same allowlist, the offline switch is respected, and
 * the download is size-capped and cancellable. Each call gets its own temp
 * file so parallel scans cannot overwrite one another's artwork.
 */
object ArtworkDownloader {

    const val TEMP_PREFIX = "temp_art_"
    const val MAX_BYTES = 5L * 1024 * 1024
    private const val MAX_REDIRECTS = 3

    private val ALLOWED_HOST_SUFFIXES = listOf(
        "itunes.apple.com",
        "mzstatic.com",
        "dzcdn.net",
        "deezer.com",
    )

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun isAllowedUrl(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps) return false
        val host = parsed.host.lowercase()
        return ALLOWED_HOST_SUFFIXES.any { suffix ->
            host == suffix || host.endsWith(".$suffix")
        }
    }

    suspend fun download(context: Context, imageUrl: String): Uri? {
        if (imageUrl.isBlank() || !OfflineGate.networkAllowed()) return null
        if (!isAllowedUrl(imageUrl)) return null
        val appContext = context.applicationContext
        return try {
            withContext(Dispatchers.IO) {
                downloadToCache(appContext, imageUrl)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ArtworkDownloader", "Could not download artwork: $imageUrl", e)
            null
        }
    }

    private suspend fun downloadToCache(context: Context, imageUrl: String): Uri? {
        var current = imageUrl
        var hops = 0
        while (true) {
            if (!isAllowedUrl(current)) return null
            val request = Request.Builder()
                .url(current)
                .header("User-Agent", "MyusiqMusicPlayer/1.0")
                .build()
            val response = client.newCall(request).await()
            response.use { resp ->
                if (resp.isRedirect) {
                    if (hops >= MAX_REDIRECTS) return null
                    current = resp.header("Location")?.let { resolveRedirect(current, it) } ?: return null
                    hops++
                    return@use null
                }
                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null
                if (body.contentLength() > MAX_BYTES) return null

                val temp = try {
                    File.createTempFile(TEMP_PREFIX, suffixFor(resp.header("Content-Type")), context.cacheDir)
                } catch (_: Exception) {
                    return null
                }
                try {
                    var total = 0L
                    body.byteStream().use { input ->
                        temp.outputStream().use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                total += read
                                if (total > MAX_BYTES) throw IOException("Artwork exceeds ${MAX_BYTES} bytes")
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                    if (total > 0L && temp.exists() && temp.length() > 0L) {
                        return Uri.fromFile(temp)
                    }
                    null
                } catch (e: CancellationException) {
                    temp.delete()
                    throw e
                } catch (_: Exception) {
                    temp.delete()
                    null
                }
            } ?: continue
        }
    }

    private fun resolveRedirect(base: String, location: String): String? {
        val baseUrl = base.toHttpUrlOrNull() ?: return null
        val resolved: HttpUrl = baseUrl.resolve(location) ?: return null
        return resolved.toString().takeIf { isAllowedUrl(it) }
    }

    private val Response.isRedirect: Boolean
        get() = code == 301 || code == 302 || code == 303 || code == 307 || code == 308

    private fun suffixFor(contentType: String?): String = when {
        contentType == null -> ".jpg"
        contentType.contains("png", ignoreCase = true) -> ".png"
        contentType.contains("webp", ignoreCase = true) -> ".webp"
        contentType.contains("gif", ignoreCase = true) -> ".gif"
        else -> ".jpg"
    }

    /** Cancellable bridge to OkHttp's async call: cancellation aborts the request. */
    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation {
            try {
                cancel()
            } catch (_: Exception) {
                // Already finished.
            }
        }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resumeWith(Result.success(response)) else response.close()
            }
        })
    }

    /**
     * Removes only old Janitor temporary artwork. A fresh file may still be
     * referenced by an open review sheet, so it is left alone.
     */
    fun cleanupStaleTempArt(context: Context, maxAgeMs: Long = 24L * 60 * 60 * 1000) {
        try {
            val cutoff = System.currentTimeMillis() - maxAgeMs
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.startsWith(TEMP_PREFIX) && file.lastModified() < cutoff) {
                    if (!file.delete()) Log.w("ArtworkDownloader", "Could not delete ${file.name}")
                }
            }
        } catch (e: Exception) {
            Log.w("ArtworkDownloader", "Could not clean the artwork cache", e)
        }
    }
}
