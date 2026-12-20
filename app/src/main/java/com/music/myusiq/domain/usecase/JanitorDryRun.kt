package com.music.myusiq.domain.usecase

import com.music.myusiq.domain.models.JanitorUpdateItem

/** Counts of what a Janitor fix would change. Nothing is written to build it. */
data class JanitorDryRunSummary(
    val tracks: Int = 0,
    val titles: Int = 0,
    val artists: Int = 0,
    val albums: Int = 0,
    val years: Int = 0,
    val genres: Int = 0,
    val covers: Int = 0,
) {
    val totalChanges: Int get() = titles + artists + albums + years + genres + covers
    val isEmpty: Boolean get() = tracks == 0
}

/** Builds the dry-run plan for the ticked tracks from their fix plans. */
object JanitorDryRun {

    fun summarize(items: List<JanitorUpdateItem>): JanitorDryRunSummary {
        var tracks = 0
        var titles = 0
        var artists = 0
        var albums = 0
        var years = 0
        var genres = 0
        var covers = 0
        items.forEach { item ->
            if (!item.isSelected) return@forEach
            val changed = item.fixPlan?.changed ?: return@forEach
            if (changed.isEmpty()) return@forEach
            tracks++
            if (MetadataField.TITLE in changed) titles++
            if (MetadataField.ARTIST in changed) artists++
            if (MetadataField.ALBUM in changed) albums++
            if (MetadataField.YEAR in changed) years++
            if (MetadataField.GENRE in changed) genres++
            if (MetadataField.ARTWORK in changed) covers++
        }
        return JanitorDryRunSummary(tracks, titles, artists, albums, years, genres, covers)
    }
}
