package com.music.myusiq.domain.usecase

import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.SuggestedMetadataItem
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hardening rules from the Janitor audit: junk values (file extensions,
 * generic track names, URLs and video clutter) never win a field, and
 * candidates from a different recording length or version are never merged.
 */
class JanitorPlannerHardeningTest {

    private fun song() = Song(
        id = 100,
        title = "Old Title",
        artist = "Old Artist",
        album = "Old Album",
        duration = 210_000,
        path = "/storage/emulated/0/Music/a.mp3",
        albumId = 1,
    )

    private fun match(
        title: String = "Alaakaa Loova",
        artist: String = "Sai Abhyankkar & Rokesh",
        album: String = "Alaakaa Loova - Single",
        year: String? = null,
        genre: String? = null,
        art: String? = null,
        confidence: Float = 0.9f,
        durationMs: Long? = 210_000L,
    ) = SuggestedMetadataItem(
        matchId = "m",
        originalSong = song(),
        suggestedTitle = title,
        suggestedArtist = artist,
        suggestedAlbum = album,
        suggestedYear = year,
        suggestedGenre = genre,
        suggestedArtUri = art,
        confidenceScore = confidence,
        durationMs = durationMs,
    )

    @Test
    fun `usable rejects placeholders and filename clutter`() {
        assertNull(MetadataFixPlanner.usable(null))
        assertNull(MetadataFixPlanner.usable("   "))
        assertNull(MetadataFixPlanner.usable("Unknown"))
        assertNull(MetadataFixPlanner.usable("<unknown>"))
        assertNull(MetadataFixPlanner.usable("0"))
        assertNull(MetadataFixPlanner.usable("song.mp3"))
        assertNull(MetadataFixPlanner.usable("Track_01"))
        assertNull(MetadataFixPlanner.usable("Track 01"))
        assertNull(MetadataFixPlanner.usable("audio 7"))
        assertNull(MetadataFixPlanner.usable("Song www.example.com"))
        assertNull(MetadataFixPlanner.usable("Song (Official Video)"))
        assertNull(MetadataFixPlanner.usable("Song [Official Audio]"))
        assertEquals("Alaakaa Loova", MetadataFixPlanner.usable("  Alaakaa Loova "))
    }

    @Test
    fun `messy tag values lose to the online match`() {
        val plan = MetadataFixPlanner.plan(
            TrackFixInput(
                currentTitle = "Old Title",
                currentArtist = "Old Artist",
                currentAlbum = "Old Album",
                tagTitle = "track_01.mp3",
                tagArtist = "unknown",
                tagAlbum = "www.example.com",
                onlineTitle = "Real Title",
                onlineArtist = "Real Artist",
                onlineAlbum = "Real Album",
                onlineYear = "2024",
                onlineGenre = "Rock",
            )
        )
        assertEquals("Real Title", plan.title.value)
        assertEquals(MetadataSource.ONLINE, plan.title.source)
        assertEquals("Real Artist", plan.artist.value)
        assertEquals(MetadataSource.ONLINE, plan.artist.source)
        assertEquals("Real Album", plan.album.value)
        assertEquals(MetadataSource.ONLINE, plan.album.source)
        assertTrue(plan.hasChanges)
    }

    @Test
    fun `merge fills blanks from a compatible candidate`() {
        val primary = match(year = null, genre = null, art = null, confidence = 0.90f)
        val extra = match(
            year = "2024",
            genre = "Rock",
            art = "https://is1-ssl.mzstatic.com/cover.jpg",
            confidence = 0.85f,
        )
        val merged = MetadataMatchMerger.merge(primary, extra)
        assertEquals("2024", merged.suggestedYear)
        assertEquals("Rock", merged.suggestedGenre)
        assertEquals("https://is1-ssl.mzstatic.com/cover.jpg", merged.suggestedArtUri)
        // Present fields of the primary are never overwritten.
        assertEquals("Alaakaa Loova", merged.suggestedTitle)
        assertEquals("Alaakaa Loova - Single", merged.suggestedAlbum)
    }

    @Test
    fun `merge never borrows fields across a duration mismatch`() {
        val primary = match(year = null, art = null, confidence = 0.95f, durationMs = 210_000L)
        val short = match(
            year = "2024",
            art = "https://is1-ssl.mzstatic.com/short.jpg",
            confidence = 0.85f,
            durationMs = 73_000L,
        )
        val merged = MetadataMatchMerger.merge(primary, short)
        assertNull(merged.suggestedYear)
        assertNull(merged.suggestedArtUri)
        assertEquals(210_000L, merged.durationMs)

        val best = MetadataMatchMerger.pickBest(listOf(primary, short))!!
        assertEquals(210_000L, best.durationMs)
        assertNull("fields of a different length must not be merged", best.suggestedYear)
        assertNull(best.suggestedArtUri)
    }

    @Test
    fun `merge never borrows fields across a version mismatch`() {
        val plain = match(title = "Alaakaa Loova", album = "Alaakaa Loova - Single", art = null)
        val unplugged = match(
            title = "Alaakaa Loova Unplugged",
            album = "Alaakaa Loova Unplugged - Single",
            art = "https://is1-ssl.mzstatic.com/unplugged.jpg",
        )
        val merged = MetadataMatchMerger.merge(plain, unplugged)
        assertNull(merged.suggestedArtUri)
    }

    @Test
    fun `pickBest ignores a much lower confidence candidate`() {
        val best = match(year = null, art = null, confidence = 0.95f)
        val weak = match(
            year = "2024",
            genre = "Rock",
            art = "https://is1-ssl.mzstatic.com/weak.jpg",
            confidence = 0.70f,
        )
        val picked = MetadataMatchMerger.pickBest(listOf(best, weak))!!
        assertNull("confidence gap above 0.12 must not merge", picked.suggestedYear)
        assertNull(picked.suggestedArtUri)
    }

    @Test
    fun `pickBest merges a close-confidence candidate`() {
        val best = match(year = null, art = null, confidence = 0.92f)
        val close = match(
            year = "2024",
            genre = "Rock",
            art = "https://is1-ssl.mzstatic.com/close.jpg",
            confidence = 0.85f,
        )
        val picked = MetadataMatchMerger.pickBest(listOf(best, close))!!
        assertEquals("2024", picked.suggestedYear)
        assertEquals("https://is1-ssl.mzstatic.com/close.jpg", picked.suggestedArtUri)
    }

    @Test
    fun `verified candidates are not truncated and require a found title`() {
        val search = file(
            "app/src/main/java/com/music/myusiq/domain/usecase/MatchSearchUseCase.kt"
        ).readText()
        assertFalse("the first-8 truncation must be gone", search.contains(".take(8)"))
        assertTrue(search.contains("if (foundTitle.isBlank()) return@forEachIndexed"))
        assertTrue(search.contains("durationMatches(trackDurationMs, candidateMs)"))
        assertTrue(search.contains("if (rescued && !durationMatches(localDuration, candidateDuration)) return@forEachIndexed"))
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File("../$path")
}
