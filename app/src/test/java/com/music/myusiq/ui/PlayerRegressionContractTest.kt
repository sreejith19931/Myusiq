package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Contract checks for the 1.9.6 player fixes that must not regress. */
class PlayerRegressionContractTest {

    private val animation =
        file("app/src/main/java/com/music/myusiq/ui/AnimationHelper.kt").readText()
    private val player = file("app/src/main/java/com/music/myusiq/ui/PlayerFragment.kt").readText()

    @Test
    fun `driving mode icon keeps full alpha unlike the faded scaffold`() {
        val start = animation.indexOf("Everything that rides the page fades with it")
        assertTrue("fade list missing", start > 0)
        val end = animation.indexOf("forEach", start)
        val fadeBlock = animation.substring(start, end)
        assertFalse("driving mode is faded twice", fadeBlock.contains("btnDrivingMode"))
        assertTrue(player.contains("buttons.plain(btnDrivingMode)"))
        assertTrue(player.contains("btnDrivingMode.alpha = 1.0f"))
    }

    @Test
    fun `pinned lyric overlay is hidden while the player folds`() {
        assertTrue(player.contains("setPlayerFolding(alpha > 0.001f && alpha < 0.999f)"))
        assertTrue(player.contains("!isPlayerFolding"))
        val foldStart = player.indexOf("private fun setPlayerFolding")
        assertTrue("setPlayerFolding missing", foldStart > 0)
        val foldBlock = player.substring(foldStart, (foldStart + 500).coerceAtMost(player.length))
        assertTrue(foldBlock.contains("tvLyricOverlay.isVisible = false"))
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
}
