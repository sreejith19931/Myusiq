package com.music.myusiq.utils.rating

import android.content.Context
import com.music.myusiq.utils.PlatformUtils

/**
 * Pure rating rules, kept away from Android so a plain JVM test covers them.
 */
object RatingRules {
    const val MAX_STARS = 5

    /** A rating outside 0..5 is clamped; 0 means "no rating". */
    fun clamp(rating: Int): Int = rating.coerceIn(0, MAX_STARS)

    /**
     * The one key rule for a track rating. Paths are normalised the same way
     * as playlists and lyrics so a moved alias still finds its stars.
     */
    fun keyFor(path: String, normalize: (String) -> String = { it }): String =
        normalize(path).lowercase()

    /** Ratings at or above this count as a "top rated" collection. */
    const val TOP_RATED_MIN = 4
}

/**
 * Local star ratings, stored offline in a small SharedPreferences file keyed
 * by the normalised track path. No account, no network, no database change.
 */
object TrackRatingStore {
    private const val PREFS_NAME = "track_ratings"
    private const val KEY_PREFIX = "rating:"

    private fun keyFor(path: String): String {
        val normalized = runCatching { PlatformUtils.normalizePath(path) }.getOrDefault(path)
        return KEY_PREFIX + RatingRules.keyFor(normalized)
    }

    fun ratingFor(context: Context, path: String): Int {
        if (path.isBlank()) return 0
        return RatingRules.clamp(
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(keyFor(path), 0)
        )
    }

    /** Saves [rating] (0 clears it) and returns the stored value. */
    fun setRating(context: Context, path: String, rating: Int): Int {
        if (path.isBlank()) return 0
        val value = RatingRules.clamp(rating)
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (value == 0) editor.remove(keyFor(path)) else editor.putInt(keyFor(path), value)
        editor.apply()
        return value
    }

    /** Every stored rating keyed by normalised lowercase path. */
    fun allRatings(context: Context): Map<String, Int> {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val out = HashMap<String, Int>()
        for ((key, value) in prefs.all) {
            if (!key.startsWith(KEY_PREFIX)) continue
            val path = key.removePrefix(KEY_PREFIX)
            val rating = when (value) {
                is Int -> RatingRules.clamp(value)
                is Long -> RatingRules.clamp(value.toInt())
                else -> 0
            }
            if (path.isNotBlank() && rating > 0) out[path] = rating
        }
        return out
    }
}
