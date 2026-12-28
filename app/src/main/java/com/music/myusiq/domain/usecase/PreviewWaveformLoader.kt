package com.music.myusiq.domain.usecase

import android.content.Context
import android.net.Uri
import com.music.myusiq.utils.OfflineGate
import com.music.myusiq.utils.WaveformExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Loads and decodes a candidate's preview audio into a [PreviewWaveform]. */
fun interface PreviewWaveformLoader {
    suspend fun load(context: Context?, url: String): PreviewWaveform?
}

/**
 * Downloads the provider's short preview into the app cache, decodes its RMS
 * envelope with the same extractor used for local tracks, and removes the
 * temporary file. Successful previews are cached by URL so a scan of several
 * tracks from one album does not download the same clip repeatedly.
 *
 * Only HTTPS URLs on the known metadata provider hosts are fetched, redirects
 * are re-validated against the same allowlist, and a cancelled or timed-out
 * load cancels the HTTP call and the decode instead of leaking them.
 */
object RemotePreviewWaveformLoader : PreviewWaveformLoader {

    const val TEMP_PREFIX = "janitor_preview_"

    private const val MAX_BYTES = 8L * 1024 * 1024
    private const val MAX_REDIRECTS = 3
    private const val LOAD_TIMEOUT_MS = 15_000L

    /** Hosts (and their subdomains) that may serve preview clips. */
    private val ALLOWED_HOST_SUFFIXES = listOf(
        "itunes.apple.com",
        "mzstatic.com",
        "dzcdn.net",
        "deezer.com",
    )

    /** Serialises concurrent loads of the same URL (single-flight). */
    private val inflight = ConcurrentHashMap<String, Mutex>()

    private val cache = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, PreviewWaveform>(32, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, PreviewWaveform>?,
            ): Boolean = size > 64
        }
    )

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            // Redirects are followed manually so every hop is validated.
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    /** True when [url] is HTTPS on an allowed preview-provider host. */
    fun isAllowedUrl(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps) return false
        val host = parsed.host.lowercase()
        return ALLOWED_HOST_SUFFIXES.any { suffix ->
            host == suffix || host.endsWith(".$suffix")
        }
    }

    override suspend fun load(context: Context?, url: String): PreviewWaveform? {
        if (context == null || url.isBlank() || !OfflineGate.networkAllowed()) return null
        if (!isAllowedUrl(url)) return null
        synchronized(cache) { cache[url]?.let { return it } }

        val appContext = context.applicationContext
        val lock = inflight.computeIfAbsent(url) { Mutex() }
        return try {
            lock.withLock {
                // Another caller may have finished while this one waited.
                synchronized(cache) { cache[url]?.let { return@withLock it } }
                val loaded = try {
                    withTimeoutOrNull(LOAD_TIMEOUT_MS) {
                        withContext(Dispatchers.IO) {
                            downloadAndExtract(appContext, url)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (loaded != null) synchronized(cache) { cache[url] = loaded }
                loaded
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            if (!lock.isLocked) inflight.remove(url, lock)
        }
    }

    private suspend fun downloadAndExtract(context: Context, url: String): PreviewWaveform? {
        val temp = try {
            File.createTempFile(TEMP_PREFIX, suffixFor(url), context.cacheDir)
        } catch (_: Exception) {
            return null
        }
        try {
            val downloaded = try {
                downloadTo(url, temp)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!downloaded) return null

            // One MediaCodec decode yields both the RMS envelope and the
            // spectral-chroma fingerprint for this preview.
            val extracted = WaveformExtractor.extractPreviewAudio(
                context = context,
                uri = Uri.fromFile(temp),
                windowCount = WaveformMatch.WINDOW_COUNT,
                allowSyntheticFallback = false,
            ) ?: return null
            if (extracted.durationMs <= 0L || extracted.amplitudes.isBlank()) return null
            return PreviewWaveform(extracted.amplitudes, extracted.durationMs, extracted.fingerprint)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        } finally {
            try {
                temp.delete()
            } catch (_: Exception) {
                // Best effort cleanup of the temporary preview.
            }
        }
    }

    private suspend fun downloadTo(url: String, target: File): Boolean {
        var current = url
        var hops = 0
        while (true) {
            if (!isAllowedUrl(current)) return false
            val request = Request.Builder()
                .url(current)
                .header("User-Agent", "MyusiqMusicPlayer/1.0")
                .build()
            val response = client.newCall(request).await()
            response.use { resp ->
                if (resp.isRedirect) {
                    if (hops >= MAX_REDIRECTS) return false
                    current = resp.header("Location")?.let { resolveRedirect(current, it) } ?: return false
                    hops++
                    return@use null
                }
                if (!resp.isSuccessful) return false
                val body = resp.body ?: return false
                if (body.contentLength() > MAX_BYTES) return false
                var total = 0L
                body.byteStream().use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > MAX_BYTES) return false
                            output.write(buffer, 0, read)
                        }
                    }
                }
                return total > 0L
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
                if (cont.isActive) cont.resume(response) else response.close()
            }
        })
    }

    private fun suffixFor(url: String): String {
        val path = url.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "m4a", "mp3", "aac", "mp4", "ogg", "opus", "wav" -> ".$ext"
            else -> ".audio"
        }
    }
}
