package com.music.myusiq.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.google.gson.JsonParser
import com.music.myusiq.utils.AppLog as Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Why a sideload update download or install did not finish. */
enum class UpdateFailure {
    /** The release download URL is not an HTTPS GitHub host. */
    BAD_SOURCE,
    /** The bytes received do not match the size in the release metadata. */
    SIZE_MISMATCH,
    /** The APK digest does not match the SHA-256 in the release metadata. */
    HASH_MISMATCH,
    /** Network error, timeout or HTTP error. */
    NETWORK,
    /** The system installer reported a failure. */
    INSTALLER,
}

/** Result of streaming one release APK into the installer session. */
enum class InstallOutcome(val failure: UpdateFailure? = null, val retryable: Boolean = false) {
    SUCCESS,
    BAD_SOURCE(UpdateFailure.BAD_SOURCE),
    SIZE_MISMATCH(UpdateFailure.SIZE_MISMATCH),
    HASH_MISMATCH(UpdateFailure.HASH_MISMATCH),
    NETWORK_ERROR(UpdateFailure.NETWORK, retryable = true),
    INSTALL_ERROR(UpdateFailure.INSTALLER),
}

/**
 * Self-update channel for builds installed outside Google Play (the GitHub
 * releases distribution). Fetches the latest tagged release, compares semantic
 * versions, and streams the APK straight into a PackageInstaller session so the
 * OS handles signature verification and the one-tap update confirmation. The
 * APK never touches shared storage and the app never writes it to disk.
 *
 * The download is checked before it is handed to the installer: the URL must
 * be an HTTPS GitHub host, the bytes read must equal the asset size from the
 * release, and when the release carries a `digest` (sha256:…) the streamed
 * bytes must match it. A short or tampered download abandons the session.
 *
 * Builds installed by Play never reach this object: [InAppUpdates] routes those
 * to the Play update API, keeping the Play-distributed app inside Google's own
 * update mechanism (Play policy) while sideloaded builds update in place.
 */
object GitHubUpdates {
    private const val TAG = "GitHubUpdates"
    const val REPO = "sreejith19931/Myusiq"

    /** Public releases page, where the user reads the notes and gets the APK. */
    const val RELEASES_URL = "https://github.com/sreejith19931/Myusiq/releases"

    private const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"

