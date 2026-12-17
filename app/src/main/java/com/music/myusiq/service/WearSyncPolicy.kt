package com.music.myusiq.service

/**
 * Throttling rules for phone-to-watch sync. Pure Kotlin, so a plain JVM test
 * covers the queue cap, change detection and the position resync interval.
 *
 * The watch already advances the position bar from its own clock
 * (WearPositionTracker), so the phone sends a state event only when something
 * visible changed, plus a slow position resync. Sending the whole queue and
 * artwork every second burned battery and Bluetooth bandwidth.
 */
object WearSyncPolicy {

    /** Watch DataItems are small; a long queue is cut to this many items. */
    const val MAX_QUEUE_ITEMS = 50

    /** How often an unchanged state is resent so the watch position re-anchors. */
    const val POSITION_RESYNC_MS = 15_000L

    /** Artwork bigger than this is skipped instead of risking the DataItem limit. */
    const val MAX_ARTWORK_BYTES = 80_000

    data class QueueSlice(
        val titles: List<String>,
        val artists: List<String>,
    ) {
        /** Stable text for change comparison. */
        fun signature(): String = buildString {
            titles.forEachIndexed { index, title ->
                append(index).append('\u0001').append(title).append('\u0001')
                    .append(artists.getOrElse(index) { "" }).append('\u0002')
            }
        }
    }

    /** Cuts a queue to [max] items, keeping one artist slot per title. */
    fun capQueue(
        titles: List<String>,
        artists: List<String>,
        max: Int = MAX_QUEUE_ITEMS,
    ): QueueSlice {
        val limit = max.coerceAtLeast(0)
        val count = minOf(titles.size, limit)
        val cappedTitles = ArrayList<String>(count)
        val cappedArtists = ArrayList<String>(count)
        for (i in 0 until count) {
            cappedTitles.add(titles[i])
            cappedArtists.add(artists.getOrElse(i) { "" })
        }
        return QueueSlice(cappedTitles, cappedArtists)
    }

    /**
     * Everything the watch shows except the moving position. When this string
     * is the same as the last sent one, only the slow resync can send again.
     */
    fun stateSignature(
        isPlaying: Boolean,
        title: String,
        artist: String,
        currentIndex: Int,
        durationMs: Long,
        queue: QueueSlice,
        queueCount: Int = queue.titles.size,
    ): String = buildString {
        append(isPlaying).append('\u0003')
        append(title).append('\u0003')
        append(artist).append('\u0003')
        append(currentIndex).append('\u0003')
        append(durationMs).append('\u0003')
        append(queueCount).append('\u0003')
        append(queue.signature())
    }

    /** True when this state must be pushed to the watch now. */
    fun shouldSend(
        lastSignature: String?,
        lastSentAt: Long,
        now: Long,
        signature: String,
        resyncIntervalMs: Long = POSITION_RESYNC_MS,
        force: Boolean = false,
    ): Boolean {
        if (force) return true
        if (lastSignature == null) return true
        if (lastSignature != signature) return true
        return now - lastSentAt >= resyncIntervalMs
    }

    /** The artwork asset is sent only when it fits the DataItem budget. */
    fun artworkAllowed(byteCount: Int): Boolean =
        byteCount in 1..MAX_ARTWORK_BYTES
}
