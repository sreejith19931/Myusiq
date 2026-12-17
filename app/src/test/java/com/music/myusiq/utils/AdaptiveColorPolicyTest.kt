package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Test

/** Mini-player background follows the visible player surface in both themes. */
class AdaptiveColorPolicyTest {

    private val lightPage = 0xFFF7F3FA.toInt()
    private val darkBlur = 0xFF101010.toInt()
    private val cover = 0xFFAA0000.toInt()

    @Test
    fun `adaptive off uses the light theme surface when no blur covers it`() {
        assertEquals(
            lightPage,
            AdaptiveColorPolicy.miniPlayerTint(lightPage, cover, useAdaptive = false),
        )
    }

    @Test
    fun `adaptive off follows the dark blur surface in the light theme`() {
        assertEquals(
            darkBlur,
            AdaptiveColorPolicy.miniPlayerTint(
                themeSurface = lightPage,
                adaptive = cover,
                useAdaptive = false,
                visibleSurface = darkBlur,
            ),
        )
    }

    @Test
    fun `adaptive on still follows the cover tint`() {
        assertEquals(
            cover,
            AdaptiveColorPolicy.miniPlayerTint(
                themeSurface = lightPage,
                adaptive = cover,
                useAdaptive = true,
                visibleSurface = darkBlur,
            ),
        )
    }
}
