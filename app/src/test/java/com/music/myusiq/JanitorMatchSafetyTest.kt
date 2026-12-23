package com.music.myusiq

import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.SuggestedMetadataItem
import com.music.myusiq.domain.usecase.MatchSearchUseCase
import com.music.myusiq.domain.usecase.MetadataMatchMerger
import com.music.myusiq.utils.CloudMetadataResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Janitor must not treat a different recording version or length as the
 * same track. These are the Alaakaa Loova cases: an "Unplugged"-titled file
 * holding the 3:30 original audio, and a plain-titled 2:56 file holding
 * another song; neither may be auto-fixed with a mismatched release.
 */
class JanitorMatchSafetyTest {

    private fun song(
        title: String = "Alaakaa Loova Unplugged (From \"OM Chapter 1: Udhiram\") [Tamil]",
        artist: String = "Sai Abhyankkar & Rokesh",
        album: String = "Alaakaa Loova Unplugged (From \"OM Chapter 1: Udhiram\") [Tamil] - Single",
        durationMs: Int = 210_260,
    ) = Song(
        id = 7858,
        title = title,
        artist = artist,
        album = album,
        duration = durationMs,
        path = "/storage/emulated/0/Music/track.mp3",
        albumId = 1,
    )

    private fun match(
        title: String = "Alaakaa Loova (From \"OM Chapter 1: Udhiram\") [Tamil]",
        artist: String = "Sai Abhyankkar & Rokesh",
        album: String = "Alaakaa Loova (From \"OM Chapter 1: Udhiram\") [Tamil] - Single",
        confidence: Float = 0.95f,
        durationMs: Long? = 210_197L,
        art: String? = "https://example.test/cover.jpg",
    ) = SuggestedMetadataItem(
        matchId = "m",
        originalSong = song(),
        suggestedTitle = title,
        suggestedArtist = artist,
        suggestedAlbum = album,
        suggestedYear = "2026",
        suggestedGenre = null,
        suggestedArtUri = art,
        confidenceScore = confidence,
        durationMs = durationMs,
    )

    @Test
    fun `unplugged and plain titles are not accepted as the same match`() {
        assertFalse(
            CloudMetadataResolver.isAcceptableMatch(
                cleanTitle = "Alaakaa Loova Unplugged",
                cleanArtist = "Sai Abhyankkar & Rokesh",
                candidateTitle = "Alaakaa Loova",
                candidateArtist = "Sai Abhyankkar & Rokesh",
            )
        )
        assertTrue(
            CloudMetadataResolver.isAcceptableMatch(
                cleanTitle = "Alaakaa Loova",
                cleanArtist = "Sai Abhyankkar & Rokesh",
                candidateTitle = "Alaakaa Loova (From \"OM Chapter 1\") [Tamil]",
                candidateArtist = "Sai Abhyankkar & Rokesh",
            )
        )
    }

    @Test
    fun `version qualifiers suppress substring similarity`() {
        val crossVersion = CloudMetadataResolver.calculateTokenSimilarity(
            "Alaakaa Loova Unplugged",
            "Alaakaa Loova",
        )
        val sameVersion = CloudMetadataResolver.calculateTokenSimilarity(
            "Alaakaa Loova (From \"OM Chapter 1\")",
            "Alaakaa Loova",
        )
        assertTrue("cross-version must stay below the old 0.8 substring score", crossVersion < 0.8)
        assertEquals(0.8, sameVersion, 0.0001)
    }

    @Test
    fun `version mismatch in album rejects the candidate`() {
        assertFalse(
            CloudMetadataResolver.isAcceptableMatch(
                cleanTitle = "Alaakaa Loova",
                cleanArtist = "Sai Abhyankkar & Rokesh",
                candidateTitle = "Alaakaa Loova",
                candidateArtist = "Sai Abhyankkar & Rokesh",
                cleanAlbum = "Alaakaa Loova - Single",
                candidateAlbum = "Alaakaa Loova Unplugged - Single",
            )
        )
    }

    @Test
    fun `duration gate rejects a 1 minute unplugged release against the 3 and a half minute file`() {
        assertFalse(MatchSearchUseCase.durationMatches(210_260L, 73_669L))
        assertFalse(MatchSearchUseCase.durationMatches(210_260L, 176_220L))
        assertFalse(MatchSearchUseCase.durationMatches(210_260L, null))
        assertTrue(MatchSearchUseCase.durationMatches(210_260L, 210_197L))
    }

    @Test
    fun `auto fix requires complete high confidence matching duration and same version`() {
        val local = song(
            title = "Alaakaa Loova (From \"OM Chapter 1: Udhiram\") [Tamil]",
            album = "Alaakaa Loova (From \"OM Chapter 1: Udhiram\") [Tamil] - Single",
        )
        assertTrue(MatchSearchUseCase.canAutoFix(local, match()))

        assertFalse("low confidence", MatchSearchUseCase.canAutoFix(local, match(confidence = 0.80f)))
        assertFalse("missing duration", MatchSearchUseCase.canAutoFix(local, match(durationMs = null)))
        assertFalse("wrong duration", MatchSearchUseCase.canAutoFix(local, match(durationMs = 73_669L)))
        assertFalse("incomplete", MatchSearchUseCase.canAutoFix(local, match(album = "")))
        assertFalse(
            "different recording version",
            MatchSearchUseCase.canAutoFix(local, match(title = "Alaakaa Loova Unplugged")),
        )
    }

    @Test
    fun `candidates from different versions or albums are never merged`() {
        val unplugged = match(
            title = "Alaakaa Loova Unplugged",
            album = "Alaakaa Loova Unplugged - Single",
            art = "https://example.test/unplugged.jpg",
            confidence = 0.90f,
        )
        val plain = match(
            title = "Alaakaa Loova",
            album = "Alaakaa Loova - Single",
            art = "https://example.test/original.jpg",
            confidence = 0.88f,
        )
        assertFalse(MetadataMatchMerger.sameSong(unplugged, plain))

        val best = MetadataMatchMerger.pickBest(listOf(unplugged, plain))!!
        assertEquals("Alaakaa Loova Unplugged", best.suggestedTitle)
        assertEquals("https://example.test/unplugged.jpg", best.suggestedArtUri)
    }
}
