package com.music.myusiq.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The seconds left on the sleep timer, shared inside the app process.
 *
 * The countdown runs in [PlaybackService], so closing the app screen or
 * swiping it away does not stop it. The player page and the sleep-timer sheet
 * read this state to keep the countdown they always showed.
 */
object SleepTimerState {

    private val _secondsLeft = MutableStateFlow<Int?>(null)

    /** Seconds left, or null when no timer runs. */
    val secondsLeft: StateFlow<Int?> = _secondsLeft.asStateFlow()

    internal fun set(seconds: Int?) {
        _secondsLeft.value = seconds
    }

    /** "MM:SS", or an empty string when no timer runs. */
    fun display(seconds: Int?): String {
        if (seconds == null) return ""
        val safe = seconds.coerceAtLeast(0)
        return String.format("%02d:%02d", safe / 60, safe % 60)
    }
}

/**
 * The sleep timer itself: a plain countdown with two callbacks, so a JVM test
 * can drive it with virtual time.
 *
 * At [fadeAtSeconds] it calls [onFade] once, so the music fades out before it
 * stops. At zero it clears the shared state and calls [onFinish]; the service
 * pauses the player there.
 */
class SleepTimer(
    private val scope: CoroutineScope,
    private val tickMillis: Long = 1000L,
    private val fadeAtSeconds: Int = 60,
    private val onFade: () -> Unit = {},
    private val onFinish: () -> Unit = {},
) {

    private var job: Job? = null

    val isActive: Boolean
        get() = job?.isActive == true

    fun start(minutes: Int) {
        cancel()
        val total = (minutes * 60).coerceAtLeast(1)
        SleepTimerState.set(total)
        job = scope.launch {
            var left = total
            var fadeSent = false
            while (left > 0) {
                SleepTimerState.set(left)
                if (!fadeSent && left <= fadeAtSeconds) {
                    fadeSent = true
                    onFade()
                }
                delay(tickMillis)
                left--
            }
            SleepTimerState.set(null)
            job = null
            onFinish()
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        SleepTimerState.set(null)
    }
}
