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
 * - a permanent loss stops the music and does not bring it back, except when
 *   Android Auto leaves the car screen: then the service asks for focus once
 *   more after a short delay, so the music resumes if no other app took it.
 *
 * No Android types here, so a plain JVM test covers every rule.
 */
enum class FocusChange { GAIN, LOSS, LOSS_TRANSIENT, LOSS_TRANSIENT_CAN_DUCK }

/** Where a permanent focus loss came from. */
enum class FocusLossSource { OTHER_APP, CAR_EXIT }

/**
 * What the service should do for one focus change.
 *
 * [resumeAfterwards] is the flag the service keeps for the next change, so it
 * tells whether a pause was caused by an interruption and must be undone by
 * the next gain. [retryFocusAfterMs] is set only when a permanent loss came
 * from the car screen leaving during playback; the service then asks for focus
 * again after that delay.
 */
data class FocusOutcome(
    val pause: Boolean = false,
    val resume: Boolean = false,
    val duck: Boolean = false,
    val clearDuck: Boolean = false,
    val resumeAfterwards: Boolean = false,
    val retryFocusAfterMs: Long? = null,
)

object AudioFocusPolicy {

    /** Delay before asking for focus again after the car screen leaves. */
    const val CAR_EXIT_FOCUS_RETRY_MS = 1_500L

    /** Time around a focus loss in which a car controller disconnect counts as its cause. */
    const val CAR_EXIT_WINDOW_MS = 2_000L

    /**
     * @param change the focus change the system sent
     * @param interrupted true when the current pause was caused by an earlier
     *   short interruption and the music must come back on gain
     * @param isPlaying true when the player is playing at this moment
     * @param lossSource whether a permanent loss is linked to the car screen
     *   leaving, instead of another app taking audio
     */
    /** Delayed focus is not granted focus yet; playback must wait for GAIN. */
    fun grantsFocus(requestGranted: Boolean, requestDelayed: Boolean): Boolean =
        requestGranted && !requestDelayed

    /** True when the car controller left inside the window around [nowMs]. */
    fun isRecentCarExit(nowMs: Long, exitAtMs: Long): Boolean =
        exitAtMs > 0L && nowMs >= exitAtMs && nowMs - exitAtMs <= CAR_EXIT_WINDOW_MS

    fun decide(
        change: FocusChange,
        interrupted: Boolean,
        isPlaying: Boolean,
        lossSource: FocusLossSource = FocusLossSource.OTHER_APP,
    ): FocusOutcome =
        when (change) {
            FocusChange.GAIN -> FocusOutcome(
                // Only undo a pause that the interruption caused. A track the
                // user paused himself stays paused.
                resume = interrupted,
                clearDuck = true,
                resumeAfterwards = false,
            )

            FocusChange.LOSS -> {
                // A car exit may ask for focus again shortly. A real audio
                // takeover must not, and a track paused by hand must stay
                // paused even when the car screen leaves.
                val wasActive = interrupted || isPlaying
                val fromCarExit = lossSource == FocusLossSource.CAR_EXIT && wasActive
                FocusOutcome(
                    pause = true,
                    clearDuck = true,
                    resumeAfterwards = fromCarExit,
                    retryFocusAfterMs = if (fromCarExit) CAR_EXIT_FOCUS_RETRY_MS else null,
                )
            }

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
