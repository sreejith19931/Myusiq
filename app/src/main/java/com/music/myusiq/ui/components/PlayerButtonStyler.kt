package com.music.myusiq.ui.components

import android.content.res.ColorStateList
import android.graphics.Color
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.music.myusiq.utils.ButtonColors
import com.music.myusiq.utils.PageColors
import com.music.myusiq.utils.PlayerButtonColors
import com.music.myusiq.utils.PlayerPageColors

/**
 * The one place that paints the player page controls.
 *
 * Every button, icon button, label and secondary control on the page goes
 * through this class, so all of them take the same cover colour and reach the
 * contrast rule. When the cover changes, or the adaptive colours are switched
 * off, the page builds a new styler and repaints at once; no restart is needed.
 *
 * Text is never a dimmed copy of the page ink: the old 86% copy measured 2.1
 * to 1 on a red cover. The title, the artist and the time labels all get the
 * same full-strength ink that reaches 4.5 to 1.
 */
class PlayerButtonStyler(
    private val useAdaptive: Boolean,
    private val swatch: Int?,
    private val surface: Int,
    private val themeTint: Int,
    private val themeText: Int,
    private val themeIcon: Int,
    private val badgeBackground: Int,
    private val badgeText: Int,
    private val badgeIcon: Int,
) {

    /** Every colour on the page, decided by one shared function. */
    val page: PageColors = PlayerPageColors.colorsFor(
        useAdaptive = useAdaptive,
        swatch = swatch,
        surface = surface,
        themeText = themeText,
        themeIcon = themeIcon,
        themeAccent = themeTint,
        themeBadgeBackground = badgeBackground,
        themeBadgeText = badgeText,
        themeBadgeIcon = badgeIcon,
    )

    private fun colors(
        fill: Boolean = false,
        active: Boolean = false,
        text: Boolean = false,
    ): ButtonColors =
        PlayerButtonColors.colorsFor(
            useAdaptive = useAdaptive,
            swatch = swatch,
            surface = surface,
            themeTint = themeTint,
            fill = fill,
            active = active,
            text = text,
        )

    /** An icon button that keeps the page behind it (previous, next, volume, ...). */
    fun plain(button: MaterialButton) = apply(button, colors())

    /** A button that draws its own filled circle, such as play/pause. */
    fun filled(button: MaterialButton) = apply(button, colors(fill = true))

    /** A button that shows a soft pill while it is switched on (shuffle, repeat, ...). */
    fun toggle(button: MaterialButton, active: Boolean) = apply(button, colors(active = active))

    /** The colour of a plain icon, for an icon that is not a button (3 to 1). */
    fun iconColor(): Int = page.icon

    /** The colour of text that must read on the page (4.5 to 1). */
    fun textColor(): Int = page.text

    /** The colour of the seek bar, the waveform and the progress ring. */
    fun accentColor(): Int = page.accent

    fun icon(view: ImageView) {
        view.imageTintList = ColorStateList.valueOf(iconColor())
    }

    fun label(view: TextView) {
        view.setTextColor(textColor())
    }

    /**
     * The quality badge.
     *
     * The pill keeps its theme surface, because a cover tinted pill sat on the
     * same cover colour and measured 1.64 to 1. The format and bitrate text
     * takes the same cover colour as the other controls, moved until it reads
     * on the badge surface; the theme text colour is the fail-safe.
     */
    fun badge(card: MaterialCardView?, text: TextView?) {
        card?.setCardBackgroundColor(page.badgeBackground)
        card?.strokeColor = ColorUtils.setAlphaComponent(page.badgeIcon, 80)
        text?.setTextColor(badgeInk())
    }

    /** Cover colour for the badge text, checked against the badge surface. */
    private fun badgeInk(): Int {
        val art = swatch
        if (useAdaptive && PlayerButtonColors.isUsable(art)) {
            return PlayerPageColors.readable(
                art!!,
                page.badgeBackground,
                PlayerPageColors.MIN_TEXT_CONTRAST * PlayerButtonColors.SAFETY_MARGIN,
                page.badgeText,
            )
        }
        return page.badgeText
    }

    private fun apply(button: MaterialButton, colors: ButtonColors) {
        val iconTint = ColorStateList.valueOf(colors.icon)
        button.setIconTint(iconTint)
        button.setTextColor(colors.icon)
        button.backgroundTintList = ColorStateList.valueOf(colors.background ?: Color.TRANSPARENT)
    }
}
