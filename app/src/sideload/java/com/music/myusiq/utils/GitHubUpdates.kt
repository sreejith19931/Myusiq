package com.music.myusiq.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.io.ByteArrayOutputStream
import java.net.URL
import java.security.MessageDigest
import com.google.gson.JsonParser

object GitHubUpdates {

    const val RELEASES_URL = "https://github.com/sreejith19931/Myusiq/releases"

    private val TRUSTED_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
    )

    @JvmStatic
    fun isTrustedDownloadUrl(url: String): Boolean {
        if (url.isBlank()) return false
        return try {
            val u = URL(url)
            u.protocol == "https" && u.host in TRUSTED_HOSTS
        } catch (_: Exception) {
            false
        }
    }

    @JvmStatic
    fun parseDigest(digest: String?): String? {
        if (digest.isNullOrBlank()) return null
        val prefix = "sha256:"
        if (!digest.startsWith(prefix, ignoreCase = true)) return null
        val hex = digest.substring(prefix.length).trim().lowercase()
        if (hex.length != 64) return null
        if (!hex.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return hex
    }

    @JvmStatic
    fun sha256Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    @JvmStatic
    fun verifyAsset(
        expectedSize: Long,
        expectedDigest: String?,
        actualSize: Long,
        actualDigest: String,
    ): Boolean {
        if (expectedSize <= 0L) return false
        if (actualSize != expectedSize) return false
        if (expectedDigest != null && expectedDigest != actualDigest) return false
        return true
    }

    @JvmStatic
    fun parseLatestReleaseJson(json: String): Release? {
        return try {
            val obj = JsonParser.parseString(json).asJsonObject
            val tagName = obj.get("tag_name")?.asString?.trim() ?: return null
            if (tagName.isBlank()) return null
            val versionName = tagName.removePrefix("v").removePrefix("V")
            val assets = obj.get("assets")?.asJsonArray ?: return null
            // Find the main phone APK (not Wear)
            var bestAsset: com.google.gson.JsonObject? = null
            for (i in 0 until assets.size()) {
                val asset = assets.get(i).asJsonObject
                val name = asset.get("name")?.asString ?: ""
                if (name.endsWith(".apk") && !name.contains("Wear", ignoreCase = true)) {
                    bestAsset = asset
                    break
                }
            }
            if (bestAsset == null) return null
            val downloadUrl = bestAsset.get("browser_download_url")?.asString ?: return null
            if (!isTrustedDownloadUrl(downloadUrl)) return null
            val size = bestAsset.get("size")?.asLong ?: return null
            if (size <= 0L) return null
            val digestRaw = bestAsset.get("digest")?.asString
            val digest = parseDigest(digestRaw)
            // If digest was provided but malformed, reject
            if (!digestRaw.isNullOrBlank() && digest == null) return null

            Release(
                versionName = versionName,
                sizeBytes = size,
                apkUrl = downloadUrl,
                sha256 = digest,
            )
        } catch (_: Exception) {
            null
        }
    }

    @JvmStatic
    fun fetchLatestRelease(): Release? {
        return try {
            val client = okhttp3.OkHttpClient.Builder()
                .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .build()
            val requestBuilder = okhttp3.Request.Builder()
                .url("https://api.github.com/repos/sreejith19931/Myusiq/releases/latest")
                .header("Accept", "application/vnd.github+json")
            val token = com.music.myusiq.BuildConfig.GITHUB_TOKEN
            if (token.isNotBlank()) {
                requestBuilder.header("Authorization", "Bearer $token")
            }
            val response = client.newCall(requestBuilder.build()).execute()
            if (!response.isSuccessful) return null
            val body = response.body?.string() ?: return null
            parseLatestReleaseJson(body)
        } catch (_: Exception) {
            null
        }
    }

    @JvmStatic
    fun isNewerVersion(current: String, release: String): Boolean {
        val cur = current.removePrefix("v").removePrefix("V").split(".")
        val rel = release.removePrefix("v").removePrefix("V").split(".")
        var i = 0
        while (i < cur.size && i < rel.size) {
            val c = cur[i].toIntOrNull() ?: return false
            val r = rel[i].toIntOrNull()
            if (r == null) return false
            if (r > c) return true
            if (r < c) return false
            i++
        }
        return i < rel.size
    }

    @JvmStatic
    fun downloadAndInstall(context: Context, release: Release): Boolean = false

    @JvmStatic
    fun downloadAndInstall(context: Context, url: String, size: Long, digest: String?): InstallOutcome {
        // Skeletal: actual download not implemented yet
        return InstallOutcome.NETWORK_ERROR
    }

    data class Release(
        val versionName: String,
        val sizeBytes: Long,
        val apkUrl: String,
        val sha256: String?,
    )

    /**
     * Receives the PackageInstaller session result for GitHub self-updates.
     */
    class UpdateStatusReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Handle install result
        }
    }
}