    /** Hosts GitHub uses for release assets and their CDN redirects. */
    private val TRUSTED_DOWNLOAD_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
        "api.github.com",
    )

    data class LatestRelease(
        val tagName: String,
        val versionName: String,
        val apkUrl: String,
        val sizeBytes: Long,
        /** Lowercase 64-char hex SHA-256 from the release digest, when given. */
        val sha256: String? = null,
    )

    /**
     * True when [latest] (a "vX.Y.Z" tag) describes a version strictly newer
     * than the [current] versionName. Pure logic, unit-tested.
     */
    fun isNewerVersion(current: String, latest: String): Boolean {
        val a = versionComponents(current) ?: return false
        val b = versionComponents(latest) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val l = a.getOrElse(i) { 0 }
            val r = b.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }

    /** "v1.9.1" / "1.9.1" -> [1, 9, 1]; null when it is not a clean version. */
    private fun versionComponents(version: String): List<Int>? {
        val cleaned = version.trim().removePrefix("v").removePrefix("V")
        if (cleaned.isEmpty() || !Regex("""^\d+(\.\d+)*$""").matches(cleaned)) return null
        return cleaned.split('.').map { it.toInt() }
    }

    /** True only for an HTTPS URL on a GitHub release host. */
    fun isTrustedDownloadUrl(rawUrl: String): Boolean = try {
        val url = URL(rawUrl.trim())
        url.protocol.equals("https", ignoreCase = true) &&
            url.host.lowercase() in TRUSTED_DOWNLOAD_HOSTS
    } catch (_: Exception) {
        false
    }

    /** "sha256:<64 hex>" -> lowercase 64-char hex; null when empty or malformed. */
    fun parseDigest(digest: String?): String? {
        val value = digest?.trim().orEmpty()
        if (value.isEmpty()) return null
        val parts = value.split(':', limit = 2)
        if (parts.size != 2 || !parts[0].equals("sha256", ignoreCase = true)) return null
        val hex = parts[1].trim().lowercase()
        return hex.takeIf { it.length == 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * True only when the bytes received match the release size and, when the
     * release published a digest, its SHA-256.
     */
    fun verifyAsset(
        expectedSize: Long,
        expectedSha256: String?,
        actualSize: Long,
        actualSha256: String,
    ): Boolean {
        if (expectedSize <= 0L || actualSize != expectedSize) return false
        if (expectedSha256 == null) return true
        return expectedSha256.equals(actualSha256, ignoreCase = true)
    }

    /**
     * Reads the GitHub release JSON. The APK download URL must point at an
     * HTTPS GitHub host, the asset must have a positive size, and a digest that
     * is present and no `sha256:…` value at all (or a malformed one) rejects
     * the release instead of installing something unchecked.
     */
    fun parseLatestReleaseJson(json: String): LatestRelease? {
        return try {
        val root = JsonParser.parseString(json).asJsonObject
        val tag = root.get("tag_name")?.asString ?: return null
        val assets = root.getAsJsonArray("assets") ?: return null
        val apk = assets.firstOrNull { element ->
            val asset = element.asJsonObject
            val name = asset.get("name")?.asString ?: ""
            name.endsWith(".apk", ignoreCase = true) &&
                !name.contains("wear", ignoreCase = true)
        }?.asJsonObject ?: return null
        val url = apk.get("browser_download_url")?.asString ?: return null
        if (!isTrustedDownloadUrl(url)) return null
        val size = apk.get("size")?.asLong ?: 0L
        if (size <= 0L) return null
        val digestElement = apk.get("digest")
        val digest = if (digestElement == null || digestElement.isJsonNull) {
            null
        } else {
            parseDigest(digestElement.asString) ?: return null
        }
        LatestRelease(tag, tag.removePrefix("v"), url, size, digest)
    } catch (e: Exception) {
        Log.w(TAG, "Release JSON could not be read: ${e.message}")
        null
    }
    }

    /** Fetches the latest non-prerelease GitHub release, or null on any failure. */
    suspend fun fetchLatestRelease(): LatestRelease? = withContext(Dispatchers.IO) {
        if (!com.music.myusiq.utils.OfflineGate.networkAllowed()) return@withContext null
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(LATEST_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (connection.responseCode != 200) return@withContext null
            connection.inputStream.bufferedReader().use { reader ->
                parseLatestReleaseJson(reader.readText())
            }
        } catch (e: Exception) {
            Log.w(TAG, "Release check failed: ${e.message}")
            null
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Streams the APK at [apkUrl] into a PackageInstaller session and commits it
     * only when the size and digest check pass. The caller maps the outcome to
     * a message the user sees.
     */
    suspend fun downloadAndInstall(
        context: Context,
        apkUrl: String,
        sizeBytes: Long,
        expectedSha256: String? = null,
    ): InstallOutcome = withContext(Dispatchers.IO) {
        if (!isTrustedDownloadUrl(apkUrl) || sizeBytes <= 0L) {
            Log.w(TAG, "Refusing update from untrusted source or with no size: $apkUrl")
            return@withContext InstallOutcome.BAD_SOURCE
        }
        val wantedDigest: String? = if (expectedSha256.isNullOrBlank()) {
            null
        } else {
            parseDigest(expectedSha256) ?: return@withContext InstallOutcome.HASH_MISMATCH
        }

        var session: PackageInstaller.Session? = null
        var connection: HttpURLConnection? = null
        try {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL
            )
            val sessionId = installer.createSession(params)
            session = installer.openSession(sessionId)

            connection = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            val code = connection.responseCode
            if (code !in 200..299 || !isTrustedDownloadUrl(connection.url.toString())) {
                Log.w(TAG, "Update download refused: HTTP $code from ${connection.url}")
                runCatching { session.abandon() }
                return@withContext InstallOutcome.NETWORK_ERROR
            }
            val contentLength = connection.contentLengthLong
            if (contentLength > 0L && contentLength != sizeBytes) {
                Log.w(TAG, "Update size mismatch before download: $contentLength vs $sizeBytes")
                runCatching { session.abandon() }
                return@withContext InstallOutcome.SIZE_MISMATCH
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var bytesRead = 0L
            connection.inputStream.use { input ->
                session.openWrite("myusiq_update", 0, sizeBytes).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        bytesRead += read
                    }
                    session.fsync(output)
                }
            }
            val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
            if (bytesRead != sizeBytes) {
                Log.w(TAG, "Update download was $bytesRead of $sizeBytes bytes; not installing")
                runCatching { session.abandon() }
                return@withContext InstallOutcome.SIZE_MISMATCH
            }
            if (wantedDigest != null && !wantedDigest.equals(actualSha256, ignoreCase = true)) {
                Log.w(TAG, "Update download sha256 did not match the release digest; not installing")
                runCatching { session.abandon() }
                return@withContext InstallOutcome.HASH_MISMATCH
            }

            val intent = Intent(context, UpdateStatusReceiver::class.java)
            // PackageInstaller fills the status extras, and the confirm intent for
            // STATUS_PENDING_USER_ACTION, into this PendingIntent. It must be mutable:
            // an immutable receiver drops those extras on Android 12-14 and makes
            // commit() throw on Android 15+ (targetSdk 37).
            val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntentHelper.FLAG_MUTABLE
            } else 0
            val pending = android.app.PendingIntent.getBroadcast(
                context,
                sessionId,
                intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or flag,
            )
            session.commit(pending.intentSender)
            InstallOutcome.SUCCESS
        } catch (e: Exception) {
            Log.e(TAG, "Update install failed: ${e.message}", e)
            runCatching { session?.abandon() }
            InstallOutcome.NETWORK_ERROR
        } finally {
            connection?.disconnect()
        }
    }

    /** Relays the session result to the user; registered only while pending. */
    class UpdateStatusReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            when (status) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    confirm?.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    confirm?.let { context.startActivity(it) }
                }
                PackageInstaller.STATUS_SUCCESS -> Unit
                else -> {
                    val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                    UpdateDownloadState.set(
                        UpdateDownloadState.Phase.FAILED,
                        UpdateFailure.INSTALLER,
                        message.takeIf { it.isNotBlank() },
                    )
                }
            }
        }
    }
}

/** Kept separate so the receiver code stays compile-clean across API levels. */
private object PendingIntentHelper {
    const val FLAG_MUTABLE = android.app.PendingIntent.FLAG_MUTABLE
}
