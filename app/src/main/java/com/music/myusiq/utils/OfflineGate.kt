package com.music.myusiq.utils

/**
 * Process-wide check for the "Offline only" switch.
 *
 * Network code runs on background threads and has no Context. The switch value
 * is cached here when the app starts and whenever the user flips the switch, so
 * a background call can ask [networkAllowed] without reading preferences.
 * Defaults to allowed so a unit test or an early call before [refresh] still
 * behaves as before.
 */
object OfflineGate {

    @Volatile
    private var offlineOnly: Boolean = false

    /** Reads the saved switch value into the process-wide flag. */
    fun refresh(context: android.content.Context) {
        offlineOnly = MyusiqPrefs.isOfflineOnly(context.applicationContext)
    }

    /** True when the user asked the app to make no network calls. */
    fun isOfflineOnly(): Boolean = offlineOnly

    /** False when every optional network call must be skipped. */
    fun networkAllowed(): Boolean = !offlineOnly

    /** Test hook: sets the flag without a Context. */
    fun setOfflineOnlyForTest(value: Boolean) {
        offlineOnly = value
    }
}
