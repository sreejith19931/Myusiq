package com.music.myusiq.utils.backup

import com.music.myusiq.utils.BackupManager
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the backup fixes:
 *  - R2: a playlist-only track restores its library_tracks row,
 *  - R3: favourites, history and mood profiles follow the file path to the
 *        new phone's ids instead of keeping the old phone's ids,
 *  - R4: legacy scrobble secrets never leave in an export and cannot come
 *        back through an old backup,
 *  - R25/I10: resolved and skipped track counts are reported,
 *  - I2: encrypted export/restore round trip is wired through.
 */
class BackupRestoreFixesTest {

    private val normalize: (String) -> String = { raw ->
        raw.trim().replace("//", "/").removeSuffix("/")
    }

    private val idsByPath = mapOf(
        "music/album/song.mp3" to "41",
        "/storage/emulated/0/music/one.flac" to "7",
    )

    // ------------------------------------------------------------ R4 / I2

    @Test
    fun `export allowlist drops every legacy scrobble key and secret value`() {
        val prefs = listOf(
            BackupPref("crossfade_enabled", BackupPref.TYPE_BOOLEAN, "true"),
            BackupPref("peq_bands_json", BackupPref.TYPE_STRING, "[]"),
            BackupPref("scrobble_lb_token", BackupPref.TYPE_STRING, "lb-token-value"),
            BackupPref("scrobble_lf_api_key", BackupPref.TYPE_STRING, "lf-api-key-value"),
            BackupPref("scrobble_lf_secret", BackupPref.TYPE_STRING, "lf-secret-value"),
            BackupPref("scrobble_lf_session_key", BackupPref.TYPE_STRING, "lf-session-value"),
            BackupPref("scrobble_lf_pending_token", BackupPref.TYPE_STRING, "pending-token-value"),
            BackupPref("some_future_token", BackupPref.TYPE_STRING, "future-secret-value"),
            BackupPref("not_in_allowlist", BackupPref.TYPE_STRING, "other-value"),
        )

        val exported = BackupPrefPolicy.exportable(prefs)
        assertEquals(listOf("crossfade_enabled", "peq_bands_json"), exported.map { it.key })

        val json = BackupCodec.encode(BackupPayload(prefs = exported))
        assertFalse(json.contains("lb-token-value"))
        assertFalse(json.contains("lf-secret-value"))
        assertFalse(json.contains("scrobble_"))
    }

    @Test
    fun `an old backup cannot re-inject scrobble secrets into app_prefs`() {
        val entries = listOf(
            BackupPref("crossfade_enabled", BackupPref.TYPE_BOOLEAN, "true"),
            BackupPref("scrobble_lb_token", BackupPref.TYPE_STRING, "lb-secret"),
            BackupPref("scrobble_lf_session_key", BackupPref.TYPE_STRING, "session"),
            BackupPref("unknown_key", BackupPref.TYPE_STRING, "x"),
        )
        assertEquals(listOf("crossfade_enabled"), BackupPrefPolicy.restoreable(entries).map { it.key })
    }

    @Test
    fun `every audio key the service reads is allowed in a backup`() {
        val audioKeys = listOf(
            "crossfade_enabled",
            "crossfade_duration",
            "audio_fade_in",
            "replaygain_enabled",
            "auto_dj_enabled",
            "filter_short_audio",
            "playback_speed",
            "bluetooth_resume_on_connect",
            "bluetooth_stop_on_unplug",
            "audio_ducking",
            "shake_to_shuffle",
            "show_audio_quality_badge",
        )
        audioKeys.forEach { key ->
            assertTrue("$key must be allowed", BackupPrefPolicy.allowsAppPref(key))
        }
    }

    @Test
    fun `an encrypted backup opens only with its password`() {
        val json = BackupCodec.encode(BackupPayload(appVersion = "1.9.1"))
        val encrypted = BackupCrypto.encrypt(json.toByteArray(Charsets.UTF_8), "hunter2")
        assertTrue(BackupCrypto.isEncrypted(encrypted))
        assertNull(BackupManager.readText(encrypted, null))
        assertEquals(json, BackupManager.readText(encrypted, "hunter2"))
    }

