package com.music.myusiq.utils

/**
 * Helpers for per-track star ratings. Keys use the same normalised, lowercased
 * path as the tag-override lookup, so a rating follows the file across a
 * MediaStore id change and a re-scan.
 */
object RatingPaths {
    const val MIN_RATING = 0
    const val MAX_RATING = 5

    fun clamp(rating: Int): Int = rating.coerceIn(MIN_RATING, MAX_RATING)

    /** Normalised, lowercased path used as the primary key of track_ratings. */
    fun key(path: String): String =
        PlatformUtils.normalizePath(path).trim().trimEnd('/').lowercase()
}
