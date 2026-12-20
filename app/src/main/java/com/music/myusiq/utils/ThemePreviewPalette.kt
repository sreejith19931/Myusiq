package com.music.myusiq.utils

/** Sample colours painted in one theme preview card. */
data class ThemePreviewPalette(
    val background: Int,
    val surface: Int,
    val accent: Int,
    val text: Int,
) {
    /** True when one of the colours has a pink cast. */
    val hasPinkCast: Boolean
        get() = listOf(background, surface, accent, text).any { ThemeContrast.isPink(it) }
}

/** The Light, Dark and System preview cards use these real sample colours. */
object ThemePreviews {
    val LIGHT = ThemePreviewPalette(
        background = 0xFFFFFFFF.toInt(),
        surface = 0xFFF2F2F2.toInt(),
        accent = 0xFF1F6FEB.toInt(),
        text = 0xFF1A1A1A.toInt(),
    )

    val DARK = ThemePreviewPalette(
        background = 0xFF121212.toInt(),
        surface = 0xFF1E1E1E.toInt(),
        accent = 0xFF8AB4F8.toInt(),
        text = 0xFFF2F2F2.toInt(),
    )
}

/** WCAG contrast rules used by the theme preview check. */
object ThemeContrast {
    const val BODY_MIN = 4.5

    /** Contrast ratio between two colours, from 1.0 to 21.0. */
    fun ratio(foreground: Int, background: Int): Double {
        val a = luminance(foreground)
        val b = luminance(background)
        val lighter = maxOf(a, b)
        val darker = minOf(a, b)
        return (lighter + 0.05) / (darker + 0.05)
    }

    fun meetsBodyText(foreground: Int, background: Int): Boolean =
        ratio(foreground, background) >= BODY_MIN

    /** True when a colour leans pink: red clearly above green and blue. */
    fun isPink(color: Int): Boolean {
        val red = (color shr 16) and 0xFF
        val green = (color shr 8) and 0xFF
        val blue = color and 0xFF
        return red - green >= 40 && red - blue >= 20 && red > 120
    }

    private fun luminance(color: Int): Double {
        fun channel(value: Int): Double {
            val s = value / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        val r = channel((color shr 16) and 0xFF)
        val g = channel((color shr 8) and 0xFF)
        val b = channel(color and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }
}
