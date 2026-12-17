package com.music.myusiq.service

/**
 * Colours of the home-screen widgets. Pure Kotlin: no Android types here, so
 * a plain JVM test checks every rule.
 *
 * The widget runs in the launcher process, where resource qualifiers follow
 * the phone's UI mode, not the app's own Light / Dark / System choice or its
 * chosen palette. The providers therefore pass the resolved palette to every
 * RemoteViews update.
 */
data class WidgetPalette(
    /** True when the widget surface is dark (dark mode or a dark custom palette). */
    val isNight: Boolean,
    /** Drawable name suffix for the solid surface: dark, light, midnight, slate... */
    val surfaceKey: String,
    /** Solid widget surface colour. */
    val surface: Int,
    val onSurface: Int,
    val onSurfaceVariant: Int,
    val accent: Int,
) {
    companion object {
        /** Highlighted shuffle icon, the same warm shade in both themes. */
        const val SHUFFLE_ON = 0xFFD08770.toInt()
    }
}

/** Colours of the glass widget. */
data class WidgetGlassColors(
    val isNight: Boolean,
    val textPrimary: Int,
    val textSecondary: Int,
    val icon: Int,
)

object WidgetTheme {

    const val PREF_THEME_MODE = com.music.myusiq.utils.MyusiqPrefs.KEY_CACHED_THEME_MODE
    const val PREF_COLOR_STYLE = com.music.myusiq.utils.MyusiqPrefs.KEY_CACHED_COLOR_STYLE
    const val DEFAULT_THEME_MODE = "system"
    const val DEFAULT_COLOR_STYLE = "system_colors"

    private const val LIGHT_SURFACE = 0xFFF3F3F3.toInt()
    private const val LIGHT_ON_SURFACE = 0xFF1C1B1F.toInt()
    private const val LIGHT_ON_SURFACE_VARIANT = 0xFF49454F.toInt()
    private const val LIGHT_ACCENT = 0xFF6750A4.toInt()

    private const val DARK_SURFACE = 0xFF1C1B1F.toInt()
    private const val DARK_ON_SURFACE = 0xFFE6E1E5.toInt()
    private const val DARK_ON_SURFACE_VARIANT = 0xFFCAC4D0.toInt()
    private const val DARK_ACCENT = 0xFFD0BCFF.toInt()

    private val LIGHT = WidgetPalette(
        isNight = false,
        surfaceKey = "light",
        surface = LIGHT_SURFACE,
        onSurface = LIGHT_ON_SURFACE,
        onSurfaceVariant = LIGHT_ON_SURFACE_VARIANT,
        accent = LIGHT_ACCENT,
    )

    private val DARK = WidgetPalette(
        isNight = true,
        surfaceKey = "dark",
        surface = DARK_SURFACE,
        onSurface = DARK_ON_SURFACE,
        onSurfaceVariant = DARK_ON_SURFACE_VARIANT,
        accent = DARK_ACCENT,
    )

