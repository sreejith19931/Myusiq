package com.music.myusiq.domain.usecase

import com.music.myusiq.domain.models.PendingTrackEdit
import com.music.myusiq.domain.models.Song
import com.music.myusiq.utils.GenreNormalizer
import com.music.myusiq.utils.YearParser

/** One field the Janitor can fill. */
enum class MetadataField {
    TITLE,
    ARTIST,
    ALBUM,
    YEAR,
    GENRE,
    ARTWORK,
}

/** Where a field value came from, in the order the fix trusts them. */
enum class MetadataSource {
    FILE_TAG,
    FILE_NAME,
    FOLDER_NAME,
    ONLINE,
    NONE,
}

/** A chosen value and its source. [value] is null when no source had one. */
data class FieldValue(val value: String?, val source: MetadataSource) {
    val present: Boolean get() = !value.isNullOrBlank()
}

/**
 * Everything the fix may read for one track. The planner never invents a value:
 * a field is filled only from one of these inputs.
 */
data class TrackFixInput(
    val currentTitle: String,
    val currentArtist: String,
    val currentAlbum: String,
    val currentYear: String? = null,
    val currentGenre: String? = null,
    val tagTitle: String? = null,
    val tagArtist: String? = null,
    val tagAlbum: String? = null,
    val tagYear: String? = null,
    val tagGenre: String? = null,
    val fileNameTitle: String? = null,
    val fileNameArtist: String? = null,
    val folderAlbum: String? = null,
    val folderYear: String? = null,
    val onlineTitle: String? = null,
    val onlineArtist: String? = null,
    val onlineAlbum: String? = null,
    val onlineYear: String? = null,
    val onlineGenre: String? = null,
    val hasArtwork: Boolean = false,
    val onlineArtwork: Boolean = false,
    /**
     * Trust the online match ahead of existing tags/file names. Used only when
     * the audio itself identified the candidate, so the old tags are known to
     * be wrong (for example a different song's title/artist).
     */
    val preferOnline: Boolean = false,
)

/**
 * The result of one fix pass: the value for every field, which fields change
 * and which fields no source could fill.
 */
data class MetadataFixPlan(
    val title: FieldValue,
    val artist: FieldValue,
    val album: FieldValue,
    val year: FieldValue,
    val genre: FieldValue,
    val artwork: FieldValue,
    val changed: List<MetadataField>,
    val missing: List<MetadataField>,
) {
    val hasChanges: Boolean get() = changed.isNotEmpty()

    fun valueOf(field: MetadataField): String? = when (field) {
        MetadataField.TITLE -> title.value
        MetadataField.ARTIST -> artist.value
        MetadataField.ALBUM -> album.value
        MetadataField.YEAR -> year.value
        MetadataField.GENRE -> genre.value
        MetadataField.ARTWORK -> artwork.value
    }

    fun sourceOf(field: MetadataField): MetadataSource = when (field) {
        MetadataField.TITLE -> title.source
        MetadataField.ARTIST -> artist.source
        MetadataField.ALBUM -> album.source
        MetadataField.YEAR -> year.source
        MetadataField.GENRE -> genre.source
        MetadataField.ARTWORK -> artwork.source
    }
}

/**
 * Builds one plan per track from the file's own tags, then the file and folder
 * names, then the online match. A value that is blank, "Unknown", "0" or junk
 * counts as no value, so the fix never writes a placeholder into a field.
 */
object MetadataFixPlanner {

    /** Marker value for "a new cover is available". */
    const val ARTWORK_VALUE = "artwork"

    private val PLACEHOLDERS = setOf(
        "", "-", "?", "0", "null", "undefined", "unknown", "unknown artist",
        "unknown album", "unknown title", "<unknown>", "n/a", "na", "none",
    )

