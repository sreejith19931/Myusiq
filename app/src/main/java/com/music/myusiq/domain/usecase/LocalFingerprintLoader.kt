package com.music.myusiq.domain.usecase

import android.content.Context
import android.net.Uri
import com.music.myusiq.utils.SpectralFingerprintExtractor
import kotlinx.coroutines.CancellationException
import java.io.File

/** Loads a local track's spectral fingerprint for audio-identity checks. */
fun interface LocalFingerprintLoader {
    suspend fun load(context: Context?, path: String): ChromaFingerprint?
}

/**
 * Decodes the local audio file once to a chroma fingerprint and caches it by
 * path + size + mtime for the scan session. Returns null when there is no
 * readable file/context; callers must then refuse audio-identified matches
 * rather than trust the weak envelope alone.
 */
object RemoteLocalFingerprintLoader : LocalFingerprintLoader {

    private val cache = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, ChromaFingerprint>(16, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, ChromaFingerprint>?,
            ): Boolean = size > 24
        }
    )

    override suspend fun load(context: Context?, path: String): ChromaFingerprint? {
        if (context == null || path.isBlank()) return null
        val file = File(path)
        if (!file.exists() || !file.isFile) return null
        val key = "${file.absolutePath}|${file.length()}|${file.lastModified()}"
        synchronized(cache) { cache[key]?.let { return it } }
        val fingerprint = try {
            SpectralFingerprintExtractor.extract(context, Uri.fromFile(file))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (fingerprint != null) {
            synchronized(cache) { cache[key] = fingerprint }
        }
        return fingerprint
    }
}
