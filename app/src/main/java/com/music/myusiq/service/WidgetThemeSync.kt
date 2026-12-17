package com.music.myusiq.service

import android.content.Context

/**
 * Repaints the home screen widgets when the phone changes between light and
 * dark.
 *
 * Before this, a widget kept the panel it was painted with until the next
 * playback update, so a phone switched to light mode could show a dark or half
 * painted widget for hours. [syncIfThemeChanged] is called from the application
 * when the configuration changes and on each start, and it repaints both looks
 * from the last state they showed.
 */
object WidgetThemeSync {

    private const val PREFS = "widget_state"
    private const val KEY_PAINTED_NIGHT = "painted_night"

    /**
     * Repaints both widget looks when the phone theme differs from the one the
     * widgets were last painted with. The default is the other value, so the
     * first start paints once and every later start paints only on a real
     * change.
     */
    fun syncIfThemeChanged(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val night = WidgetStyle.isNight(context)
        if (prefs.getBoolean(KEY_PAINTED_NIGHT, !night) == night) return
        // Write the painted theme only after both providers finish. If a
        // repaint throws, the next widget update or app start tries again.
        MyusiqWidgetProvider.refreshAllWidgets(context)
        MyusiqSolidWidgetProvider.refreshAllWidgets(context)
        prefs.edit().putBoolean(KEY_PAINTED_NIGHT, night).apply()
    }
}
