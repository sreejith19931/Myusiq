package com.music.myusiq.utils.recap

import com.music.myusiq.domain.models.TopArtist
import com.music.myusiq.domain.models.TopTrack
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One play event, reduced to the fields a recap needs. */
data class RecapPlay(
    val songId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val timestamp: Long,
)

/** Local listening recap for one month or one year. No name, no upload. */
data class LocalRecap(
    val totalPlays: Int,
    val totalDurationMs: Long,
    val activeDays: Int,
    val longestStreakDays: Int,
    val currentStreakDays: Int,
    val topArtists: List<TopArtist>,
    val topTracks: List<TopTrack>,
    val rediscovered: List<TopTrack>,
)

/**
 * Pure offline "time machine" computations. All data comes from the local
 * play history table; the result carries only music facts (no personal name).
 */
object LocalRecapCalculator {

    const val REDISCOVER_GAP_DAYS = 60L
    private const val DAY_MS = 24L * 60 * 60 * 1000

    fun monthRange(year: Int, month: Int, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
        val first = LocalDate.of(year, month, 1)
        val start = first.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = first.plusMonths(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
        return start to end
    }

    fun yearRange(year: Int, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
        val start = LocalDate.of(year, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = LocalDate.of(year + 1, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
        return start to end
    }

    /**
     * [allPlays] should hold the full history: the period is filtered here,
     * and plays before [startMs] are needed to detect rediscovered tracks.
     */
    fun calculate(
        allPlays: List<RecapPlay>,
        startMs: Long,
        endMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        topTrackLimit: Int = 10,
    ): LocalRecap {
        val period = allPlays.filter { it.timestamp in startMs..endMs }

        val totalDuration = period.sumOf { it.durationMs.coerceAtLeast(0L) }

        val days = period.map { dayOf(it.timestamp, zone) }.distinct().sorted()
        val longest = longestStreak(days)
        val current = lastStreak(days)

        val topArtists = period.groupBy { it.artist.ifBlank { "Unknown Artist" } }
            .map { (artist, plays) -> TopArtist(artist, plays.size) }
            .sortedWith(compareByDescending<TopArtist> { it.playCount }.thenBy { it.artist.lowercase() })
            .take(5)

        val topTracks = period.groupBy { it.songId }
            .map { (songId, plays) ->
                val first = plays.first()
                TopTrack(songId, first.title, first.artist, plays.size)
            }
            .sortedWith(compareByDescending<TopTrack> { it.playCount }.thenBy { it.title.lowercase() })
            .take(topTrackLimit.coerceAtLeast(1))

        // Rediscovered: played in this period after a long quiet gap.
        val beforeStart = allPlays.filter { it.timestamp < startMs }
            .groupBy { it.songId }
            .mapValues { (_, plays) -> plays.maxOf { it.timestamp } }
        val rediscovered = period.groupBy { it.songId }
            .mapNotNull { (songId, plays) ->
                val previous = beforeStart[songId] ?: return@mapNotNull null
                val firstInPeriod = plays.minOf { it.timestamp }
                if (firstInPeriod - previous < REDISCOVER_GAP_DAYS * DAY_MS) return@mapNotNull null
                val first = plays.first()
                TopTrack(songId, first.title, first.artist, plays.size)
            }
            .sortedWith(compareByDescending<TopTrack> { it.playCount }.thenBy { it.title.lowercase() })
            .take(topTrackLimit.coerceAtLeast(1))

        return LocalRecap(
            totalPlays = period.size,
            totalDurationMs = totalDuration,
            activeDays = days.size,
            longestStreakDays = longest,
            currentStreakDays = current,
            topArtists = topArtists,
            topTracks = topTracks,
            rediscovered = rediscovered,
        )
    }

    private fun dayOf(timestamp: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate().toEpochDay()

    private fun longestStreak(sortedDays: List<Long>): Int {
        if (sortedDays.isEmpty()) return 0
        var best = 1
        var run = 1
        for (i in 1 until sortedDays.size) {
            run = if (sortedDays[i] == sortedDays[i - 1] + 1L) run + 1 else 1
            if (run > best) best = run
        }
        return best
    }

    /** Consecutive active days ending at the last active day of the period. */
    private fun lastStreak(sortedDays: List<Long>): Int {
        if (sortedDays.isEmpty()) return 0
        var run = 1
        for (i in sortedDays.size - 1 downTo 1) {
            if (sortedDays[i] == sortedDays[i - 1] + 1L) run++ else break
        }
        return run
    }
}
