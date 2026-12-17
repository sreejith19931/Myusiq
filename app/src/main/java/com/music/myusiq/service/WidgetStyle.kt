package com.music.myusiq.service

import android.content.Context
import android.content.res.Configuration

/**
 * The colours the home screen widgets take from the phone theme.
 *
 * The rules live here, without a Context, so a plain JVM test covers them. The
 * two widget looks ask this object for every ink and every panel colour on each
 * update, so a widget that is painted again is painted whole: no text, icon,
 * chip or progress bar is left in the other theme.
 *
 * Every ink here is checked against the panel it sits on: the title and the
 * artist reach 4.5 to 1, the icons and the active shuffle button 3 to 1.
 */
internal object WidgetStyle {

    /** The panel colour the icons are checked against, theme by theme. */
    internal const val DARK_PANEL = 0xFF16161A.toInt()
    internal const val LIGHT_PANEL = 0xFFF4F4F6.toInt()

    /** The amber an active shuffle button takes. */
    internal const val SHUFFLE_ON_DARK = 0xFFD08770.toInt()

    /**
     * The darker amber for the light panel. The pale one read 2.3 to 1 there,
     * so an active shuffle looked switched off.
     */
    internal const val SHUFFLE_ON_LIGHT = 0xFFB45309.toInt()

    private const val DARK_TITLE = 0xFFFFFFFF.toInt()
    private const val DARK_ARTIST = 0xFFDDDDE2.toInt()
    private const val DARK_ICON = 0xFFFFFFFF.toInt()

    private const val LIGHT_TITLE = 0xFF141414.toInt()
    private const val LIGHT_ARTIST = 0xFF404040.toInt()
    private const val LIGHT_ICON = 0xFF1A1A1A.toInt()

    private const val DARK_TRACK = 0x40FFFFFF
    private const val DARK_FILL = 0xFFFFFFFF.toInt()
    private const val LIGHT_TRACK = 0x33000000
    private const val LIGHT_FILL = 0xFF1F1F1F.toInt()

    /**
     * Resolves the widget night flag from the saved app theme choice.
     *
     * Light and Dark follow the app setting even when the phone is in the other
     * mode. System follows the phone configuration.
     */
    fun isNightForMode(mode: String?, phoneNight: Boolean): Boolean = when (mode) {
        "light" -> false
        "dark" -> true
        else -> phoneNight
    }

    /** True when the app theme shown on the widget is the dark look. */
    fun isNight(context: Context): Boolean {
        val phoneNight =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val mode = com.music.myusiq.utils.MyusiqPrefs.cachedThemeMode(context, "system")
        return isNightForMode(mode, phoneNight)
    }

    fun panel(night: Boolean): Int = if (night) DARK_PANEL else LIGHT_PANEL

    fun title(night: Boolean): Int = if (night) DARK_TITLE else LIGHT_TITLE

    fun artist(night: Boolean): Int = if (night) DARK_ARTIST else LIGHT_ARTIST

    fun icon(night: Boolean): Int = if (night) DARK_ICON else LIGHT_ICON

    /** The empty part of the progress bar. */
    fun track(night: Boolean): Int = if (night) DARK_TRACK else LIGHT_TRACK

    /** The played part of the progress bar. */
    fun fill(night: Boolean): Int = if (night) DARK_FILL else LIGHT_FILL

    /**
     * The shuffle icon ink: amber when shuffle is on, else the same ink as the
     * buttons beside it. It used to be plain white whenever shuffle was off,
     * which left a white icon on a light panel.
     */
    fun shuffle(shuffleOn: Boolean, night: Boolean, icon: Int = icon(night)): Int = when {
        !shuffleOn -> icon
        night -> SHUFFLE_ON_DARK
        else -> SHUFFLE_ON_LIGHT
    }
}
