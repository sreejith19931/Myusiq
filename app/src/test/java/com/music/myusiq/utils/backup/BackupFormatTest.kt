package com.music.myusiq.utils.backup

import com.music.myusiq.domain.models.TrackBookmark
import com.music.myusiq.domain.models.TrackRating
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupFormatTest {

    private fun samplePayload() = BackupPayload(
        appVersion = "1.8.2",
        createdAt = 1700000000000L,
        playlists = listOf(
            BackupPlaylist(
                name = "Road trip",
                createdAt = 1600000000000L,
                tracks = listOf(
                    BackupPlaylistTrack("track-c", 0),
                    BackupPlaylistTrack("track-a", 1),
                    BackupPlaylistTrack("track-b", 2),
                ),
            ),
        ),
        tracks = listOf(BackupTrack("track-a", "A", "Artist", isFavorite = true)),
        history = listOf(BackupHistory("track-a", "A", "Artist", 180000, 1690000000000L)),
        overrides = listOf(
            BackupOverride(
                "/m/a.mp3", "A", "Artist", "Album", "1999", "Rock", true,
                albumArtist = "Album Artist",
                extraArtists = "Guest Singer",
                extraGenres = "Jazz; Soul",
                trackNumber = 4,
                discNumber = 2,
                composer = "A Writer",
            ),
        ),
        lyrics = listOf(BackupLyrics("/m/a.mp3", "la la")),
        smartPlaylists = listOf(BackupSmartPlaylist("Rock", "rock", "", 2, 0, 25, "plays", minRating = 4)),
        moodProfiles = listOf(BackupMoodProfile("track-a", 7, 128, "energize", "energize:0.7", "", "", "AUDIO", 0.4, 3, 5L)),
        playlistProfiles = listOf(BackupPlaylistProfile("learned:energize", 7.5, 130.0, "rock:2", "", 2, 5L)),
        prefs = listOf(
            BackupPref("crossfade_enabled", BackupPref.TYPE_BOOLEAN, "true"),
            BackupPref("playback_speed", BackupPref.TYPE_FLOAT, "1.25"),
            BackupPref("peq_bands_json", BackupPref.TYPE_STRING, """[{"f":60,"g":3.0,"q":1.4}]"""),
        ),
        folders = listOf(BackupPref("scannable_folder_uris", BackupPref.TYPE_STRING_SET, "content://a\ncontent://b")),
        eqPrefs = listOf(
            BackupPref("eq_enabled_prof_0", BackupPref.TYPE_BOOLEAN, "true"),
            BackupPref("eq_prof_1_active_preset", BackupPref.TYPE_STRING, "Rock"),
        ),
        ratings = listOf(BackupRating("/m/a.mp3", 5, 99L)),
        bookmarks = listOf(BackupBookmark("/m/a.mp3", 5000, "Chorus", 11L)),
        resumePositions = listOf(BackupResumePosition("/m/a.mp3", 60000)),
    )

    @Test
    fun `encode then decode keeps every field`() {
        val decoded = BackupCodec.decode(BackupCodec.encode(samplePayload()))

        assertEquals(BackupPayload.FORMAT_NAME, decoded.format)
        assertEquals(BackupPayload.FORMAT_VERSION, decoded.formatVersion)
        assertEquals("1.8.2", decoded.appVersion)

        val playlist = decoded.playlists!!.single()
        assertEquals("Road trip", playlist.name)
        assertEquals(listOf("track-c", "track-a", "track-b"), playlist.tracks!!.map { it.trackId })
        assertEquals(listOf(0, 1, 2), playlist.tracks!!.map { it.position })

        val override = decoded.overrides!!.single()
        assertEquals("1999", override.year)
        assertEquals("Rock", override.genre)
        assertTrue(override.hasManualArtwork)
        assertEquals("Album Artist", override.albumArtist)
        assertEquals("Guest Singer", override.extraArtists)
        assertEquals("Jazz; Soul", override.extraGenres)
        assertEquals(4, override.trackNumber)
        assertEquals(2, override.discNumber)
        assertEquals("A Writer", override.composer)

        assertTrue(decoded.tracks!!.single().isFavorite)
        assertEquals(180000L, decoded.history!!.single().durationMs)
        assertEquals("la la", decoded.lyrics!!.single().rawLyrics)
        assertEquals(25, decoded.smartPlaylists!!.single().limitCount)
        assertEquals(4, decoded.smartPlaylists!!.single().minRating)
        assertEquals("/m/a.mp3", decoded.ratings!!.single().path)
        assertEquals(5, decoded.ratings!!.single().rating)
        assertEquals(99L, decoded.ratings!!.single().updatedAt)
        assertEquals("/m/a.mp3", decoded.bookmarks!!.single().path)
        assertEquals(5000L, decoded.bookmarks!!.single().positionMs)
        assertEquals("Chorus", decoded.bookmarks!!.single().label)
        assertEquals(60000L, decoded.resumePositions!!.single().positionMs)
        assertEquals(0.4, decoded.moodProfiles!!.single().listenFeedback, 0.0001)
        assertEquals("learned:energize", decoded.playlistProfiles!!.single().profileKey)
        assertEquals(3, decoded.prefs!!.size)
        assertEquals(
            "content://a\ncontent://b",
            decoded.folders!!.single().value,
        )
        assertEquals(2, decoded.eqPrefs!!.size)
        assertEquals("eq_enabled_prof_0", decoded.eqPrefs!![0].key)
        assertEquals("Rock", decoded.eqPrefs!![1].value)
    }

    @Test
    fun `the format version is three and a version 2 file still restores`() {
        assertEquals(3, BackupPayload.FORMAT_VERSION)
        val old = """
            {
              "format": "myusiq-backup",
              "formatVersion": 2,
              "appVersion": "1.9.6",
              "prefs": [
                { "key": "crossfade_enabled", "type": "boolean", "value": "true" }
              ]
            }
        """.trimIndent()
        val payload = BackupCodec.decode(old)
        assertEquals(2, payload.formatVersion)
        assertNull("an old file has no EQ profile section", payload.eqPrefs)
        assertNull("an old file has no ratings section", payload.ratings)
        assertNull("an old file has no bookmarks section", payload.bookmarks)
        assertNull("an old file has no resume section", payload.resumePositions)
        assertEquals("crossfade_enabled", payload.prefs!!.single().key)
    }

    @Test
    fun `ratings round trip and merge keeps the newer copy`() {
        val decoded = BackupCodec.decode(BackupCodec.encode(samplePayload()))
        val mapped = BackupMapper.rating(decoded.ratings!!.single())!!
        assertEquals("/m/a.mp3", mapped.path)
        assertEquals(5, mapped.rating)
        assertEquals(99L, mapped.updatedAt)

        assertNull(BackupMapper.rating(BackupRating(path = "  ", rating = 4)))
        assertNull(BackupMapper.rating(BackupRating(path = "/m/b.mp3", rating = 0)))
        assertEquals(5, BackupMapper.rating(BackupRating("/m/c.mp3", 9, 1))!!.rating)

        val existing = listOf(TrackRating("/m/a.mp3", 2, 50L), TrackRating("/m/b.mp3", 3, 200L))
        val incoming = listOf(
            TrackRating("/m/a.mp3", 4, 60L),
            TrackRating("/m/b.mp3", 5, 100L),
            TrackRating("/m/c.mp3", 1, 1L),
        )
        val writes = BackupMapper.newerRatings(existing, incoming)
        assertEquals(listOf("/m/a.mp3", "/m/c.mp3"), writes.map { it.path })
        assertEquals(4, writes.first().rating)
    }

    @Test
    fun `old backup smart playlists without minRating restore as any rating`() {
        val old = """
            {
              "format": "myusiq-backup",
              "formatVersion": 2,
              "appVersion": "1.9.6",
              "smartPlaylists": [ { "name": "Old", "sortMode": "plays" } ]
            }
        """.trimIndent()
        val payload = BackupCodec.decode(old)
        assertNull(payload.ratings)
        val rules = BackupMapper.smartPlaylist(payload.smartPlaylists!!.single())!!
        assertEquals(0, rules.minRating)
        assertEquals("plays", rules.sortMode)
    }

    @Test
    fun `the hardware EQ file goes in the payload and comes back`() {
        val decoded = BackupCodec.decode(BackupCodec.encode(samplePayload()))
        val eq = decoded.eqPrefs!!
        assertEquals(BackupPref.TYPE_BOOLEAN, eq[0].type)
        assertEquals("true", eq[0].value)
        assertEquals("eq_prof_1_active_preset", eq[1].key)
    }

    @Test
    fun `bookmarks and resume positions round trip and merge without duplicates`() {
        val decoded = BackupCodec.decode(BackupCodec.encode(samplePayload()))
        val bookmark = decoded.bookmarks!!.single()
        assertEquals("/m/a.mp3", bookmark.path)
        assertEquals(5000L, bookmark.positionMs)
        assertEquals("Chorus", bookmark.label)
        assertEquals(60000L, decoded.resumePositions!!.single().positionMs)

        val mapped = BackupMapper.bookmark(BackupBookmark(" /M/A.mp3 ", 5000, "  Chorus  ", 1))!!
        assertEquals("/m/a.mp3", mapped.path)
        assertEquals("Chorus", mapped.label)
        assertNull(BackupMapper.bookmark(BackupBookmark("", 5000)))
        assertNull(BackupMapper.bookmark(BackupBookmark("/m/a.mp3", 0)))
        assertEquals(80, BackupMapper.bookmark(BackupBookmark("/m/a.mp3", 10, "x".repeat(200)))!!.label.length)

        val existing = listOf(TrackBookmark(id = 1, path = "/m/a.mp3", positionMs = 5000))
        val incoming = listOf(
            TrackBookmark(path = "/m/a.mp3", positionMs = 5000),
            TrackBookmark(path = "/m/a.mp3", positionMs = 9000),
        )
        assertEquals(listOf(9000L), BackupMapper.newBookmarks(existing, incoming).map { it.positionMs })

        assertEquals("/m/b.mp3" to 100L, BackupMapper.resumePosition(BackupResumePosition("/m/b.mp3", 100)))
        assertNull(BackupMapper.resumePosition(BackupResumePosition(" ", 100)))
        assertNull(BackupMapper.resumePosition(BackupResumePosition("/m/b.mp3", 0)))
    }

    @Test
    fun `old overrides without rich tag fields restore with empty defaults`() {
        val old = BackupCodec.decode(
            """{"format":"myusiq-backup","formatVersion":2,"overrides":[{"path":"/m/a.mp3","title":"A"}]}""",
        )
        val mapped = BackupMapper.override(old.overrides!!.single())!!
        assertEquals("/m/a.mp3", mapped.path)
        assertEquals("", mapped.albumArtist)
        assertEquals("", mapped.extraArtists)
        assertEquals("", mapped.extraGenres)
        assertEquals(0, mapped.trackNumber)
        assertEquals(0, mapped.discNumber)
        assertEquals("", mapped.composer)

        val roundTrip = BackupMapper.override(BackupMapper.override(
            com.music.myusiq.domain.models.SongOverride(
                path = "/m/a.mp3", title = "A", artist = "X", album = "L",
                albumArtist = "AA", extraArtists = "G", extraGenres = "J",
                trackNumber = 3, discNumber = 1, composer = "C",
            ),
        )!!)!!
        assertEquals("AA", roundTrip.albumArtist)
        assertEquals("G", roundTrip.extraArtists)
        assertEquals("J", roundTrip.extraGenres)
        assertEquals(3, roundTrip.trackNumber)
        assertEquals(1, roundTrip.discNumber)
        assertEquals("C", roundTrip.composer)
    }

    @Test
    fun `a backup written by version 1_8_2 still restores`() {
        val legacy = """
            {
              "playlists": [
                { "id": 1, "name": "Old mix", "tracks": ["a", "b", "c"] }
              ],
              "library_tracks": [
                { "id": "a", "title": "A", "artist": "X", "isFavorite": true }
              ],
              "history": [
                { "songId": "a", "title": "A", "artist": "X", "durationMs": 1000, "timestamp": 5 }
              ],
              "overrides": [
                { "path": "/m/a.mp3", "title": "A", "artist": "X", "album": "L" }
              ]
            }
        """.trimIndent()

        val payload = BackupCodec.decode(legacy)

        assertEquals(BackupPayload.LEGACY_FORMAT_VERSION, payload.formatVersion)
        assertEquals(listOf("a", "b", "c"), payload.playlists!!.single().tracks!!.map { it.trackId })
        assertEquals(listOf(0, 1, 2), payload.playlists!!.single().tracks!!.map { it.position })
        assertTrue(payload.tracks!!.single().isFavorite)
        // Absent fields stay null; the mapper turns null into an empty string.
        assertNull(payload.overrides!!.single().year)
        assertEquals("", BackupMapper.override(payload.overrides!!.single())!!.year)
    }

    @Test
    fun `a file that is not a backup is rejected`() {
        assertNotBackup("hello world")
        assertNotBackup("{\"something\": 1}")
        assertNotBackup("{\"format\": \"other-app\", \"playlists\": []}")
    }

    @Test
    fun `a backup from a newer version is refused`() {
        val newer = BackupCodec.encode(samplePayload())
            .replace("\"formatVersion\": ${BackupPayload.FORMAT_VERSION}", "\"formatVersion\": 99")
        assertNotBackup(newer)
        // The current version still reads.
        assertEquals(BackupPayload.FORMAT_VERSION, BackupCodec.decode(BackupCodec.encode(samplePayload())).formatVersion)
    }

    private fun assertNotBackup(text: String) {
        try {
            BackupCodec.decode(text)
            fail("expected NotABackupException for: $text")
        } catch (expected: NotABackupException) {
            // pass
        }
    }

    @Test
    fun `encrypted backup needs the right password`() {
        val plain = BackupCodec.encode(samplePayload()).toByteArray()
        val encrypted = BackupCrypto.encrypt(plain, "hunter2")

        assertTrue(BackupCrypto.isEncrypted(encrypted))
        assertFalse(BackupCrypto.isEncrypted(plain))

        val opened = String(BackupCrypto.decrypt(encrypted, "hunter2"), Charsets.UTF_8)
        assertEquals(BackupPayload.FORMAT_NAME, BackupCodec.decode(opened).format)

        try {
            BackupCrypto.decrypt(encrypted, "wrong")
            fail("expected WrongPasswordException")
        } catch (expected: WrongPasswordException) {
            // pass
        }
    }

    @Test
    fun `mapper drops rows that cannot be restored and keeps the rest`() {
        assertNull(BackupMapper.track(BackupTrack(id = null)))
        assertNull(BackupMapper.override(BackupOverride(path = null)))
        assertNull(BackupMapper.smartPlaylist(BackupSmartPlaylist(name = "  ")))

        val entity = BackupMapper.override(
            BackupOverride("/m/a.mp3", "A", "X", "L", year = "2001", genre = "Jazz", hasManualArtwork = true),
        )!!
        assertEquals("2001", entity.year)
        assertEquals("Jazz", entity.genre)
        assertTrue(entity.hasManualArtwork)
    }
}