    // ------------------------------------------------------ payload format

    @Test
    fun `payload round trip keeps path title and artist on every row`() {
        val payload = BackupPayload(
            playlists = listOf(
                BackupPlaylist(
                    name = "Mix",
                    tracks = listOf(
                        BackupPlaylistTrack(
                            trackId = "9",
                            position = 0,
                            path = "/music/a.mp3",
                            title = "A",
                            artist = "X",
                        )
                    ),
                )
            ),
            tracks = listOf(BackupTrack("9", "A", "X", isFavorite = true, path = "/music/a.mp3")),
            history = listOf(BackupHistory("9", "A", "X", 1000, 5, path = "/music/a.mp3")),
            moodProfiles = listOf(BackupMoodProfile("9", path = "/music/a.mp3")),
        )

        val decoded = BackupCodec.decode(BackupCodec.encode(payload))
        val track = decoded.playlists!!.single().tracks!!.single()
        assertEquals("/music/a.mp3", track.path)
        assertEquals("A", track.title)
        assertEquals("X", track.artist)
        assertEquals("/music/a.mp3", decoded.tracks!!.single().path)
        assertEquals("/music/a.mp3", decoded.history!!.single().path)
        assertEquals("/music/a.mp3", decoded.moodProfiles!!.single().path)
    }

    @Test
    fun `an old backup without paths still restores by its stored ids`() {
        val (tracks, counts) = BackupRestorePlanner.resolveFavorites(
            listOf(BackupTrack(id = "77", title = "Old", artist = "Phone", isFavorite = true)),
            idsByPath,
            normalize,
        )
        assertEquals("77", tracks.single().id)
        assertTrue(tracks.single().isFavorite)
        assertEquals(BackupRestorePlanner.Counts(resolved = 1, skipped = 0), counts)
    }

    // -------------------------------------------------- R3 id resolution

    @Test
    fun `a favourite follows its path to the new phone id`() {
        val (tracks, counts) = BackupRestorePlanner.resolveFavorites(
            listOf(BackupTrack(id = "999", title = "Song", artist = "Artist", isFavorite = true, path = "Music/Album/song.mp3")),
            idsByPath,
            normalize,
        )
        val track = tracks.single()
        assertEquals("41", track.id)
        assertEquals("Song", track.title)
        assertEquals("Artist", track.artist)
        assertTrue(track.isFavorite)
        assertEquals(BackupRestorePlanner.Counts(resolved = 1, skipped = 0), counts)
    }

    @Test
    fun `a path in the scanned library gets the scanner path hash`() {
        val path = "/storage/emulated/0/Other/a.mp3"
        val resolved = BackupRestorePlanner.resolveId(
            path, "999", idsByPath, normalize, setOf(normalize(path).lowercase()),
        )
        assertEquals(abs(normalize(path).hashCode().toLong()).toString(), resolved)
    }

    @Test
    fun `a path missing from the library is not turned into a ghost row`() {
        val path = "/storage/emulated/0/Gone/a.mp3"
        assertNull(BackupRestorePlanner.resolveId(path, "999", idsByPath, normalize))
        assertNull(
            BackupRestorePlanner.resolveId(
                path, "999", idsByPath, normalize, setOf("music/other/song.mp3"),
            ),
        )
    }

    @Test
    fun `a row with no path and no id is dropped and counted`() {
        val (favorites, favoriteCounts) = BackupRestorePlanner.resolveFavorites(
            listOf(BackupTrack(id = null, isFavorite = true)),
            idsByPath,
            normalize,
        )
        val (history, historyCounts) = BackupRestorePlanner.resolveHistory(
            listOf(BackupHistory(songId = null)),
            idsByPath,
            normalize,
        )
        val (moods, moodCounts) = BackupRestorePlanner.resolveMoodProfiles(
            listOf(BackupMoodProfile(trackId = null)),
            idsByPath,
            normalize,
        )

        assertTrue(favorites.isEmpty())
        assertTrue(history.isEmpty())
        assertTrue(moods.isEmpty())
        assertEquals(1, favoriteCounts.skipped)
        assertEquals(1, historyCounts.skipped)
        assertEquals(1, moodCounts.skipped)
    }

