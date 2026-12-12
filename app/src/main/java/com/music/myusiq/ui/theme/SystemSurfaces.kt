package com.music.myusiq.ui.theme

/**
 * The colours the app paints its surfaces with.
 *
 * [fromSystem] is true when the values came from the phone's own theme. It is
 * false when the app fell back to its neutral colours because the phone's
 * values could not be read.
 */
data class SystemSurfaces(
    val background: Int,
    val surface: Int,
    val surfaceVariant: Int,
    val onSurface: Int,
    val onSurfaceVariant: Int,
    val outline: Int,
    val outlineVariant: Int,
    /** The app accent, kept for buttons, the selected chip and highlights. */
    val accent: Int,
    val onAccent: Int,
    val accentContainer: Int,
    val fromSystem: Boolean,
)

/**
 * The values read from the phone's own theme. A null field could not be read,
 * and the resolver then uses the app's neutral colour for that role.
 */
data class PlatformSurfaces(
    val background: Int? = null,
    val surface: Int? = null,
    val onSurface: Int? = null,
    val onSurfaceVariant: Int? = null,
    val outline: Int? = null,
    val outlineVariant: Int? = null,
)

/**
 * Turns the theme choice and the phone's own colours into the colours to paint.
 *
 * No Android calls live here, so the whole decision is unit tested: system
 * light, system dark, explicit light, explicit dark, and an unreadable system
 * value.
 */
object SystemSurfaceResolver {

    /** The app's own light theme: neutral white, no colour cast. */
    val NEUTRAL_LIGHT = SystemSurfaces(
        background = 0xFFFFFFFF.toInt(),
        surface = 0xFFFFFFFF.toInt(),
        surfaceVariant = 0xFFE9E9E9.toInt(),
        onSurface = 0xFF1A1A1A.toInt(),
        onSurfaceVariant = 0xFF4A4A4A.toInt(),
        outline = 0xFF7A7A7A.toInt(),
        outlineVariant = 0xFFC8C8C8.toInt(),
        accent = 0xFF0B57D0.toInt(),
        onAccent = 0xFFFFFFFF.toInt(),
        accentContainer = 0xFFD6E2FF.toInt(),
        fromSystem = false,
    )

    /** The app's own dark theme: a true dark, neutral grey steps. */
    val NEUTRAL_DARK = SystemSurfaces(
        background = 0xFF121212.toInt(),
        surface = 0xFF1E1E1E.toInt(),
        surfaceVariant = 0xFF2A2A2A.toInt(),
        onSurface = 0xFFE6E6E6.toInt(),
        onSurfaceVariant = 0xFFB0B0B0.toInt(),
        outline = 0xFF8A8A8A.toInt(),
        outlineVariant = 0xFF3A3A3A.toInt(),
        accent = 0xFFA8C7FA.toInt(),
        onAccent = 0xFF062E6F.toInt(),
        accentContainer = 0xFF0842A0.toInt(),
        fromSystem = false,
    )

    /** The smallest contrast ratio that still reads as normal body text. */
    const val MIN_TEXT_CONTRAST = 4.5

    /**
     * @param mode "light", "dark" or "system".
     * @param systemDark true when the phone itself is in dark mode.
     * @param platform the colours read from the phone's theme, or null when the
     *   read failed.
     */
    fun resolve(mode: String, systemDark: Boolean, platform: PlatformSurfaces?): SystemSurfaces {
        when (mode) {
            "light" -> return NEUTRAL_LIGHT
            "dark" -> return NEUTRAL_DARK
        }

        val fallback = if (systemDark) NEUTRAL_DARK else NEUTRAL_LIGHT
        val background = platform?.background ?: return fallback
        val surface = platform.surface ?: background

        // The phone's own text colours are readable on its own background, but
        // an OEM theme can return a pair that is not. Keep the text readable.
        val onSurface = readable(platform.onSurface ?: fallback.onSurface, surface)
        val onSurfaceVariant = readable(platform.onSurfaceVariant ?: fallback.onSurfaceVariant, surface)

        return SystemSurfaces(
            background = background,
            surface = surface,
            surfaceVariant = mix(background, onSurface, 0.08),
            onSurface = onSurface,
            onSurfaceVariant = onSurfaceVariant,
            outline = platform.outline ?: fallback.outline,
            outlineVariant = platform.outlineVariant ?: fallback.outlineVariant,
            // The accent is the app's own, and it follows the mode so it stays
            // readable: a dark blue on a light page, a light blue on a dark one.
            accent = fallback.accent,
            onAccent = fallback.onAccent,
            accentContainer = fallback.accentContainer,
            fromSystem = true,
        )
    }

    /** Returns [text] when it reads on [background], else a safe dark or light. */
    fun readable(text: Int, background: Int): Int {
        if (contrast(text, background) >= MIN_TEXT_CONTRAST) return text
        return if (luminance(background) > 0.5) 0xFF1A1A1A.toInt() else 0xFFF2F2F2.toInt()
    }

    /** WCAG contrast ratio between two opaque colours, from 1.0 to 21.0. */
    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        val lighter = if (la > lb) la else lb
        val darker = if (la > lb) lb else la
        return (lighter + 0.05) / (darker + 0.05)
    }

    /** WCAG relative luminance of an opaque colour, from 0.0 to 1.0. */
    fun luminance(color: Int): Double {
        val r = linear(red(color) / 255.0)
        val g = linear(green(color) / 255.0)
        val b = linear(blue(color) / 255.0)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /** Blends [over] onto [under] by [amount] (0.0 keeps under, 1.0 keeps over). */
    fun mix(under: Int, over: Int, amount: Double): Int {
        val t = amount.coerceIn(0.0, 1.0)
        val r = (red(under) + (red(over) - red(under)) * t).toInt().coerceIn(0, 255)
        val g = (green(under) + (green(over) - green(under)) * t).toInt().coerceIn(0, 255)
        val b = (blue(under) + (blue(over) - blue(under)) * t).toInt().coerceIn(0, 255)
        return argb(255, r, g, b)
    }

    private fun linear(channel: Double): Double =
        if (channel <= 0.03928) channel / 12.92 else Math.pow((channel + 0.055) / 1.055, 2.4)

    fun red(color: Int): Int = (color shr 16) and 0xFF
    fun green(color: Int): Int = (color shr 8) and 0xFF
    fun blue(color: Int): Int = color and 0xFF

    fun argb(alpha: Int, red: Int, green: Int, blue: Int): Int =
        ((alpha and 0xFF) shl 24) or ((red and 0xFF) shl 16) or ((green and 0xFF) shl 8) or (blue and 0xFF)
}
