package com.music.myusiq.domain.usecase

import com.music.myusiq.domain.models.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F4: built-in smart collections and local rating rules. */
class SmartCollectionPresetsTest {

    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000L

    private fun song(
        id: Long,
        title: String,
        artist: String,
        path: String,
        dateAdded: Long = (now - 2 * day) / 1000L,
    ) = Song(
        id = id,
        title = title,
        artist = artist,
        path = path,
        duration = 200_000,
        albumId = 1L,
        album = "Album",
        genre = "Pop",
        year = "2020",
        dateAdded = dateAdded,
        size = 4_000_000,
    )

    private val library = listOf(
        song(1, "New Pop", "Alpha", "/storage/emulated/0/Music/new.mp3"),
        song(2, "Old Lossless", "Beta", "/storage/emulated/0/Music/old.flac", dateAdded = (now - 400 * day) / 1000L),
        song(3, "Quiet", "Alpha", "/storage/emulated/0/Music/quiet.ogg", dateAdded = (now - 200 * day) / 1000L),
        song(4, "Loved", "Gamma", "/storage/emulated/0/Music/loved.wav", dateAdded = (now - 100 * day) / 1000L),
    )

    private val playCounts = mapOf("1" to 5, "2" to 3, "3" to 1)
    private val lastPlayed = mapOf(
        "1" to now - day,
        "2" to now - 200 * day,
        "3" to now - 10 * day,
        "4" to 0L,
    )
    private val ratings = mapOf(
        "/storage/emulated/0/music/loved.wav" to 5,
        "/storage/emulated/0/music/new.mp3" to 4,
    )

    @Test
    fun `never played finds tracks with no plays`() {
        val result = SmartCollectionPresets.evaluate(
            CollectionPreset.NEVER_PLAYED, library, playCounts, lastPlayed, ratings, now,
        )
        assertEquals(listOf(4L), result.map { it.id })
    }

    @Test
    fun `unplayed six months keeps old plays and drops recent and never played`() {
        val result = SmartCollectionPresets.evaluate(
            CollectionPreset.UNPLAYED_SIX_MONTHS, library, playCounts, lastPlayed, ratings, now,
        )
        assertEquals(listOf(2L), result.map { it.id })
    }

    @Test
    fun `recently added uses seconds or milliseconds for dateAdded`() {
        val result = SmartCollectionPresets.evaluate(
            CollectionPreset.RECENTLY_ADDED, library, playCounts, lastPlayed, ratings, now,
        )
        assertEquals(listOf(1L), result.map { it.id })
        // Milliseconds work too.
        val millisSong = song(9, "Millis", "Alpha", "/music/x.mp3", dateAdded = now - day)
        val result2 = SmartCollectionPresets.evaluate(
            CollectionPreset.RECENTLY_ADDED, listOf(millisSong), emptyMap(), emptyMap(), emptyMap(), now,
        )
        assertEquals(listOf(9L), result2.map { it.id })
    }

    @Test
    fun `lossless only matches lossless extensions case-insensitively`() {
        val result = SmartCollectionPresets.evaluate(
            CollectionPreset.LOSSLESS_ONLY, library, playCounts, lastPlayed, ratings, now,
        )
        assertEquals(setOf(2L, 4L), result.map { it.id }.toSet())
        assertTrue(SmartCollectionPresets.isLossless("/music/a.FLAC"))
        assertTrue(SmartCollectionPresets.isLossless("/music/a.wav"))
        assertFalse(SmartCollectionPresets.isLossless("/music/a.mp3"))
        assertFalse(SmartCollectionPresets.isLossless(""))
    }

    @Test
    fun `favourite artists ranks by plays then falls back to track count`() {
        val result = SmartCollectionPresets.evaluate(
            CollectionPreset.FAVOURITE_ARTISTS, library, playCounts, lastPlayed, ratings, now,
        )
        // Alpha has 6 plays, Beta 3; Gamma 0. Top two are Alpha and Beta.
        assertEquals(setOf(1L, 2L, 3L), result.map { it.id }.toSet())
        val noHistory = SmartCollectionPresets.evaluate(
            CollectionPreset.FAVOURITE_ARTISTS, library, emptyMap(), emptyMap(), emptyMap(), now,
        )
        assertTrue(noHistory.isNotEmpty())
    }

    @Test
    fun `top rated returns only tracks at the threshold sorted by stars`() {
        val result = SmartCollectionPresets.evaluate(
            CollectionPreset.TOP_RATED, library, playCounts, lastPlayed, ratings, now,
        )
        assertEquals(listOf(4L, 1L), result.map { it.id })
    }

    @Test
    fun `preset keys round trip`() {
        for (preset in CollectionPreset.entries) {
            assertEquals(preset, CollectionPreset.fromKey(preset.key))
        }
        assertEquals(null, CollectionPreset.fromKey("nope"))
        assertEquals(null, CollectionPreset.fromKey(null))
    }
}
