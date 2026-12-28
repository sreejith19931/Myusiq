package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Provider payloads are untrusted JSON from the public internet. These tests
 * feed real-shaped and hostile payloads to the pure parsers, and pin the
 * title compatibility gate used alongside waveform verification.
 */
class CloudMetadataResolverTest {

    // ------------------------------------------------------------- iTunes ----

    @Test
    fun `itunes payload picks the best matching song and upgrades artwork`() {
        val body = """
            {"resultCount":2,"results":[
              {"artistName":"Unrelated Band","trackName":"Different Song","collectionName":"X"},
              {"artistName":"A R Rahman","trackName":"Alaakaa Loova","collectionName":"Rockstar",
               "releaseDate":"2023-10-13T07:00:00Z","primaryGenreName":"Soundtrack",
               "artworkUrl100":"https://is1.mzstatic.com/image/100x100bb.jpg",
               "trackTimeMillis":245000,
               "previewUrl":"https://audio-ssl.itunes.apple.com/preview.m4a"}
            ]}
        """.trimIndent()

        val result = CloudMetadataResolver.parseItunesSearch(body, "Alaakaa Loova", "A R Rahman")
        assertNotNull(result)
        assertEquals("Rockstar", result!!.album)
        assertEquals("2023", result.year)
        assertEquals("Soundtrack", result.genre)
        assertEquals("https://is1.mzstatic.com/image/1000x1000bb.jpg", result.artworkUrl)
        assertEquals(245000L, result.durationMs)
        assertEquals("https://audio-ssl.itunes.apple.com/preview.m4a", result.previewUrl)
        assertEquals("Alaakaa Loova", result.foundTitle)
    }

    @Test
    fun `itunes parser survives malformed and hostile payloads`() {
        val hostile = listOf(
            "",
            "   ",
            "<html><body>503 Service Unavailable</body></html>",
            "[]",
            "null",
            "{\"results\":\"not-an-array\"}",
            "{\"results\":[null, 42, \"text\", {\"artistName\":42,\"trackName\":true}]}",
            "{\"results\":[{\"artistName\":\"A R Rahman\",\"trackName\":\"Alaakaa Loova\",\"trackTimeMillis\":\"oops\"}]}",
            "{\"results\": [ truncated",
        )
        hostile.forEach { body ->
            val result = CloudMetadataResolver.parseItunesSearch(body, "Alaakaa Loova", "A R Rahman")
            // No exception; at most the well-formed-but-wrong-type case matches by name.
            if (body.contains("oops")) {
                assertNotNull("string duration should not break parsing", result)
                assertNull(result!!.durationMs)
            } else {
                assertNull("expected null for: $body", result)
            }
        }
    }

    @Test
    fun `itunes parser rejects a different recording version`() {
        val body = """
            {"results":[
              {"artistName":"A R Rahman","trackName":"Alaakaa Loova Unplugged","collectionName":"Live"}
            ]}
        """.trimIndent()
        assertNull(CloudMetadataResolver.parseItunesSearch(body, "Alaakaa Loova", "A R Rahman"))
    }

    @Test
    fun `oversized payload is rejected without parsing`() {
        val huge = "{\"results\":[],\"pad\":\"" + "x".repeat(2_100_000) + "\"}"
        assertNull(CloudMetadataResolver.parseItunesSearch(huge, "Title", "Artist"))
    }

    @Test
    fun `itunes candidate list skips incomplete entries`() {
        val body = """
            {"results":[
              {"artistName":"A R Rahman","trackName":"Alaakaa Loova","collectionName":"Rockstar",
               "artworkUrl100":"https://is1.mzstatic.com/image/100x100bb.jpg","trackTimeMillis":245000},
              {"artistName":"","trackName":"No Artist"},
              {"artistName":"No Title"},
              "garbage"
            ]}
        """.trimIndent()
        val list = CloudMetadataResolver.parseItunesCandidates(body, "Alaakaa Loova", "A R Rahman")
        assertEquals(1, list.size)
        assertEquals("Alaakaa Loova", list.single().foundTitle)
        assertEquals(245000L, list.single().durationMs)
    }

    // ------------------------------------------------------------- Deezer ----

    @Test
    fun `deezer payload reads nested artist and album with cover fallback`() {
        val body = """
            {"data":[
              {"title":"Alaakaa Loova","duration":246,
               "artist":{"name":"A R Rahman"},
               "album":{"title":"Rockstar","cover_xl":"","cover_big":"https://cdn-images.dzcdn.net/big.jpg"},
               "preview":"https://cdns-preview.dzcdn.net/preview.mp3"}
            ]}
        """.trimIndent()

        val result = CloudMetadataResolver.parseDeezerSearch(body, "Alaakaa Loova", "A R Rahman")
        assertNotNull(result)
        assertEquals("Rockstar", result!!.album)
        assertEquals("https://cdn-images.dzcdn.net/big.jpg", result.artworkUrl)
        assertEquals(246000L, result.durationMs)
        assertEquals("https://cdns-preview.dzcdn.net/preview.mp3", result.previewUrl)
    }

