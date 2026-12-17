package com.music.myusiq.utils

import android.os.Environment

actual object PlatformUtils {
    actual fun normalizePath(path: String): String {
        if (path.isBlank()) return ""
        // URIs keep their scheme: content:// document URIs from the folder
        // picker must stay usable as content URIs.
        if (PathNormalizer.isUri(path)) return PathNormalizer.normalize(path, "")
        val externalStorage = runCatching {
            Environment.getExternalStorageDirectory()?.absolutePath.orEmpty()
        }.getOrDefault("")
        return PathNormalizer.normalize(path, externalStorage)
    }

    actual fun getCurrentTimeMillis(): Long = System.currentTimeMillis()
}
