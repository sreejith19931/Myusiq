package com.music.myusiq.utils

/** One phase of a focus session: work time or the break after it. */
enum class FocusPhase { WORK, BREAK }

/** What is active at one point in a focus session. */
data class FocusPhaseState(
    val phase: FocusPhase,
    val round: Int,
    val rounds: Int,
    val remainingMs: Long,
)

/**
 * Pure schedule for focus/session playlists (F10): work blocks with a break
 * between them, repeated for a fixed number of rounds. No Android types.
 */
object FocusSessionSchedule {

    const val MIN_WORK_MINUTES = 1
    const val MIN_BREAK_MINUTES = 1
    const val MAX_ROUNDS = 20

    /** Rounds clamped to a safe range, so a bad input cannot loop forever. */
    fun safeRounds(rounds: Int): Int = rounds.coerceIn(1, MAX_ROUNDS)

    fun safeMinutes(minutes: Int, fallback: Int): Int =
        if (minutes >= 1 && minutes <= 240) minutes else fallback

    fun workMs(workMinutes: Int): Long = safeMinutes(workMinutes, 25).toLong() * 60_000L

    fun breakMs(breakMinutes: Int): Long = safeMinutes(breakMinutes, 5).toLong() * 60_000L

    /** Total time of [rounds] work blocks and the breaks between them. */
    fun totalDurationMs(workMinutes: Int, breakMinutes: Int, rounds: Int): Long {
        val n = safeRounds(rounds)
        val work = workMs(workMinutes)
        val rest = breakMs(breakMinutes)
        return n * work + (n - 1) * rest
    }

    /**
     * State at [elapsedMs]. Null when the session is over. A break follows
     * every round except the last one, because the session ends when the final
     * work block finishes.
     */
    fun phaseAt(elapsedMs: Long, workMinutes: Int, breakMinutes: Int, rounds: Int): FocusPhaseState? {
        val n = safeRounds(rounds)
        val work = workMs(workMinutes)
        val rest = breakMs(breakMinutes)
        var cursor = 0L
        for (round in 1..n) {
            val workEnd = cursor + work
            if (elapsedMs < workEnd) {
                return FocusPhaseState(FocusPhase.WORK, round, n, workEnd - elapsedMs)
            }
            cursor = workEnd
            if (round < n) {
                val breakEnd = cursor + rest
                if (elapsedMs < breakEnd) {
                    return FocusPhaseState(FocusPhase.BREAK, round, n, breakEnd - elapsedMs)
                }
                cursor = breakEnd
            }
        }
        return null
    }
}