    fun plan(input: TrackFixInput): MetadataFixPlan {
        val title = if (input.preferOnline) {
            chooseOnlineFirst(input.onlineTitle, input.tagTitle, input.fileNameTitle, input.currentTitle)
        } else {
            choose(
                usable(input.tagTitle),
                usable(input.fileNameTitle),
                usable(input.onlineTitle),
                usable(input.currentTitle),
            )
        }
        val artist = if (input.preferOnline) {
            chooseOnlineFirst(input.onlineArtist, input.tagArtist, input.fileNameArtist, input.currentArtist)
        } else {
            choose(
                usable(input.tagArtist),
                usable(input.fileNameArtist),
                usable(input.onlineArtist),
                usable(input.currentArtist),
            )
        }
        val album = if (input.preferOnline) {
            chooseOnlineFirst(input.onlineAlbum, input.tagAlbum, input.folderAlbum, input.currentAlbum)
        } else {
            choose(
                usable(input.tagAlbum),
                usable(input.folderAlbum),
                usable(input.onlineAlbum),
                usable(input.currentAlbum),
            )
        }
        val year = if (input.preferOnline) {
            chooseYearOnlineFirst(input.onlineYear, input.tagYear, input.folderYear, input.currentYear)
        } else {
            chooseYear(
                input.tagYear,
                input.folderYear,
                input.onlineYear,
                input.currentYear,
            )
        }
        val genre = if (input.preferOnline) {
            chooseGenreOnlineFirst(input.onlineGenre, input.tagGenre, input.currentGenre)
        } else {
            chooseGenre(
                input.tagGenre,
                input.onlineGenre,
                input.currentGenre,
            )
        }

        val artwork = when {
            input.hasArtwork -> FieldValue(null, MetadataSource.NONE)
            input.onlineArtwork -> FieldValue(ARTWORK_VALUE, MetadataSource.ONLINE)
            else -> FieldValue(null, MetadataSource.NONE)
        }

        val changed = ArrayList<MetadataField>(6)
        if (differs(title.value, input.currentTitle)) changed.add(MetadataField.TITLE)
        if (differs(artist.value, input.currentArtist)) changed.add(MetadataField.ARTIST)
        if (differs(album.value, input.currentAlbum)) changed.add(MetadataField.ALBUM)
        if (differs(year.value, YearParser.parse(input.currentYear)?.toString())) changed.add(MetadataField.YEAR)
        if (differs(genre.value, GenreNormalizer.normalize(input.currentGenre))) changed.add(MetadataField.GENRE)
        if (artwork.present) changed.add(MetadataField.ARTWORK)

        val missing = ArrayList<MetadataField>(6)
        if (!title.present) missing.add(MetadataField.TITLE)
        if (!artist.present) missing.add(MetadataField.ARTIST)
        if (!album.present) missing.add(MetadataField.ALBUM)
        if (!year.present) missing.add(MetadataField.YEAR)
        if (!genre.present) missing.add(MetadataField.GENRE)
        if (!input.hasArtwork && !artwork.present) missing.add(MetadataField.ARTWORK)

        return MetadataFixPlan(title, artist, album, year, genre, artwork, changed, missing)
    }

    /**
     * The plan for an edit the Janitor already prepared. The edit is treated as
     * the online value, so the same rules decide what changes and what is left.
     */
    fun planForEdit(song: Song?, edit: PendingTrackEdit, hasArtwork: Boolean = false): MetadataFixPlan {
        if (song == null) {
            // No current row to compare with: apply the edit as it stands.
            val title = FieldValue(usable(edit.title), MetadataSource.ONLINE)
            val artist = FieldValue(usable(edit.artist), MetadataSource.ONLINE)
            val album = FieldValue(usable(edit.album), MetadataSource.ONLINE)
            val year = FieldValue(YearParser.parse(edit.year)?.toString(), MetadataSource.ONLINE)
            val genre = FieldValue(GenreNormalizer.normalize(edit.genre), MetadataSource.ONLINE)
            val artwork = if (edit.artworkUri != null) {
                FieldValue(ARTWORK_VALUE, MetadataSource.ONLINE)
            } else {
                FieldValue(null, MetadataSource.NONE)
            }
            val changed = ArrayList<MetadataField>()
            if (title.present) changed.add(MetadataField.TITLE)
            if (artist.present) changed.add(MetadataField.ARTIST)
            if (album.present) changed.add(MetadataField.ALBUM)
            if (year.present) changed.add(MetadataField.YEAR)
            if (genre.present) changed.add(MetadataField.GENRE)
            if (artwork.present) changed.add(MetadataField.ARTWORK)
            return MetadataFixPlan(title, artist, album, year, genre, artwork, changed, emptyList())
        }
        return plan(
            TrackFixInput(
                currentTitle = song.title,
                currentArtist = song.artist,
                currentAlbum = song.album,
                currentYear = song.year,
                currentGenre = song.genre,
                onlineTitle = edit.title,
                onlineArtist = edit.artist,
                onlineAlbum = edit.album,
                onlineYear = edit.year,
                onlineGenre = edit.genre,
                hasArtwork = hasArtwork,
                onlineArtwork = edit.artworkUri != null,
            ),
        )
    }

    private val MESSY_GENERIC_TITLE = Regex("(?i)^(track|audio|sound|recording|song)[_\\s\\-]+\\d+$")
    private val MESSY_FILE_EXTENSION = Regex("(?i)\\.(mp3|m4a|flac|wav|aac|ogg|opus|wma)$")
    private val MESSY_URL = Regex("(?i)\\b(www\\.|https?://)?[a-z0-9\\-]+\\.(com|net|org|io|me|co|info|biz)\\b")
    private val MESSY_VIDEO_TAG = Regex(
        "(?i)[(\\[{].*?(official|music\\s+video|official\\s+audio|lyric\\s+video|hd\\s+1080p|4k|visualizer|y2mate|ytmp3).*?[)\\]}]"
    )

