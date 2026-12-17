package com.music.myusiq.utils.recap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** F8: offline monthly and yearly recap calculations. */
class LocalRecapCalculatorTest {

    private val zone = ZoneOffset.UTC
    private fun at(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDate.of(year, month, day).atStartOfDay(zone).toInstant().toEpochMilli() + hour * 3_600_000L

    private fun play(id: String, title: String, artist: String, ts: Long, ms: Long = 180_000L) =
        RecapPlay(id, title, artist, ms, ts)

    @Test
    fun `month and year ranges cover the whole period`() {
        val (start, end) = LocalRecapCalculator.monthRange(2026, 2, zone)
        assertEquals(at(2026, 2, 1, 0), start)
        assertTrue(end >= at(2026, 2, 28, 23))
        assertTrue(end < at(2026, 3, 1, 0))
        val (yStart, yEnd) = LocalRecapCalculator.yearRange(2026, zone)
        assertEquals(at(2026, 1, 1, 0), yStart)
        assertTrue(yEnd >= at(2026, 12, 31, 23))
        assertTrue(yEnd < at(2027, 1, 1, 0))
    }

    @Test
    fun `totals top artists and tracks ignore plays outside the period`() {
        val inPeriod = listOf(
            play("1", "One", "Alpha", at(2026, 3, 1)),
            play("1", "One", "Alpha", at(2026, 3, 2)),
            play("2", "Two", "Beta", at(2026, 3, 2)),
        )
        val outside = listOf(
            play("3", "Old", "Gamma", at(2026, 2, 10)),
            play("4", "Later", "Gamma", at(2026, 4, 10)),
        )
        val (start, end) = LocalRecapCalculator.monthRange(2026, 3, zone)
        val recap = LocalRecapCalculator.calculate(inPeriod + outside, start, end, zone)

        assertEquals(3, recap.totalPlays)
        assertEquals(540_000L, recap.totalDurationMs)
        assertEquals(2, recap.activeDays)
        assertEquals("Alpha", recap.topArtists.first().artist)
        assertEquals(2, recap.topTracks.first().playCount)
        assertEquals("1", recap.topTracks.first().songId)
    }

    @Test
    fun `streaks count consecutive active days`() {
        val plays = listOf(
            play("1", "One", "Alpha", at(2026, 3, 1)),
            play("1", "One", "Alpha", at(2026, 3, 2)),
            play("1", "One", "Alpha", at(2026, 3, 3)),
            play("1", "One", "Alpha", at(2026, 3, 7)),
            play("1", "One", "Alpha", at(2026, 3, 8)),
        )
        val (start, end) = LocalRecapCalculator.monthRange(2026, 3, zone)
        val recap = LocalRecapCalculator.calculate(plays, start, end, zone)
        assertEquals(5, recap.activeDays)
        assertEquals(3, recap.longestStreakDays)
        assertEquals(2, recap.currentStreakDays)
    }

    @Test
    fun `rediscovered tracks had a long gap before the period`() {
        val old = play("1", "Old Favorite", "Alpha", at(2025, 11, 1))
        val recent = play("2", "Recent", "Beta", at(2026, 2, 25))
        val inPeriod = listOf(
            play("1", "Old Favorite", "Alpha", at(2026, 3, 4)),
            play("2", "Recent", "Beta", at(2026, 3, 5)),
        )
        val (start, end) = LocalRecapCalculator.monthRange(2026, 3, zone)
        val recap = LocalRecapCalculator.calculate(listOf(old, recent) + inPeriod, start, end, zone)
        assertEquals(listOf("1"), recap.rediscovered.map { it.songId })
    }

    @Test
    fun `an empty period gives an empty recap`() {
        val (start, end) = LocalRecapCalculator.monthRange(2026, 3, zone)
        val recap = LocalRecapCalculator.calculate(emptyList(), start, end, zone)
        assertEquals(0, recap.totalPlays)
        assertTrue(recap.topTracks.isEmpty())
        assertEquals(0, recap.longestStreakDays)
    }
}
