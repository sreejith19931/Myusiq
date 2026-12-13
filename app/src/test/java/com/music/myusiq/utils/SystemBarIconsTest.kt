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
    }
}