    /** A value that carries information, or null. Never "Unknown"/"0"/junk. */
    fun usable(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        if (text.lowercase() in PLACEHOLDERS) return null
        // Filename/generic clutter must not win over a verified online match.
        if (MESSY_FILE_EXTENSION.containsMatchIn(text)) return null
        if (MESSY_GENERIC_TITLE.matches(text)) return null
        if (MESSY_URL.containsMatchIn(text)) return null
        if (MESSY_VIDEO_TAG.containsMatchIn(text)) return null
        return text
    }

    private fun choose(vararg candidates: String?): FieldValue {
        candidates.forEachIndexed { index, candidate ->
            if (candidate != null) {
                return FieldValue(candidate, sourceAt(index))
            }
        }
        return FieldValue(null, MetadataSource.NONE)
    }

    private fun chooseYear(vararg candidates: String?): FieldValue {
        candidates.forEachIndexed { index, candidate ->
            val year = YearParser.parse(candidate)
            if (year != null) return FieldValue(year.toString(), sourceAt(index))
        }
        return FieldValue(null, MetadataSource.NONE)
    }

    private fun chooseGenre(vararg candidates: String?): FieldValue {
        candidates.forEachIndexed { index, candidate ->
            val genre = GenreNormalizer.normalize(candidate)
            if (genre != null) return FieldValue(genre, sourceAt(index))
        }
        return FieldValue(null, MetadataSource.NONE)
    }

    /** Online value wins when usable, otherwise the normal tag/name order. */
    private fun chooseOnlineFirst(online: String?, tag: String?, name: String?, current: String?): FieldValue {
        usable(online)?.let { return FieldValue(it, MetadataSource.ONLINE) }
        return choose(usable(tag), usable(name), usable(current))
    }

    private fun chooseYearOnlineFirst(online: String?, tag: String?, folder: String?, current: String?): FieldValue {
        YearParser.parse(online)?.let { return FieldValue(it.toString(), MetadataSource.ONLINE) }
        return chooseYear(tag, folder, current)
    }

    private fun chooseGenreOnlineFirst(online: String?, tag: String?, current: String?): FieldValue {
        GenreNormalizer.normalize(online)?.let { return FieldValue(it, MetadataSource.ONLINE) }
        return chooseGenre(tag, current)
    }

    /** 0 = tag, 1 = file or folder name, 2 = online, 3 = the value already stored. */
    private fun sourceAt(index: Int): MetadataSource = when (index) {
        0 -> MetadataSource.FILE_TAG
        1 -> MetadataSource.FILE_NAME
        2 -> MetadataSource.ONLINE
        else -> MetadataSource.NONE
    }

    private fun differs(chosen: String?, current: String?): Boolean {
        if (chosen.isNullOrBlank()) return false
        return !chosen.trim().equals(current?.trim().orEmpty(), ignoreCase = true)
    }
}

/** What one bulk fix run did. */
data class FixReport(
    val fixed: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val stopped: Boolean = false,
) {
    val total: Int get() = fixed + skipped + failed
}

/**
 * Runs a fix over a list, one track at a time, and counts what happened.
 *
 * A track with nothing to change is skipped, a track whose write did not reach
 * the disk is failed, and a stop request ends the run after the current track.
 */
class FixRunner<T>(
    private val needsFix: (T) -> Boolean,
    private val apply: suspend (T) -> Boolean,
) {
    suspend fun run(
        items: List<T>,
        isStopped: () -> Boolean = { false },
        onProgress: suspend (Int, Int) -> Unit = { _, _ -> },
    ): FixReport {
        var fixed = 0
        var skipped = 0
        var failed = 0
        var stopped = false
        items.forEachIndexed { index, item ->
            if (isStopped()) {
                stopped = true
                return@forEachIndexed
            }
            if (stopped) return@forEachIndexed
            onProgress(index + 1, items.size)
            if (!needsFix(item)) {
                skipped++
                return@forEachIndexed
            }
            if (apply(item)) fixed++ else failed++
        }
        return FixReport(fixed = fixed, skipped = skipped, failed = failed, stopped = stopped)
    }
}

/** The Janitor's one-button fix, over plans. */
object MetadataFixRunner {
    fun forPlans(apply: suspend (MetadataFixPlan) -> Boolean): FixRunner<MetadataFixPlan> =
        FixRunner(needsFix = { it.hasChanges }, apply = apply)
}
