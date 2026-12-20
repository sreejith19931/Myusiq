package com.music.myusiq.domain.usecase

import com.music.myusiq.domain.models.JanitorItemType
import com.music.myusiq.domain.models.JanitorUpdateItem
import com.music.myusiq.domain.models.PendingTrackEdit
import com.music.myusiq.domain.models.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Janitor dry-run plan counts what would change and writes nothing. */
class JanitorDryRunTest {

    private fun item(id: Long, selected: Boolean, changed: List<MetadataField>): JanitorUpdateItem {
        val plan = MetadataFixPlan(
            title = FieldValue("T", MetadataSource.FILE_TAG),
            artist = FieldValue("A", MetadataSource.FILE_TAG),
            album = FieldValue("B", MetadataSource.FILE_TAG),
            year = FieldValue("2020", MetadataSource.FILE_TAG),
            genre = FieldValue("Rock", MetadataSource.FILE_TAG),
            artwork = FieldValue("artwork", MetadataSource.ONLINE),
            changed = changed,
            missing = emptyList(),
        )
        val song = Song(
            id = id,
            title = "Old",
            artist = "",
            album = "",
            path = "/music/$id.mp3",
            duration = 1000,
            albumId = 1,
        )
        return JanitorUpdateItem(
            songId = id.toString(),
            song = song,
            currentArtworkUri = null,
            itemType = JanitorItemType.SUGGESTION,
            rawMetadata = emptyMap(),
            proposedEdit = PendingTrackEdit(songId = id, title = "T", artist = "A", album = "B", year = "2020", genre = "Rock", artworkUri = null, path = "/music/$id.mp3"),
            isSelected = selected,
            suggestedMatches = emptyList(),
            fixPlan = plan,
            genreGuessed = false,
            hasArtwork = false,
        )
    }

    @Test
    fun `the summary counts only ticked tracks and their changed fields`() {
        val items = listOf(
            item(1, selected = true, changed = listOf(MetadataField.TITLE, MetadataField.ARTWORK)),
            item(2, selected = true, changed = listOf(MetadataField.GENRE)),
            item(3, selected = false, changed = listOf(MetadataField.TITLE)),
            item(4, selected = true, changed = emptyList()),
        )
        val summary = JanitorDryRun.summarize(items)
        assertEquals(2, summary.tracks)
        assertEquals(1, summary.titles)
        assertEquals(0, summary.artists)
        assertEquals(1, summary.genres)
        assertEquals(1, summary.covers)
        assertEquals(3, summary.totalChanges)
    }

    @Test
    fun `an empty plan is reported as empty`() {
        assertTrue(JanitorDryRun.summarize(emptyList()).isEmpty)
        assertTrue(JanitorDryRun.summarize(listOf(item(1, false, listOf(MetadataField.TITLE)))).isEmpty)
    }
}
