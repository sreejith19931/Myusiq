package com.music.myusiq.utils

/**
 * Every colour on the player page: the title, the artist, the time labels, the
 * icons, the seek bar accent and the quality badge.
 *
 * The page keeps taking its colour from the album art, but a tint is only used
 * when it reaches the ratio it needs against the colour that is really behind
 * it. The cover's hue is kept and its lightness is moved until the ratio is
 * met. When no tint can pass, the theme colour is used. The badge keeps its
 * theme pill and takes the cover tint on its text and icon, checked against
 * that pill.
 */
data class PageColors(
    /** Normal text (title, artist, time), at least 4.5 to 1 on the page. */
    val text: Int,
    /** Secondary text, the same ink at full strength, never a dimmed copy. */
    val secondary: Int,
    /** Icons and the drag handle, at least 3 to 1 on the page. */
    val icon: Int,
    /** Seek bar, waveform and progress ring, at least 3 to 1 on the page. */
    val accent: Int,
    val badgeBackground: Int,
    val badgeText: Int,
    val badgeIcon: Int,
    /** True when the colours come from the cover, false for the theme colours. */
    val tinted: Boolean,
    /** True when no tint could pass and the theme colours are used. */
    val usedFallback: Boolean,
)

/**
 * The three colours of the karaoke sweep in the lyrics.
 *
 * [sung] is the part that the sweep has already covered, [unsung] is the rest
 * of the line, and [highlight] is the glow that moves with the sweep edge.
 * Each one reaches the ratio it needs for its size.
 */
data class LyricsColors(
    val sung: Int,
    val unsung: Int,
    val highlight: Int,
    val tinted: Boolean,
    val usedFallback: Boolean,
)

/**
 * The one function that answers every colour on the player page.
 *
 * No screen picks a tint by hand: the fragment passes the cover swatch, the
 * surface behind the controls and the theme colours, and this decides each ink.
 */
object PlayerPageColors {

    const val MIN_TEXT_CONTRAST = PlayerButtonColors.MIN_TEXT_CONTRAST
    const val MIN_ICON_CONTRAST = PlayerButtonColors.MIN_ICON_CONTRAST

    /**
     * The colours for one page.
     *
     * - Adaptive off: every colour is a theme colour, including the title and
     *   the artist, so switching the setting clears the tint at once.
     * - Adaptive on: the ink is the cover colour moved until it passes. A grey,
     *   black or white cover gives no usable tint, so the theme colours are
     *   used and [PageColors.usedFallback] is true.
     * - The badge keeps its theme surface; its text and icon take the cover
     *   colour moved until they read on that surface, with the theme colours as
     *   the fail-safe. With adaptive off the badge uses the theme colours.
     */
    fun colorsFor(
        useAdaptive: Boolean,
        swatch: Int?,
        surface: Int,
        themeText: Int,
        themeIcon: Int,
        themeAccent: Int,
        themeBadgeBackground: Int,
        themeBadgeText: Int,
        themeBadgeIcon: Int,
        minTextContrast: Double = MIN_TEXT_CONTRAST,
    ): PageColors {
        val theme = PageColors(
            text = themeText,
            secondary = themeText,
            icon = themeIcon,
            accent = themeAccent,
            badgeBackground = themeBadgeBackground,
            badgeText = themeBadgeText,
            badgeIcon = themeBadgeIcon,
            tinted = false,
            usedFallback = false,
        )
        // Every ratio is chosen with headroom, because a phone reads a glyph a
        // little darker than the colour it was painted with.
        val textTarget = minTextContrast * PlayerButtonColors.SAFETY_MARGIN
        val iconTarget = MIN_ICON_CONTRAST * PlayerButtonColors.SAFETY_MARGIN

        if (!useAdaptive) {
            // Adaptive colours only decide whether the cover tints the page.
            // The theme ink still has to read on the surface that is really
            // painted: a dark blurred player needs light ink in Light too.
            val text = themeOrInk(themeText, surface, textTarget)
            val icon = themeOrInk(themeIcon, surface, iconTarget)
            return theme.copy(
                text = text,
                secondary = text,
                icon = icon,
                accent = themeOrInk(themeAccent, surface, iconTarget),
            )
        }

        val art = swatch?.takeIf { PlayerButtonColors.isUsable(it) }
        if (art == null) {
            // No tint is possible, so the theme colours are used. They are still
            // checked: a theme ink that misses on this surface becomes black or
            // white instead of an unreadable label.
            val text = themeOrInk(themeText, surface, textTarget)
            val icon = themeOrInk(themeIcon, surface, iconTarget)
            return theme.copy(
                text = text,
                secondary = text,
                icon = icon,
                accent = themeOrInk(themeAccent, surface, iconTarget),
                usedFallback = true,
            )
        }

        val text = choose(art, surface, textTarget, themeText)
        val icon = choose(art, surface, iconTarget, themeIcon)
        // The format and bitrate badge sits on its own pill, so its ink is
        // checked against that pill with the same readable-colour helper as
        // the rest of the page.
        val badgeText = choose(art, themeBadgeBackground, textTarget, themeBadgeText)
        val badgeIcon = choose(art, themeBadgeBackground, iconTarget, themeBadgeIcon)

        return PageColors(
            text = text.colour,
            secondary = text.colour,
            icon = icon.colour,
            accent = icon.colour,
            badgeBackground = themeBadgeBackground,
            badgeText = badgeText.colour,
            badgeIcon = badgeIcon.colour,
            tinted = true,
            usedFallback = text.fallback || icon.fallback ||
                badgeText.fallback || badgeIcon.fallback,
        )
    }

