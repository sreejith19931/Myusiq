package com.music.myusiq.utils

/** One file in the artwork cache, as the pruner sees it. */
data class ArtworkCacheEntry(
    val name: String,
    val sizeBytes: Long,
    val lastModified: Long,
)

/**
 * Keeps the album art cache under a size limit.
 *
 * Every cover is copied for the song id, the path hash and the album, and the
 * cache had no limit. It grows with the library and is never cleaned. The
 * limit is 64 MB; the oldest files go first, because the artwork of a track
 * that is played again is written back from the file tag.
 *
 * No Android types here, so a plain JVM test covers the rule.
 */
object ArtworkCachePruner {

    /** The cache may hold this many bytes before the oldest files are removed. */
    const val LIMIT_BYTES = 64L * 1024L * 1024L

    /** The file names to delete, oldest first, until the cache fits. */
    fun filesToDelete(entries: List<ArtworkCacheEntry>, limitBytes: Long = LIMIT_BYTES): List<String> {
        var total = entries.sumOf { it.sizeBytes }
        if (total <= limitBytes) return emptyList()
        val doomed = mutableListOf<String>()
        for (entry in entries.sortedBy { it.lastModified }) {
            if (total <= limitBytes) break
            doomed.add(entry.name)
            total -= entry.sizeBytes
        }
        return doomed
    }
}
