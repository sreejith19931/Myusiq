package com.music.myusiq.utils

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LRCLIB parsing, without a network: an interceptor answers every call, so the
 * real [LrcFetcher] runs its own URL building and JSON reading.
 */
class LrcFetcherTest {

    private val requestedUrls = mutableListOf<String>()

    private fun fetcher(status: Int, body: String): LrcFetcher {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestedUrls.add(chain.request().url.toString())
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(status)
                    .message("test")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        return LrcFetcher(client)
    }

    @Test
    fun `synced lyrics win over plain lyrics`() = runBlocking {
        val json = """{"syncedLyrics":"[00:12.00]la la","plainLyrics":"la la"}"""
        assertEquals("[00:12.00]la la", fetcher(200, json).fetchSyncedLyrics("Artist", "Title"))
    }

    @Test
    fun `plain lyrics are used when there is no synced file`() = runBlocking {
        val json = """{"syncedLyrics":null,"plainLyrics":"only plain"}"""
        assertEquals("only plain", fetcher(200, json).fetchSyncedLyrics("Artist", "Title"))
    }

    @Test
    fun `an empty answer gives nothing`() = runBlocking {
        assertNull(fetcher(200, """{"syncedLyrics":null,"plainLyrics":null}""").fetchSyncedLyrics("A", "T"))
    }

    @Test
    fun `a failed request gives nothing`() = runBlocking {
        assertNull(fetcher(404, """{"message":"not found"}""").fetchSyncedLyrics("A", "T"))
    }

    @Test
    fun `the request carries the track, the album and the length`() = runBlocking {
        fetcher(200, """{"plainLyrics":"x"}""")
            .fetchSyncedLyrics("A R", "T 1", album = "The Album", durationSeconds = 212)

        val url = requestedUrls.single()
        assertTrue(url, url.startsWith("https://lrclib.net/api/get?"))
        assertTrue(url, url.contains("artist_name=A%20R") || url.contains("artist_name=A+R"))
        assertTrue(url, url.contains("track_name=T%201") || url.contains("track_name=T+1"))
        assertTrue(url, url.contains("album_name=The%20Album") || url.contains("album_name=The+Album"))
        assertTrue(url, url.contains("duration=212"))
    }

    @Test
    fun `no album and no length are left out of the request`() = runBlocking {
        fetcher(200, """{"plainLyrics":"x"}""").fetchSyncedLyrics("A", "T", album = "  ", durationSeconds = 0)

        val url = requestedUrls.single()
        assertTrue(url, !url.contains("album_name"))
        assertTrue(url, !url.contains("duration"))
    }
}
