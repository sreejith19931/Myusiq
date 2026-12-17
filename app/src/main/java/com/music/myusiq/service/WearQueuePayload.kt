package com.music.myusiq.service

import kotlin.math.max
import kotlin.math.min

/**
 * The playback data the phone sends to the watch.
 *
 * The watch used to get the whole queue and the cover on every change. A long
 * queue plus a large cover goes past the Wearable Data Layer limit of 100 KB,
 * and the write then fails with nothing on screen to say why.
 *
 * The payload now holds the current track and 25 neighbours each way, and the
 * cover is sent only when it changes. No Android types here, so a plain JVM
 * test covers the trim and the size rule.
 */
object WearQueuePayload {

    /** Tracks sent on each side of the current one. */
    const val NEIGHBOURS = 25

    /** The Data Layer limit for one data item. */
    const val MAX_BYTES = 100 * 1024

    /**
     * The queue text may use this much; the cover gets the rest, so a large
     * cover and a long queue can never add up to more than [MAX_BYTES].
     */
    const val QUEUE_TEXT_LIMIT = 30 * 1024

    /** A cover larger than this is dropped instead of breaking the sync. */
    const val MAX_ART_BYTES = 64 * 1024

    /** Two length fields and a link per title or artist. */
    private const val ENTRY_OVERHEAD = 8

    /** The map keys, the index fields and the art key. */
    private const val PAYLOAD_OVERHEAD = 512

    /** The window of the queue that is sent, and where it starts. */
    data class Window(
        val startIndex: Int,
        val titles: List<String>,
        val artists: List<String>,
        /** Row of the current track inside this window, or -1 when unknown. */
        val currentIndex: Int = -1,
    ) {
        val size: Int get() = titles.size
    }

    /**
     * The current track and up to [neighbours] tracks on each side. The window
     * reaches the start or the end of the queue instead of looping round.
     */
    fun window(
        total: Int,
        currentIndex: Int,
        titles: List<String>,
        artists: List<String>,
        neighbours: Int = NEIGHBOURS,
    ): Window {
        val usable = minOf(total, titles.size, artists.size)
        if (usable <= 0) return Window(0, emptyList(), emptyList())
        val current = currentIndex.coerceIn(0, usable - 1)
        val first = max(0, current - neighbours)
        val last = min(usable, current + neighbours + 1)
        return Window(
            startIndex = first,
            titles = titles.subList(first, last).toList(),
            artists = artists.subList(first, last).toList(),
            currentIndex = current - first,
        )
    }

    /** The UTF-8 size the window adds to the data item. */
    fun sizeBytes(window: Window): Int {
        var bytes = PAYLOAD_OVERHEAD
        window.titles.forEach { bytes += it.toByteArray(Charsets.UTF_8).size + ENTRY_OVERHEAD }
        window.artists.forEach { bytes += it.toByteArray(Charsets.UTF_8).size + ENTRY_OVERHEAD }
        return bytes
    }

    /**
     * Drops tracks from the far end until the window fits under [limit]. The
     * current track sits in the middle, so it is never dropped here.
     */
    fun fitToLimit(window: Window, limit: Int = MAX_BYTES): Window {
        var start = window.startIndex
        var titles = window.titles
        var artists = window.artists
        var anchor = currentRow(window)
        while (sizeBytes(Window(start, titles, artists, anchor)) > limit && titles.size > 1) {
            val lastIndex = titles.lastIndex
            val firstDistance = anchor
            val lastDistance = lastIndex - anchor
            if (lastDistance >= firstDistance) {
                // Drop from the far end first; a tie keeps startIndex stable.
                titles = titles.dropLast(1)
                artists = artists.dropLast(1)
            } else {
                titles = titles.drop(1)
                artists = artists.drop(1)
                start++
                anchor--
            }
            anchor = anchor.coerceIn(0, titles.lastIndex)
        }
        return Window(start, titles, artists, anchor)
    }

    /**
     * Finds the current row in a window. New windows carry it directly. Older
     * callers (and the phone sync delegate) construct a Window by hand, so the
     * shape of a 25-neighbour window tells where the current track sits:
     * a full 51-row window has it at row 25, a window that reached the end of
     * the queue has it at the last row, and a window at queue start has it at
     * `size - 26`.
     */
    private fun currentRow(window: Window): Int {
        val size = window.titles.size
        if (size == 0) return 0
        if (window.currentIndex in 0 until size) return window.currentIndex
        val fullSize = NEIGHBOURS * 2 + 1
        return when {
            size == fullSize -> NEIGHBOURS
            window.startIndex == 0 -> (size - (NEIGHBOURS + 1)).coerceAtLeast(0)
            else -> size - 1
        }
    }

    /**
     * The key for one cover. When the key is the same as the last one sent, the
     * watch already holds this image and the bytes are not sent again.
     */
    fun artworkKey(trackId: Long, albumId: Long, artworkUri: String? = null): String =
        "$trackId|$albumId|${artworkUri.orEmpty()}"

    /** True when this cover must be sent: it is new, and it exists. */
    fun shouldSendArtwork(newKey: String?, lastKey: String?): Boolean =
        newKey != null && newKey != lastKey
}
