package com.music.myusiq.ui.theme

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.ContextThemeWrapper

/**
 * Reads the phone's own window background and surface colours from the
 * platform theme.
 *
 * The platform theme is the phone maker's theme (DeviceDefault), not the
 * wallpaper's dynamic colour, so a pink wallpaper cannot tint the app. Every
 * value is optional: when a read fails the resolver falls back to the app's
 * neutral colours.
 */
object PlatformThemeReader {

    /** The platform theme for the given mode, on every API level. */
    private fun platformTheme(dark: Boolean): Int =
        if (dark) android.R.style.Theme_DeviceDefault else android.R.style.Theme_DeviceDefault_Light

    // The indexes below are TypedArray positions, not resource ids. Lint reads
    // them as resource ids and reports a type error that does not exist.
    @SuppressLint("ResourceType")
    fun read(context: Context, dark: Boolean): PlatformSurfaces? {
        return try {
            val themed = ContextThemeWrapper(context, platformTheme(dark))
            val attrs = themed.theme.obtainStyledAttributes(
                intArrayOf(
                    android.R.attr.windowBackground,
                    android.R.attr.colorBackground,
                    android.R.attr.colorBackgroundFloating,
                    android.R.attr.textColorPrimary,
                    android.R.attr.textColorSecondary,
                )
            )
            try {
                // The window background is the colour the phone paints its own
                // pages with. It is a plain colour on most phones; when it is a
                // drawable, the background attribute is the next best value.
                val windowBackground = attrs.getDrawable(0)
                val background = (windowBackground as? ColorDrawable)?.color
                    ?: attrs.getColor(1, 0)
                val surface = attrs.getColor(2, background)
                PlatformSurfaces(
                    background = background,
                    surface = surface,
                    onSurface = attrs.getColor(3, 0),
                    onSurfaceVariant = attrs.getColor(4, 0),
                )
            } finally {
                attrs.recycle()
            }
        } catch (t: Throwable) {
            // A phone that refuses the read gets the app's neutral colours.
            null
        }
    }
}
