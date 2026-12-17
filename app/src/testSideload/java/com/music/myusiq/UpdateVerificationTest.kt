package com.music.myusiq

import com.music.myusiq.utils.GitHubUpdates
import com.music.myusiq.utils.InstallOutcome
import com.music.myusiq.utils.UpdateDownloadState
import com.music.myusiq.utils.UpdateDownloadWorker
import com.music.myusiq.utils.UpdateFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** R21 + I13: updater URL, size and SHA-256 checks, unique work names. */
class UpdateVerificationTest {

    @Before
    fun resetState() {
        UpdateDownloadState.reset()
    }

    @Test
    fun `trusted github hosts over https are accepted`() {
        assertTrue(GitHubUpdates.isTrustedDownloadUrl("https://github.com/sreejith19931/Myusiq/releases/download/v1.9.2/Myusiq.apk"))
        assertTrue(GitHubUpdates.isTrustedDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/abc"))
        assertTrue(GitHubUpdates.isTrustedDownloadUrl("https://release-assets.githubusercontent.com/release/abc"))
    }

    @Test
    fun `plain http and foreign hosts are rejected`() {
        assertFalse(GitHubUpdates.isTrustedDownloadUrl("http://github.com/sreejith19931/Myusiq/releases/download/v1.9.2/Myusiq.apk"))
        assertFalse(GitHubUpdates.isTrustedDownloadUrl("https://github.com.evil.example/Myusiq.apk"))
        assertFalse(GitHubUpdates.isTrustedDownloadUrl("https://evil.example/Myusiq.apk"))
        assertFalse(GitHubUpdates.isTrustedDownloadUrl("file:///sdcard/Myusiq.apk"))
        assertFalse(GitHubUpdates.isTrustedDownloadUrl(""))
        assertFalse(GitHubUpdates.isTrustedDownloadUrl("not a url"))
    }

    @Test
    fun `sha256 digest is parsed only when it is well formed`() {
        val hex = "a".repeat(64)
        assertEquals(hex, GitHubUpdates.parseDigest("sha256:$hex"))
        assertEquals("0123456789abcdef".repeat(4), GitHubUpdates.parseDigest("SHA256:${"0123456789ABCDEF".repeat(4)}"))

        assertNull(GitHubUpdates.parseDigest(null))
        assertNull(GitHubUpdates.parseDigest(""))
        assertNull(GitHubUpdates.parseDigest("sha256:"))
        assertNull(GitHubUpdates.parseDigest("md5:$hex"))
        assertNull(GitHubUpdates.parseDigest("sha256:" + "z".repeat(64)))
        assertNull(GitHubUpdates.parseDigest("sha256:" + "a".repeat(63)))
        assertNull(GitHubUpdates.parseDigest("a".repeat(64)))
    }

    @Test
    fun `sha256 helper matches the known vector`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            GitHubUpdates.sha256Hex(ByteArray(0)),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            GitHubUpdates.sha256Hex("abc".toByteArray(Charsets.UTF_8)),
        )
    }

    @Test
    fun `asset verification needs the exact size and matching digest`() {
        val hash = "b".repeat(64)
        assertTrue(GitHubUpdates.verifyAsset(100L, hash, 100L, hash))
        assertTrue(GitHubUpdates.verifyAsset(100L, null, 100L, hash))

        assertFalse("short download", GitHubUpdates.verifyAsset(100L, null, 99L, hash))
        assertFalse("long download", GitHubUpdates.verifyAsset(100L, null, 101L, hash))
        assertFalse("tampered bytes", GitHubUpdates.verifyAsset(100L, hash, 100L, "c".repeat(64)))
        assertFalse("missing expected size", GitHubUpdates.verifyAsset(0L, null, 0L, hash))
    }

    @Test
    fun `release json is parsed with size and digest`() {
        val hash = "d".repeat(64)
        val json = """
            {
              "tag_name": "v1.9.2",
              "assets": [
                {"name": "Myusiq-Wear-v1.9.2.apk", "browser_download_url": "https://github.com/sreejith19931/Myusiq/releases/download/v1.9.2/Myusiq-Wear.apk", "size": 10, "digest": "sha256:$hash"},
                {"name": "Myusiq-v1.9.2.apk", "browser_download_url": "https://github.com/sreejith19931/Myusiq/releases/download/v1.9.2/Myusiq.apk", "size": 123456, "digest": "sha256:$hash"}
              ]
            }
        """.trimIndent()
        val release = GitHubUpdates.parseLatestReleaseJson(json)
        assertNotNull(release)
        assertEquals("1.9.2", release!!.versionName)
        assertEquals(123456L, release.sizeBytes)
        assertEquals(hash, release.sha256)
        assertTrue(release.apkUrl.endsWith("Myusiq.apk"))
    }

    @Test
    fun `release json without a digest is accepted but malformed digest is rejected`() {
        val noDigest = """
            {"tag_name":"v1.9.2","assets":[{"name":"Myusiq.apk","browser_download_url":"https://github.com/sreejith19931/Myusiq/releases/download/v1.9.2/Myusiq.apk","size":123}]}
        """.trimIndent()
        val release = GitHubUpdates.parseLatestReleaseJson(noDigest)
        assertNotNull(release)
        assertNull(release!!.sha256)

        val badDigest = """
            {"tag_name":"v1.9.2","assets":[{"name":"Myusiq.apk","browser_download_url":"https://github.com/sreejith19931/Myusiq/releases/download/v1.9.2/Myusiq.apk","size":123,"digest":"sha256:nothex"}]}
        """.trimIndent()
        assertNull(GitHubUpdates.parseLatestReleaseJson(badDigest))
    }

    @Test
    fun `release json with a foreign or http download host is rejected`() {
        val foreign = """
            {"tag_name":"v1.9.2","assets":[{"name":"Myusiq.apk","browser_download_url":"https://evil.example/Myusiq.apk","size":123}]}
        """.trimIndent()
        assertNull(GitHubUpdates.parseLatestReleaseJson(foreign))

        val http = """
            {"tag_name":"v1.9.2","assets":[{"name":"Myusiq.apk","browser_download_url":"http://github.com/sreejith19931/Myusiq/releases/download/v1.9.2/Myusiq.apk","size":123}]}
        """.trimIndent()
        assertNull(GitHubUpdates.parseLatestReleaseJson(http))
    }

    @Test
    fun `release json with no size is rejected`() {
        val noSize = """
            {"tag_name":"v1.9.2","assets":[{"name":"Myusiq.apk","browser_download_url":"https://github.com/sreejith19931/Myusiq/releases/download/v1.9.2/Myusiq.apk"}]}
        """.trimIndent()
        assertNull(GitHubUpdates.parseLatestReleaseJson(noSize))
    }

    @Test
    fun `work names are unique per version and digest`() {
        val a = UpdateDownloadWorker.workNameFor("1.9.2", "a".repeat(64))
        val b = UpdateDownloadWorker.workNameFor("1.9.3", "a".repeat(64))
        val c = UpdateDownloadWorker.workNameFor("1.9.2", "b".repeat(64))
        val noDigest = UpdateDownloadWorker.workNameFor("1.9.2", null)

        assertTrue(a.startsWith(UpdateDownloadWorker.WORK_NAME_PREFIX))
        assertTrue(a != b)
        assertTrue(a != c)
        assertTrue(a != noDigest)
        assertEquals("myusiq_update_download_1.9.2_${"a".repeat(12)}", a)
    }

    @Test
    fun `failure state records the reason and resets cleanly`() {
        UpdateDownloadState.set(UpdateDownloadState.Phase.FAILED, UpdateFailure.HASH_MISMATCH)
        assertEquals(UpdateFailure.HASH_MISMATCH, UpdateDownloadState.failure.value)
        assertFalse(UpdateDownloadState.isDownloading())

        UpdateDownloadState.set(UpdateDownloadState.Phase.FAILED, UpdateFailure.INSTALLER, "signature mismatch")
        assertEquals("signature mismatch", UpdateDownloadState.failureMessage.value)

        UpdateDownloadState.reset()
        assertEquals(UpdateDownloadState.Phase.IDLE, UpdateDownloadState.phase.value)
        assertNull(UpdateDownloadState.failure.value)
        assertNull(UpdateDownloadState.failureMessage.value)
    }

    @Test
    fun `only network failures are retryable`() {
        assertTrue(InstallOutcome.NETWORK_ERROR.retryable)
        assertEquals(UpdateFailure.NETWORK, InstallOutcome.NETWORK_ERROR.failure)
        assertFalse(InstallOutcome.SIZE_MISMATCH.retryable)
        assertEquals(UpdateFailure.SIZE_MISMATCH, InstallOutcome.SIZE_MISMATCH.failure)
        assertFalse(InstallOutcome.HASH_MISMATCH.retryable)
        assertEquals(UpdateFailure.HASH_MISMATCH, InstallOutcome.HASH_MISMATCH.failure)
        assertFalse(InstallOutcome.BAD_SOURCE.retryable)
        assertFalse(InstallOutcome.INSTALL_ERROR.retryable)
        assertNull(InstallOutcome.SUCCESS.failure)
    }
}
