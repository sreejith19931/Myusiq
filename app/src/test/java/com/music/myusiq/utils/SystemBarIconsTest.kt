package com.music.myusiq.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemBarIconsTest {

    @Test
    fun `a near black surface needs light icons`() {
        assertTrue(SystemBarIcons.isDark(0xFF0F172A.toInt())) // midnight palette
        assertTrue(SystemBarIcons.isDark(0xFF000000.toInt()))
        assertTrue(SystemBarIcons.isDark(0xFF1E293B.toInt())) // slate palette
    }

    @Test
    fun `a near white surface needs dark icons`() {
        assertFalse(SystemBarIcons.isDark(0xFFFFFFFF.toInt()))
        assertFalse(SystemBarIcons.isDark(0xFFF7F3FA.toInt()))
        assertTrue(SystemBarIcons.needsDarkIcons(0xFFFFFFFF.toInt()))
        assertTrue(SystemBarIcons.needsDarkIcons(0xFFF7F3FA.toInt()))
    }

    @Test
    fun `a dark blurred player or sheet needs light icons`() {
        assertFalse(SystemBarIcons.needsDarkIcons(0xFF101010.toInt()))
        assertFalse(SystemBarIcons.needsDarkIcons(0xFF232323.toInt()))
    }

    @Test
    fun `sheet dim follows the sheet surface`() {
        assertTrue(SystemBarIcons.dimAmountFor(0xFFF7F3FA.toInt()) < SystemBarIcons.dimAmountFor(0xFF1C1B1F.toInt()))
        assertTrue(SystemBarIcons.dimAmountFor(0xFFF7F3FA.toInt()) in 0.2f..0.45f)
        assertTrue(SystemBarIcons.dimAmountFor(0xFF1C1B1F.toInt()) in 0.5f..0.8f)
    }
}