    /** The tinted colour that reaches [minRatio]; else [theme], else black or white. */
    fun readable(swatch: Int, surface: Int, minRatio: Double, theme: Int): Int =
        choose(swatch, surface, minRatio, theme).colour

    /**
     * The three lyrics sweep colours, decided by the same [colorsFor] function
     * as the player controls, so the sweep takes the album art colour and still
     * reaches the ratio. With the adaptive colours off every colour is a theme
     * colour, so the sweep clears at once.
     *
     * [largeText] asks for 3 to 1 instead of 4.5 to 1, the rule for large words.
     */
    fun lyricsFor(
        useAdaptive: Boolean,
        swatch: Int?,
        surface: Int,
        themeSung: Int,
        themeUnsung: Int,
        largeText: Boolean = false,
    ): LyricsColors {
        val ratio = (if (largeText) MIN_ICON_CONTRAST else MIN_TEXT_CONTRAST) *
            PlayerButtonColors.SAFETY_MARGIN
        val sungPage = colorsFor(
            useAdaptive = useAdaptive,
            swatch = swatch,
            surface = surface,
            themeText = themeSung,
            themeIcon = themeSung,
            themeAccent = themeSung,
            themeBadgeBackground = themeSung,
            themeBadgeText = themeSung,
            themeBadgeIcon = themeSung,
            minTextContrast = ratio,
        )
        // The not-yet-sung words use the theme ink, checked against the same
        // surface as the rest of the page, with adaptive colours on or off.
        val unsung = themeOrInk(themeUnsung, surface, ratio)
        return LyricsColors(
            sung = sungPage.text,
            unsung = unsung,
            highlight = sungPage.icon,
            tinted = sungPage.tinted,
            usedFallback = sungPage.usedFallback,
        )
    }

    private fun choose(swatch: Int, surface: Int, minRatio: Double, theme: Int): Choice {
        val tinted = PlayerButtonColors.ensureContrast(swatch, surface, minRatio)
        if (tinted != null) return Choice(tinted, fallback = false)
        // Fail safe: a colour that cannot be made to read is not used.
        return Choice(themeOrInk(theme, surface, minRatio), fallback = true)
    }

    private fun themeOrInk(theme: Int, surface: Int, minRatio: Double): Int =
        if (PlayerButtonColors.contrastRatio(theme, surface) >= minRatio) {
            theme
        } else {
            PlayerButtonColors.inkFor(surface, minRatio)
        }

    private data class Choice(val colour: Int, val fallback: Boolean)
}
