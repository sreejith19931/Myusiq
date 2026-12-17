package com.music.myusiq.utils

import kotlin.math.abs

/**
 * Pure path and URI normalisation rules, shared by the Android helper and the
 * JVM tests.
 *
 * - A URI (`content://…`, `file://…`, anything with a `scheme://`) is returned
 *   untouched. Passing a `content://` document URI through `File(path)` used to
 *   produce `/content:/…`, which broke SAF-only tracks.
 * - A filesystem path gets duplicate slashes collapsed, the Android storage
 *   aliases (`/sdcard`, `/mnt/sdcard`, `/storage/self/primary`) mapped to the
 *   real external storage root, and its trailing slash removed.
 */
object PathNormalizer {

    private val URI_SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    private val MULTI_SLASH = Regex("/{2,}")

    private val STORAGE_ALIASES = listOf("/sdcard", "/mnt/sdcard", "/storage/self/primary")

    /** True when [path] is a URI such as `content://…` or `file://…`. */
    fun isUri(path: String): Boolean = URI_SCHEME.containsMatchIn(path.trim())

    /**
     * Normalised form of [path].
     *
     * [externalStorage] is the real root that the aliases map to, for example
     * `/storage/emulated/0`. It comes from the platform in the Android actual;
     * tests pass it directly.
     */
    fun normalize(path: String, externalStorage: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return ""
        if (isUri(trimmed)) return trimmed

        var normalized = trimmed.replace(MULTI_SLASH, "/")
        val root = externalStorage.trim().trimEnd('/')
        if (root.isNotEmpty()) {
            for (alias in STORAGE_ALIASES) {
                // Match the alias on a path boundary only: /sdcard2 is not /sdcard.
                if (normalized.equals(alias, ignoreCase = true)) {
                    normalized = root
                    break
                }
                val aliasWithSlash = "$alias/"
                if (normalized.startsWith(aliasWithSlash, ignoreCase = true)) {
                    normalized = root + normalized.substring(alias.length)
                    break
                }
            }
        }
        if (normalized.length > 1 && normalized.endsWith("/")) {
            normalized = normalized.trimEnd('/').ifEmpty { "/" }
        }
        return normalized
    }

    /**
     * The one synthetic track id rule for files the media store does not index.
     * The scanner and the playlist resolver both call this with an already
     * normalised path, so aliased paths produce the same id.
     */
    fun canonicalId(path: String): Long = abs(path.hashCode().toLong())
}
