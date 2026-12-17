package com.music.myusiq.utils

import android.content.Context

/**
 * One rule for album-art colours in the UI, widgets and Wear.
 *
 * When adaptive colours are off, cover colours are not used for the mini
 * player, page, buttons, lyrics or accents: those use the theme surface.
 * The blurred cover is a separate setting. It reads the current album art
 * directly and stays on when adaptive colours are off.
 */
object AdaptiveColorPolicy {
    private const val PREFS = "app_prefs"
    private const val KEY = "cached_use_album_art_theming"

    /**
     * Background for the mini player.
     *
     * [visibleSurface] is the surface really painted behind the bar, such as
     * the dark blurred player. When adaptive colours are off the bar follows
     * that surface instead of the light theme surface, so its theme ink stays
     * readable in both themes.
     */
    fun miniPlayerTint(
        themeSurface: Int,
        adaptive: Int?,
        useAdaptive: Boolean,
        visibleSurface: Int? = null,
    ): Int {
        val base = visibleSurface ?: themeSurface
        return if (useAdaptive) adaptive ?: base else base
    }

    fun pageColor(themeBg: Int, adaptive: Int?, useAdaptive: Boolean): Int =
        if (useAdaptive) adaptive ?: themeBg else themeBg

    /** The blurred album-art background depends only on its own switch. */
    fun showCoverBlur(blurEnabled: Boolean): Boolean = blurEnabled

    /** Kept for callers of the old API; adaptive colours never hide the blur. */
    @Suppress("UNUSED_PARAMETER")
    fun showCoverBlur(blurEnabled: Boolean, useAdaptive: Boolean): Boolean = blurEnabled

    fun isAlbumArtThemingEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY, true)
}
