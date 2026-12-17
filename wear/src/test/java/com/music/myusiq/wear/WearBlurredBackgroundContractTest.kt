package com.music.myusiq.wear

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The watch player keeps its blurred, darkened cover backdrop. */
class WearBlurredBackgroundContractTest {

    private val screen = listOf(
        File("src/main/java/com/music/myusiq/wear/ui/WearNowPlayingScreen.kt"),
        File("wear/src/main/java/com/music/myusiq/wear/ui/WearNowPlayingScreen.kt"),
    ).firstOrNull { it.exists() }?.readText()
        ?: error("Cannot find WearNowPlayingScreen.kt from ${File(".").absolutePath}")

    @Test
    fun `watch player always paints the blurred cover behind the controls`() {
        val start = screen.indexOf("val background = artwork")
        assertTrue("watch blurred background block is missing", start > 0)
        val block = screen.substring(start)
        assertTrue("blur layer must use the cover bitmap", block.contains("if (background != null)"))
        assertTrue("blur layer must blur the cover", block.contains(".blur(32.dp"))
        assertTrue(
            "blur layer must have a dark scrim",
            block.contains("Color.Black.copy(alpha = 0.5f)"),
        )
        assertFalse(
            "the watch blur must not depend on adaptive colours",
            block.contains("adaptive") || block.contains("Adaptive"),
        )
    }
}
