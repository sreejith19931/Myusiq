package com.music.myusiq.domain.usecase

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Artwork downloads must only touch HTTPS hosts belonging to the metadata
 * providers, reject lookalike hosts and plain HTTP, and follow redirects only
 * after checking the new URL against the same allowlist.
 */
class ArtworkDownloaderTest {

    private val source: String = file(
        "app/src/main/java/com/music/myusiq/domain/usecase/ArtworkDownloader.kt"
    ).readText()

    @Test
    fun `provider hosts over https are allowed`() {
        assertTrue(ArtworkDownloader.isAllowedUrl("https://itunes.apple.com/search?term=x"))
        assertTrue(ArtworkDownloader.isAllowedUrl("https://is1-ssl.mzstatic.com/image/thumb/a.jpg"))
        assertTrue(ArtworkDownloader.isAllowedUrl("https://mzstatic.com/cover.jpg"))
        assertTrue(ArtworkDownloader.isAllowedUrl("https://cdns-images.dzcdn.net/images/cover/a.jpg"))
        assertTrue(ArtworkDownloader.isAllowedUrl("https://api.deezer.com/album/1"))
    }

    @Test
    fun `plain http and lookalike hosts are rejected`() {
        assertFalse(ArtworkDownloader.isAllowedUrl("http://itunes.apple.com/cover.jpg"))
        assertFalse(ArtworkDownloader.isAllowedUrl("https://itunes.apple.com.evil.test/cover.jpg"))
        assertFalse(ArtworkDownloader.isAllowedUrl("https://evil-itunes.apple.com/cover.jpg"))
        assertFalse(ArtworkDownloader.isAllowedUrl("https://notmzstatic.com/cover.jpg"))
        assertFalse(ArtworkDownloader.isAllowedUrl("https://mzstatic.com.evil.test/cover.jpg"))
        assertFalse(ArtworkDownloader.isAllowedUrl("https://example.com/cover.jpg"))
        assertFalse(ArtworkDownloader.isAllowedUrl("https://itunes.apple.com@evil.test/cover.jpg"))
        assertFalse(ArtworkDownloader.isAllowedUrl("ftp://itunes.apple.com/cover.jpg"))
        assertFalse(ArtworkDownloader.isAllowedUrl(""))
        assertFalse(ArtworkDownloader.isAllowedUrl("not a url"))
    }

    @Test
    fun `downloads are gated, capped, cancellable and redirect checked`() {
        assertTrue(source.contains("if (imageUrl.isBlank() || !OfflineGate.networkAllowed()) return null"))
        assertTrue(source.contains("followRedirects(false)"))
        assertTrue(source.contains("followSslRedirects(false)"))
        assertTrue(source.contains("if (hops >= MAX_REDIRECTS) return null"))
        assertTrue(source.contains("if (!isAllowedUrl(current)) return null"))
        assertTrue(source.contains("if (total > MAX_BYTES) throw IOException("))
        assertTrue(source.contains("currentCoroutineContext().ensureActive()"))
        assertTrue(source.contains("TEMP_PREFIX = \"temp_art_\""))
        assertTrue(source.contains("File.createTempFile(TEMP_PREFIX"))
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File("../$path")
}
