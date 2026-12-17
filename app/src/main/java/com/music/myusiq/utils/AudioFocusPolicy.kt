package com.music.myusiq.utils

/**
 * What playback does when the system reports a change of audio focus.
 *
 * A car with navigation running takes focus often: a spoken direction is a
 * short interruption, and the directions may come one after another. These
 * rules make sure that:
 * - a duck request only lowers the volume, it never pauses;
 * - a short interruption pauses, and the pause is remembered, so the music
 *   comes back when the interruption ends;
 * - a second interruption while the music is already paused for one cannot
 *   erase the memory of the first, which used to leave the music stopped;
 * - a permanent loss stops the music and does not bring it back.
 *
 * No Android types here, so a plain JVM test covers every rule.
 */
enum class FocusChange { GAIN, LOSS, LOSS_TRANSIENT, LOSS_TRANSIENT_CAN_DUCK }

/**
 * What the service should do for one focus change.
 *
 * [resumeAfterwards] is the flag the service keeps for the next change, so it
 * tells whether a pause was caused by an interruption and must be undone by
 * the next gain.
 */
data class FocusOutcome(
    val pause: Boolean = false,
    val resume: Boolean = false,
    val duck: Boolean = false,
    val clearDuck: Boolean = false,
    val resumeAfterwards: Boolean = false,
)

object AudioFocusPolicy {

    /**
     * @param change the focus change the system sent
     * @param interrupted true when the current pause was caused by an earlier
     *   short interruption and the music must come back on gain
     * @param isPlaying true when the player is playing at this moment
     */
    /** Delayed focus is not granted focus yet; playback must wait for GAIN. */
    fun grantsFocus(requestGranted: Boolean, requestDelayed: Boolean): Boolean =
        requestGranted && !requestDelayed

    fun decide(change: FocusChange, interrupted: Boolean, isPlaying: Boolean): FocusOutcome =
        when (change) {
            FocusChange.GAIN -> FocusOutcome(
                // Only undo a pause that the interruption caused. A track the
                // user paused himself stays paused.
                resume = interrupted,
                clearDuck = true,
                resumeAfterwards = false,
            )

            FocusChange.LOSS -> FocusOutcome(
                pause = true,
                clearDuck = true,
                resumeAfterwards = false,
            )

            FocusChange.LOSS_TRANSIENT -> FocusOutcome(
                pause = true,
                // Keep the flag of an earlier interruption: the second event
                // of a run must not erase it, or the music never returns.
                resumeAfterwards = interrupted || isPlaying,
            )

            // The system only asks for a quieter track. Never pause for it.
            FocusChange.LOSS_TRANSIENT_CAN_DUCK -> FocusOutcome(
                duck = true,
                resumeAfterwards = interrupted,
            )
        }
}
