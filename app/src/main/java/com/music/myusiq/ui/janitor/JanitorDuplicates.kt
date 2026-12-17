package com.music.myusiq.ui.janitor

import com.music.myusiq.domain.models.Song
import kotlin.math.abs

/**
 * Finds duplicate groups inside the songs the Janitor is allowed to touch.
 * Keeping this pure lets the folder scope be checked without the screen.
 */
object JanitorDuplicates {

    fun findGroups(songs: List<Song>, qualityScore: (Song) -> Long): List<List<Song>> {
        val pathGroups = songs.groupBy { normalizePath(it.path) }
            .values
            .filter { it.size > 1 }
            .map { group -> group.sortedByDescending { qualityScore(it) } }

        val titleGroups = songs.groupBy { "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}" }
            .values
            .filter { it.size > 1 }
            .map { group ->
                group.filter { s1 ->
                    group.any { s2 -> s1 != s2 && abs(s1.duration - s2.duration) < 2000 }
                }
            }
            .filter { it.size > 1 }
            .map { group -> group.sortedByDescending { qualityScore(it) } }

        return (pathGroups + titleGroups).distinctBy { group -> group.map { it.id }.sorted() }
    }

    /** Case-insensitive path key without touching Android storage APIs. */
    private fun normalizePath(path: String): String =
        path.trim()
            .replace('\\', '/')
            .replace(Regex("/+"), "/")
            .trimEnd('/')
            .lowercase()
}