    @Test
    fun `history entries follow the path`() {
        val (rows, counts) = BackupRestorePlanner.resolveHistory(
            listOf(BackupHistory("999", "Song", "Artist", 180000, 1234L, path = "Music/Album/song.mp3")),
            idsByPath,
            normalize,
        )
        assertEquals("41", rows.single().songId)
        assertEquals("Song", rows.single().title)
        assertEquals(1234L, rows.single().timestamp)
        assertEquals(BackupRestorePlanner.Counts(1, 0), counts)
    }

    @Test
    fun `mood profiles follow the path`() {
        val (rows, counts) = BackupRestorePlanner.resolveMoodProfiles(
            listOf(BackupMoodProfile(trackId = "999", energyScore = 7, bpm = 128, primaryMood = "energize", path = "Music/Album/song.mp3")),
            idsByPath,
            normalize,
        )
        assertEquals("41", rows.single().trackId)
        assertEquals(7, rows.single().energyScore)
        assertEquals("energize", rows.single().primaryMood)
        assertEquals(BackupRestorePlanner.Counts(1, 0), counts)
    }

    // -------------------------------------------------------- R2 playlists

    @Test
    fun `a playlist-only track gets a library row with its path resolved`() {
        val (targets, counts) = BackupRestorePlanner.resolvePlaylistTracks(
            listOf(BackupPlaylistTrack(trackId = "999", position = 3, path = "/storage/emulated/0/music/one.flac")),
            idsByPath,
            normalize,
        )
        val target = targets.single()
        assertEquals("7", target.trackId)
        assertEquals(3, target.position)
        // The title falls back to the file name when an old backup has none.
        assertEquals("one", target.track.title)
        assertEquals("Unknown Artist", target.track.artist)
        assertEquals("7", target.track.id)
        assertEquals(BackupRestorePlanner.Counts(1, 0), counts)
    }

    @Test
    fun `a playlist track keeps its title and artist from the backup`() {
        val (targets, _) = BackupRestorePlanner.resolvePlaylistTracks(
            listOf(BackupPlaylistTrack(trackId = "9", position = 0, path = "Music/Album/song.mp3", title = "Song", artist = "Artist")),
            idsByPath,
            normalize,
        )
        assertEquals("41", targets.single().trackId)
        assertEquals("Song", targets.single().track.title)
        assertEquals("Artist", targets.single().track.artist)
    }

    @Test
    fun `unresolvable playlist tracks are skipped and counted`() {
        val (targets, counts) = BackupRestorePlanner.resolvePlaylistTracks(
            listOf(BackupPlaylistTrack(trackId = null, position = 0, path = null)),
            idsByPath,
            normalize,
        )
        assertTrue(targets.isEmpty())
        assertEquals(BackupRestorePlanner.Counts(resolved = 0, skipped = 1), counts)
    }

    // ------------------------------------------------------ R25 / source

    @Test
    fun `restore source inserts library rows and filters prefs`() {
        val source = file("app/src/main/java/com/music/myusiq/utils/BackupManager.kt").readText()
        assertTrue(source.contains("BackupRestorePlanner.resolvePlaylistTracks"))
        assertTrue(source.contains("insertLibraryTracks(targets.map"))
        assertTrue(source.contains("BackupPrefPolicy.exportable(readPrefs(context, PREFS_APP))"))
        assertTrue(source.contains("BackupPrefPolicy.restoreable(payload.prefs.orEmpty())"))
        assertTrue(source.contains("resolvedTracks = trackCounts.resolved"))
        assertTrue(source.contains("skippedTracks = trackCounts.skipped"))
    }

    @Test
    fun `restore messages show the resolved and skipped track counts`() {
        val messages = file("app/src/main/java/com/music/myusiq/utils/BackupMessages.kt").readText()
        assertTrue(messages.contains("restore_tracks_summary"))
        val strings = file("app/src/main/res/values/strings_backup.xml").readText()
        assertTrue(strings.contains("name=\"restore_tracks_summary\""))
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File("../$path")
}
