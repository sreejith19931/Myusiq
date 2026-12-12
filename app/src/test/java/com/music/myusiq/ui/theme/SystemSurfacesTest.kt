package com.music.myusiq.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The theme resolution: system light, system dark, explicit light, explicit
 * dark, and a system value that cannot be read.
 */
class SystemSurfacesTest {

    // A phone whose own light theme is a warm off-white, and whose dark theme
    // is a near-black grey. These are the values the platform theme returns.
    private val phoneLight = PlatformSurfaces(
        background = 0xFFF7F7F7.toInt(),
        surface = 0xFFFFFFFF.toInt(),
        onSurface = 0xFF1C1B1F.toInt(),
        onSurfaceVariant = 0xFF49454F.toInt(),
    )

    private val phoneDark = PlatformSurfaces(
        background = 0xFF101010.toInt(),
        surface = 0xFF1A1A1A.toInt(),
        onSurface = 0xFFE3E3E3.toInt(),
        onSurfaceVariant = 0xFFB0B0B0.toInt(),
    )

    @Test
    fun `system light uses the phone's own colours`() {
        val result = SystemSurfaceResolver.resolve("system", systemDark = false, platform = phoneLight)

        assertTrue(result.fromSystem)
        assertEquals(0xFFF7F7F7.toInt(), result.background)
        assertEquals(0xFFFFFFFF.toInt(), result.surface)
        assertEquals(0xFF1C1B1F.toInt(), result.onSurface)
        // Dark text on a light page.
        assertTrue(SystemSurfaceResolver.contrast(result.onSurface, result.background) >= 4.5)
    }

    @Test
    fun `system dark uses the phone's own colours`() {
        val result = SystemSurfaceResolver.resolve("system", systemDark = true, platform = phoneDark)

        assertTrue(result.fromSystem)
        assertEquals(0xFF101010.toInt(), result.background)
        assertEquals(0xFF1A1A1A.toInt(), result.surface)
        assertEquals(0xFFE3E3E3.toInt(), result.onSurface)
        // Light text on a dark page.
        assertTrue(SystemSurfaceResolver.contrast(result.onSurface, result.background) >= 4.5)
    }

    @Test
    fun `explicit light stays neutral white and ignores the phone`() {
        val result = SystemSurfaceResolver.resolve("light", systemDark = true, platform = phoneDark)

        assertFalse(result.fromSystem)
        assertEquals(0xFFFFFFFF.toInt(), result.background)
        assertEquals(0xFFFFFFFF.toInt(), result.surface)
        assertEquals(0xFF1A1A1A.toInt(), result.onSurface)
    }

    @Test
    fun `explicit dark stays a true dark and ignores the phone`() {
        val result = SystemSurfaceResolver.resolve("dark", systemDark = false, platform = phoneLight)

        assertFalse(result.fromSystem)
        assertEquals(0xFF121212.toInt(), result.background)
        assertEquals(0xFF1E1E1E.toInt(), result.surface)
        assertEquals(0xFFE6E6E6.toInt(), result.onSurface)
    }

    @Test
    fun `an unreadable system value falls back to the neutral colours`() {
        val light = SystemSurfaceResolver.resolve("system", systemDark = false, platform = null)
        val dark = SystemSurfaceResolver.resolve("system", systemDark = true, platform = null)

        assertFalse(light.fromSystem)
        assertEquals(SystemSurfaceResolver.NEUTRAL_LIGHT, light)
        assertFalse(dark.fromSystem)
        assertEquals(SystemSurfaceResolver.NEUTRAL_DARK, dark)
    }

    @Test
    fun `a missing background falls back even when other values were read`() {
        val partial = PlatformSurfaces(background = null, surface = 0xFF202020.toInt())

        val result = SystemSurfaceResolver.resolve("system", systemDark = true, platform = partial)

        assertFalse(result.fromSystem)
        assertEquals(SystemSurfaceResolver.NEUTRAL_DARK.background, result.background)
    }

    @Test
    fun `unreadable text on the phone's surface is replaced by a readable one`() {
        // A broken OEM theme: near-white text on a white page.
        val broken = PlatformSurfaces(
            background = 0xFFFFFFFF.toInt(),
            surface = 0xFFFFFFFF.toInt(),
            onSurface = 0xFFF0F0F0.toInt(),
            onSurfaceVariant = 0xFFF5F5F5.toInt(),
        )

        val result = SystemSurfaceResolver.resolve("system", systemDark = false, platform = broken)

        assertTrue(SystemSurfaceResolver.contrast(result.onSurface, result.surface) >= 4.5)
        assertTrue(SystemSurfaceResolver.contrast(result.onSurfaceVariant, result.surface) >= 4.5)
    }

    @Test
    fun `the accent follows the mode and stays readable`() {
        val light = SystemSurfaceResolver.resolve("system", systemDark = false, platform = phoneLight)
        val dark = SystemSurfaceResolver.resolve("system", systemDark = true, platform = phoneDark)

        assertEquals(SystemSurfaceResolver.NEUTRAL_LIGHT.accent, light.accent)
        assertEquals(SystemSurfaceResolver.NEUTRAL_DARK.accent, dark.accent)
        assertTrue(SystemSurfaceResolver.contrast(light.onAccent, light.accent) >= 4.5)
        assertTrue(SystemSurfaceResolver.contrast(dark.accent, dark.background) >= 4.5)
    }

    @Test
    fun `the chip surface sits between the page and the text`() {
        val result = SystemSurfaceResolver.resolve("system", systemDark = false, platform = phoneLight)

        val pageLuminance = SystemSurfaceResolver.luminance(result.background)
        val chipLuminance = SystemSurfaceResolver.luminance(result.surfaceVariant)
        assertTrue(chipLuminance < pageLuminance)
        assertTrue(chipLuminance > SystemSurfaceResolver.luminance(result.onSurface))
    }
}
