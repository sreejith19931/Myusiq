package com.music.myusiq.utils

import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The format and bitrate text on the player page (for example
 * "MPEG · 320 kbps") takes the album art colour like the other player buttons
 * and stays readable on the badge pill. With adaptive colours off it returns
 * to the theme colour.
 */
class PlayerQualityBadgeColorTest {

    private val themeText = 0xFFE6E1E5.toInt()
    private val themeIcon = 0xFFCAC4D0.toInt()
    private val themeAccent = 0xFFD0BCFF.toInt()
    private val themeBadgeText = 0xFFE6E1E5.toInt()
    private val themeBadgeIcon = 0xFFCAC4D0.toInt()
    private val lightPill = 0xFFE5EDEE.toInt()
    private val darkPill = 0xFF161F1F.toInt()
    private val pills = listOf(lightPill, darkPill)
    private val covers = listOf(
        0xFFFF0000.toInt(), // red
        0xFF0000FF.toInt(), // blue
        0xFF00A651.toInt(), // green
        0xFFFFFF00.toInt(), // yellow
        0xFFFFC0CB.toInt(), // pale pink
        0xFF1B2A4A.toInt(), // deep navy
        0xFFD84315.toInt(), // vivid orange
        0xFF00BCD4.toInt(), // cyan
        0xFFFF00FF.toInt(), // magenta
        0xFF6D4C41.toInt(), // brown
    )

    private fun badgeFor(cover: Int, pill: Int, adaptive: Boolean = true): PageColors =
        PlayerPageColors.colorsFor(
            useAdaptive = adaptive,
            swatch = cover,
            surface = pill,
            themeText = themeText,
            themeIcon = themeIcon,
            themeAccent = themeAccent,
            themeBadgeBackground = pill,
            themeBadgeText = themeBadgeText,
            themeBadgeIcon = themeBadgeIcon,
        )

    private fun hex(color: Int): String = String.format("%08X", color)

    private fun hueGap(a: Int, b: Int): Float {
        val gap = abs(PlayerButtonColors.hue(a) - PlayerButtonColors.hue(b))
        return minOf(gap, 360f - gap)
    }

    @Test
    fun `the bitrate and kbps text takes the album art colour`() {
        covers.forEach { cover ->
            pills.forEach { pill ->
                val page = badgeFor(cover, pill)
                assertEquals("the badge keeps its theme pill", pill, page.badgeBackground)
                assertTrue(
                    "badge text for cover ${hex(cover)} on ${hex(pill)} must take the cover tint",
                    page.badgeText != themeBadgeText,
                )
                assertTrue(
                    "badge icon for cover ${hex(cover)} on ${hex(pill)} must take the cover tint",
                    page.badgeIcon != themeBadgeIcon,
                )
                assertTrue(
                    "badge text ${hex(page.badgeText)} lost the cover hue",
                    hueGap(cover, page.badgeText) <= 20f,
                )
                assertTrue(
                    "badge icon ${hex(page.badgeIcon)} lost the cover hue",
                    hueGap(cover, page.badgeIcon) <= 20f,
                )
            }
        }
    }

    @Test
    fun `the bitrate and kbps text stays readable on every artwork`() {
        covers.forEach { cover ->
            pills.forEach { pill ->
                val page = badgeFor(cover, pill)
                val textRatio =
                    PlayerButtonColors.contrastRatio(page.badgeText, page.badgeBackground)
                assertTrue(
                    "text ${hex(page.badgeText)} on pill ${hex(pill)} for cover " +
                        "${hex(cover)} gave $textRatio",
                    textRatio >= PlayerButtonColors.MIN_TEXT_CONTRAST *
                        PlayerButtonColors.SAFETY_MARGIN - 0.01,
                )
                val iconRatio =
                    PlayerButtonColors.contrastRatio(page.badgeIcon, page.badgeBackground)
                assertTrue(
                    "icon ${hex(page.badgeIcon)} on pill ${hex(pill)} for cover " +
                        "${hex(cover)} gave $iconRatio",
                    iconRatio >= PlayerButtonColors.MIN_ICON_CONTRAST *
                        PlayerButtonColors.SAFETY_MARGIN - 0.01,
                )
            }
        }
    }

    @Test
    fun `with adaptive colours off the badge returns to the theme colours at once`() {
        covers.forEach { cover ->
            pills.forEach { pill ->
                val page = badgeFor(cover, pill, adaptive = false)
                assertEquals(themeBadgeText, page.badgeText)
                assertEquals(themeBadgeIcon, page.badgeIcon)
                assertEquals(pill, page.badgeBackground)
                assertFalse(page.tinted)
            }
        }
    }

    @Test
    fun `a grey black or white cover badge falls back to the theme text colour`() {
        listOf(0xFF808080.toInt(), 0xFF000000.toInt(), 0xFFFFFFFF.toInt()).forEach { cover ->
            val page = badgeFor(cover, darkPill)
            assertEquals(themeBadgeText, page.badgeText)
            assertEquals(themeBadgeIcon, page.badgeIcon)
            assertEquals(darkPill, page.badgeBackground)
        }
    }

    @Test
    fun `the player paints the badge text and icon from the shared styler`() {
        val player = read("app/src/main/java/com/music/myusiq/ui/PlayerFragment.kt")
        val styler = read("app/src/main/java/com/music/myusiq/ui/components/PlayerButtonStyler.kt")
        val animation = read("app/src/main/java/com/music/myusiq/ui/AnimationHelper.kt")

        assertTrue(player.contains("buttons.badge(cardQualityBadge, tvQualityText)"))
        assertTrue(player.contains("buttons.badgeIcon(it)"))
        assertFalse(
            "the badge icon must not fall back to the theme primary colour",
            player.contains(
                "R.id.ivAudioQualityIcon)?.imageTintList =\n" +
                    "                ColorStateList.valueOf(colorPrimary)",
            ),
        )
        assertFalse("the badge must use the shared page ink", styler.contains("badgeInk"))
        assertTrue(styler.contains("text?.setTextColor(page.badgeText)"))
        assertTrue(styler.contains("view.imageTintList = ColorStateList.valueOf(page.badgeIcon)"))
        assertTrue(
            "the badge reaches full strength when the player is open",
            animation.contains("val badgeAlpha = ((offset - 0.2f) / 0.8f).coerceIn(0f, 1f)"),
        )
        assertTrue(
            animation.contains(
                "if (id == R.id.tvAudioQualityBadge) badgeAlpha else scaffoldAlpha",
            ),
        )
    }

    private fun read(path: String): String {
        val candidates = listOf(File(path), File(path.removePrefix("app/")), File("../$path"))
        val file = candidates.firstOrNull { it.exists() } ?: error("missing file: $path")
        return file.readText().replace("\r\n", "\n")
    }
}