    @Test
    fun `deezer parser survives malformed payloads`() {
        val hostile = listOf(
            "",
            "not json",
            "{}",
            "{\"data\":{}}",
            "{\"data\":[null, {\"title\":\"x\"}, {\"title\":\"y\",\"artist\":\"flat\"}]}",
            "{\"data\":[{\"title\":\"Alaakaa Loova\",\"artist\":{\"name\":\"A R Rahman\"},\"album\":42,\"duration\":\"bad\"}]}",
        )
        hostile.forEach { body ->
            val result = CloudMetadataResolver.parseDeezerSearch(body, "Alaakaa Loova", "A R Rahman")
            if (body.contains("\"album\":42")) {
                assertNotNull(result)
                assertNull(result!!.album)
                assertNull(result.durationMs)
            } else {
                assertNull("expected null for: $body", result)
            }
        }
    }

    @Test
    fun `deezer candidate list parses nested objects`() {
        val body = """
            {"data":[
              {"title":"Alaakaa Loova","duration":246,"artist":{"name":"A R Rahman"},
               "album":{"title":"Rockstar","cover_xl":"https://cdn-images.dzcdn.net/xl.jpg"}},
              {"title":"Broken","artist":{}}
            ]}
        """.trimIndent()
        val list = CloudMetadataResolver.parseDeezerCandidates(body, "Alaakaa Loova", "A R Rahman")
        assertEquals(1, list.size)
        assertEquals("https://cdn-images.dzcdn.net/xl.jpg", list.single().artworkUrl)
    }

    // -------------------------------------------------------- MusicBrainz ----

    @Test
    fun `musicbrainz search reads artist credit releases and tags`() {
        val body = """
            {"recordings":[
              {"title":"Alaakaa Loova",
               "artist-credit":[{"name":"A R Rahman"}],
               "releases":[{"title":"Rockstar","date":"2023-10-13"}],
               "tags":[{"name":"soundtrack"}]}
            ]}
        """.trimIndent()
        val result = CloudMetadataResolver.parseMusicBrainzSearch(body, "Alaakaa Loova", "A R Rahman")
        assertNotNull(result)
        assertEquals("A R Rahman", result!!.foundArtist)
        assertEquals("Rockstar", result.album)
        assertEquals("2023", result.year)
        assertEquals("soundtrack", result.genre)
    }

    @Test
    fun `musicbrainz parser skips entries without an artist credit`() {
        val body = """
            {"recordings":[
              {"title":"Alaakaa Loova","artist-credit":[]},
              {"title":"Other","artist-credit":"not-an-array"}
            ]}
        """.trimIndent()
        assertNull(CloudMetadataResolver.parseMusicBrainzSearch(body, "Alaakaa Loova", "A R Rahman"))
    }

    @Test
    fun `musicbrainz mbid parse falls back to Unknown Artist`() {
        val body = """
            {"title":"Alaakaa Loova","releases":[{"title":"Rockstar","date":"2023"}],"tags":[{"name":"pop"}]}
        """.trimIndent()
        val result = CloudMetadataResolver.parseMusicBrainzRecording(body)
        assertNotNull(result)
        assertEquals("Unknown Artist", result!!.foundArtist)
        assertEquals("Rockstar", result.album)
        assertEquals("2023", result.year)
    }

    @Test
    fun `musicbrainz parsers survive malformed payloads`() {
        listOf("", "<html>", "[]", "{\"recordings\":42}", "{\"recordings\":[1,2,3]}").forEach { body ->
            assertNull(CloudMetadataResolver.parseMusicBrainzSearch(body, "Title", "Artist"))
        }
        listOf("", "{}", "{\"title\":{}}", "not json").forEach { body ->
            assertNull(CloudMetadataResolver.parseMusicBrainzRecording(body))
        }
    }

    // --------------------------------------------------- baseCompatible (W9) --

    @Test
    fun `baseCompatible ignores version qualifiers and parenthetical tags`() {
        assertTrue(
            CloudMetadataResolver.baseCompatible(
                "Alaakaa Loova Unplugged (From \"Rockstar\")",
                "Alaakaa Loova (From \"Rockstar\") [Tamil]",
            ),
        )
    }

    @Test
    fun `baseCompatible rejects a single shared word`() {
        // One shared word ("love") is not evidence of the same song.
        assertFalse(CloudMetadataResolver.baseCompatible("Love Story", "Love Me Like You Do"))
    }

    @Test
    fun `baseCompatible accepts two or more shared words`() {
        assertTrue(CloudMetadataResolver.baseCompatible("Kesariya Tera Ishq", "Kesariya Tera"))
        assertFalse(CloudMetadataResolver.baseCompatible("Kesariya Tera", "Kesariya Ishq Hai"))
    }
}
