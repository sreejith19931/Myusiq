package com.music.myusiq.service

import com.music.myusiq.domain.models.Song

/** One saved spot in a track (an audiobook chapter, a podcast moment, a talk). */
data class TrackBookmark(
    val positionMs: Long,
    val createdAt: Long = 0L,
)

/**
 * Pure storage format for per-track bookmarks. One line per bookmark:
 * `positionMs<TAB>createdAt<TAB>escapedPath`, so a path with tabs, newlines
 * or backslashes survives the round trip.
 */
object BookmarkCodec {

    const val MAX_PER_TRACK = 20
    const val MAX_TOTAL_TRACKS = 500
    const val MERGE_WINDOW_MS = 3_000L

    fun encode(bookmarks: Map<String, List<TrackBookmark>>): String = buildString {
        var tracks = 0
        for ((path, list) in bookmarks) {
            if (path.isBlank() || list.isEmpty()) continue
            if (tracks >= MAX_TOTAL_TRACKS) break
            tracks++
            val sorted = list.sortedBy { it.positionMs }.take(MAX_PER_TRACK)
            for (bookmark in sorted) {
                if (bookmark.positionMs <= 0L) continue
                if (length > 0) append('\n')
                append(bookmark.positionMs).append('\t')
                append(bookmark.createdAt).append('\t')
                append(escape(path))
            }
        }
    }

    fun decode(raw: String): Map<String, List<TrackBookmark>> {
        if (raw.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, MutableList<TrackBookmark>>()
        for (line in raw.split('\n')) {
            val first = line.indexOf('\t')
            if (first <= 0) continue
            val second = line.indexOf('\t', first + 1)
            if (second <= first) continue
            val position = line.substring(0, first).toLongOrNull() ?: continue
            val created = line.substring(first + 1, second).toLongOrNull() ?: 0L
            val path = unescape(line.substring(second + 1))
            if (path.isBlank() || position <= 0L) continue
            if (out.size >= MAX_TOTAL_TRACKS && path !in out) continue
            val list = out.getOrPut(path) { ArrayList() }
            if (list.size < MAX_PER_TRACK) list.add(TrackBookmark(position, created))
        }
        return out.mapValues { (_, list) -> list.sortedBy { it.positionMs } }
    }

    /** Adds a bookmark, merging a near-duplicate instead of piling them up. */
    fun add(
        existing: List<TrackBookmark>,
        positionMs: Long,
        createdAt: Long = System.currentTimeMillis(),
    ): List<TrackBookmark> {
        if (positionMs <= 0L) return existing.sortedBy { it.positionMs }.take(MAX_PER_TRACK)
        val kept = existing.filter { kotlin.math.abs(it.positionMs - positionMs) > MERGE_WINDOW_MS }
        return (kept + TrackBookmark(positionMs, createdAt))
            .sortedBy { it.positionMs }
            .takeLast(MAX_PER_TRACK)
    }

    fun remove(existing: List<TrackBookmark>, positionMs: Long, toleranceMs: Long = MERGE_WINDOW_MS): List<TrackBookmark> =
        existing.filter { kotlin.math.abs(it.positionMs - positionMs) > toleranceMs }

    private fun escape(path: String): String = buildString {
        path.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                else -> append(ch)
            }
        }
    }

    private fun unescape(text: String): String = buildString {
        var index = 0
        while (index < text.length) {
            val ch = text[index]
            if (ch == '\\' && index + 1 < text.length) {
                when (val next = text[index + 1]) {
                    't' -> append('\t')
                    'n' -> append('\n')
                    '\\' -> append('\\')
                    else -> append(next)
                }
                index += 2
            } else {
                append(ch)
                index++
            }
        }
    }
}

/** Where a multi-file audiobook or podcast series should continue. */
object SeriesResumePlanner {

    data class SeriesResume(
        val songIndex: Int,
        val positionMs: Long,
    )

    /**
     * The last chapter with a saved spot wins, so starting the series again
     * returns to the chapter the listener stopped in. Null when no chapter of
     * the series has a saved spot.
     */
    fun next(
        series: List<Song>,
        resumePositions: Map<String, Long>,
        normalize: (String) -> String = { it },
        minPositionMs: Long = 5_000L,
    ): SeriesResume? {
        if (series.size < 2) return null
        for (index in series.indices.reversed()) {
            val song = series[index]
            val key = normalize(song.path)
            val pos = resumePositions[key]
                ?: resumePositions.entries.firstOrNull {
                    normalize(it.key).equals(key, ignoreCase = true)
                }?.value
            if (pos != null && pos >= minPositionMs && (song.duration <= 0 || pos < song.duration - 5_000L)) {
                return SeriesResume(index, pos)
            }
        }
        return null
    }
}
