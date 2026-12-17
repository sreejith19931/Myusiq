package com.music.myusiq.ui

/**
 * Pure rules for the night bits of the Activity resources configuration.
 *
 * AppCompat normally sets the night mode on the Activity context, but a
 * running Activity can keep a stale resources configuration when the phone
 * switches Light/Dark in System mode, or after a recreate drops the override.
 * Every theme application syncs these bits before it resolves a theme style,
 * so Light/Dark resources are always picked from the active mode.
 *
 * The values match android.content.res.Configuration: UI_MODE_NIGHT_MASK = 48,
 * UI_MODE_NIGHT_NO = 16, UI_MODE_NIGHT_YES = 32.
 */
object ThemeNightPolicy {
    const val NIGHT_MASK = 48
    const val NIGHT_NO = 16
    const val NIGHT_YES = 32

    /** The night bits the app mode asks for, given the phone's current uiMode. */
    fun nightBits(themeMode: String, systemUiMode: Int): Int = when (themeMode) {
        "light" -> NIGHT_NO
        "dark" -> NIGHT_YES
        else -> systemUiMode and NIGHT_MASK
    }

    /** True when the resources configuration has different night bits. */
    fun needsUpdate(currentUiMode: Int, desiredNightBits: Int): Boolean =
        (currentUiMode and NIGHT_MASK) != desiredNightBits

    /** [currentUiMode] with only its night bits changed. */
    fun withNightBits(currentUiMode: Int, desiredNightBits: Int): Int =
        (currentUiMode and NIGHT_MASK.inv()) or desiredNightBits
}
