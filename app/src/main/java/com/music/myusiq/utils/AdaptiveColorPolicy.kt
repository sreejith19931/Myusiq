package com.music.myusiq.utils

import android.content.Context

/**
 * One rule for album-art colours in the UI, widgets and Wear.
 *
 * When adaptive colours are off, no cover colour may show: the mini player
 * and page use the theme surface, and the blurred cover is hidden.
 */
object AdaptiveColorPolicy {
    private const val PREFS = "app_prefs"
    private const val KEY = "cached_use_album_art_theming"

    fun miniPlayerTint(themeSurface: Int, adaptive: Int?, useAdaptive: Boolean): Int =
        if (useAdaptive) adaptive ?: themeSurface else themeSurface

    fun pageColor(themeBg: Int, adaptive: Int?, useAdaptive: Boolean): Int =
        if (useAdaptive) adaptive ?: themeBg else themeBg

    fun showCoverBlur(blurEnabled: Boolean, useAdaptive: Boolean): Boolean =
        blurEnabled && useAdaptive

    fun isAlbumArtThemingEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY, true)
}