    /**
     * Custom palettes force their own dark surface on the app whatever the
     * phone mode is. The widget follows the same surface and accent.
     */
    private val PALETTES: Map<String, WidgetPalette> = mapOf(
        "palette_midnight" to WidgetPalette(true, "midnight", 0xFF0F172A.toInt(), 0xFFFFFFFF.toInt(), 0xFF94A3B8.toInt(), 0xFF38BDF8.toInt()),
        "palette_slate" to WidgetPalette(true, "slate", 0xFF1E293B.toInt(), 0xFFF8FAFC.toInt(), 0xFF94A3B8.toInt(), 0xFF818CF8.toInt()),
        "palette_forest" to WidgetPalette(true, "forest", 0xFF064E3B.toInt(), 0xFFECFDF5.toInt(), 0xFFA7F3D0.toInt(), 0xFF34D399.toInt()),
        "palette_charcoal" to WidgetPalette(true, "charcoal", 0xFF18181B.toInt(), 0xFFFAFAFA.toInt(), 0xFFA1A1AA.toInt(), 0xFFFACC15.toInt()),
        "palette_royal" to WidgetPalette(true, "royal", 0xFF2E1065.toInt(), 0xFFF5F3FF.toInt(), 0xFFDDD6FE.toInt(), 0xFFA78BFA.toInt()),
        "palette_red" to WidgetPalette(true, "red", 0xFF1A1110.toInt(), 0xFFF4E0DF.toInt(), 0xFFD3B1B0.toInt(), 0xFFE53935.toInt()),
        "palette_orange" to WidgetPalette(true, "orange", 0xFF1A1208.toInt(), 0xFFF5E1D6.toInt(), 0xFFD8B4A1.toInt(), 0xFFFB8C00.toInt()),
        "palette_yellow" to WidgetPalette(true, "yellow", 0xFF1A1805.toInt(), 0xFFF5F3D1.toInt(), 0xFFD8D6A4.toInt(), 0xFFFDD835.toInt()),
        "palette_green" to WidgetPalette(true, "green", 0xFF0A1A0C.toInt(), 0xFFD5E8D9.toInt(), 0xFFA2C4A9.toInt(), 0xFF43A047.toInt()),
        "palette_blue" to WidgetPalette(true, "blue", 0xFF08121A.toInt(), 0xFFD6E3F5.toInt(), 0xFFA0B8DA.toInt(), 0xFF1E88E5.toInt()),
        "palette_indigo" to WidgetPalette(true, "indigo", 0xFF0B0D1A.toInt(), 0xFFD7D9E8.toInt(), 0xFFA4A7C5.toInt(), 0xFF3949AB.toInt()),
        "palette_violet" to WidgetPalette(true, "violet", 0xFF150A1A.toInt(), 0xFFE8D5F5.toInt(), 0xFFC3A2DA.toInt(), 0xFF8E24AA.toInt()),
    )

    /** True when the app is in its dark theme; "system" falls back to the phone. */
    fun isNight(themeMode: String?, systemNight: Boolean): Boolean =
        when (themeMode?.trim()?.lowercase()) {
            "dark" -> true
            "light" -> false
            else -> systemNight
        }

    /** The accent colour of the active palette and mode. */
    fun accentFor(colorStyle: String?, night: Boolean): Int {
        val style = colorStyle?.trim()?.lowercase().orEmpty()
        PALETTES[style]?.let { return it.accent }
        return if (night) DARK_ACCENT else LIGHT_ACCENT
    }

    /**
     * Resolves the widget palette from the app's saved choices.
     *
     * A custom palette wins over the mode, because its surface is dark in the
     * app too. "System" follows [systemNight].
     */
    fun resolve(themeMode: String?, colorStyle: String?, systemNight: Boolean): WidgetPalette {
        val style = colorStyle?.trim()?.lowercase().orEmpty()
        PALETTES[style]?.let { return it }
        return if (isNight(themeMode, systemNight)) DARK else LIGHT
    }

    /** Text and icon colours of the glass widget for a resolved palette. */
    fun glassColors(palette: WidgetPalette): WidgetGlassColors =
        if (palette.isNight) {
            WidgetGlassColors(
                isNight = true,
                textPrimary = 0xFFFFFFFF.toInt(),
                textSecondary = 0xE6FFFFFF.toInt(),
                icon = 0xFFFFFFFF.toInt(),
            )
        } else {
            WidgetGlassColors(
                isNight = false,
                textPrimary = LIGHT_ON_SURFACE,
                textSecondary = LIGHT_ON_SURFACE_VARIANT,
                icon = LIGHT_ON_SURFACE,
            )
        }

    /** Icon colour for prev, play/pause and next. */
    fun iconColor(palette: WidgetPalette, isGlass: Boolean): Int =
        if (isGlass) glassColors(palette).icon else palette.accent

    /** Shuffle tint: highlighted when on, otherwise the normal icon colour. */
    fun shuffleColor(palette: WidgetPalette, isGlass: Boolean, shuffleOn: Boolean): Int =
        if (shuffleOn) WidgetPalette.SHUFFLE_ON else iconColor(palette, isGlass)
}

/** Last playback state shown on the widgets, kept so a theme repaint shows the same song. */
data class WidgetSnapshot(
    val hasSong: Boolean,
    val id: Long,
    val title: String,
    val artist: String,
    val path: String,
    val duration: Int,
    val albumId: Long,
    val album: String,
    val isPlaying: Boolean,
    val currentPos: Long,
    val shuffleOn: Boolean,
)
