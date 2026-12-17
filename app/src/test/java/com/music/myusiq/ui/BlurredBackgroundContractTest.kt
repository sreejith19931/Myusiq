package com.music.myusiq.ui

import com.music.myusiq.utils.AdaptiveColorPolicy
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Regression checks for the immersive blurred album-art background.
 *
 * It must stay on when adaptive colours are off, in every theme and in both
 * the portrait and landscape player layouts.
 */
class BlurredBackgroundContractTest {

    private val player = file("app/src/main/java/com/music/myusiq/ui/PlayerFragment.kt").readText()
    private val animation =
        file("app/src/main/java/com/music/myusiq/ui/AnimationHelper.kt").readText()
    private val policy =
        file("app/src/main/java/com/music/myusiq/utils/AdaptiveColorPolicy.kt").readText()
    private val resRoot = listOf(File("src/main/res"), File("app/src/main/res"))
        .firstOrNull { it.isDirectory }
        ?: error("Cannot find src/main/res from ${File(".").absolutePath}")

    @Test
    fun `cover blur policy does not depend on adaptive colours`() {
        assertTrue(AdaptiveColorPolicy.showCoverBlur(true))
        assertTrue(
            "the blur must stay on when adaptive colours are off",
            AdaptiveColorPolicy.showCoverBlur(true, useAdaptive = false),
        )
        assertTrue(AdaptiveColorPolicy.showCoverBlur(true, useAdaptive = true))
        assertFalse(AdaptiveColorPolicy.showCoverBlur(false))
        assertFalse(AdaptiveColorPolicy.showCoverBlur(false, useAdaptive = false))
        assertFalse(
            "the policy must not combine blur with adaptive colours",
            policy.contains("blurEnabled && useAdaptive"),
        )
    }

    @Test
    fun `blur loader never returns early when adaptive colours are off`() {
        val start = player.indexOf("private fun updateBlurredBackground(")
        val end = player.indexOf("private fun showLyricsPosterGenerator", start)
        assertTrue("updateBlurredBackground is missing", start > 0 && end > start)
        val block = player.substring(start, end)
        assertFalse(
            "the blur loader must not read the adaptive colours setting",
            block.contains("useAlbumArtThemingFlow") || block.contains("useAdaptive"),
        )
        assertTrue("the blur must still load the album art", block.contains("artworkUri"))
        assertTrue("the blur must still use Glide", block.contains("Glide.with"))
    }

    @Test
    fun `adaptive off collector keeps the blurred cover visible`() {
        val start = player.indexOf("themeManager.useAlbumArtThemingFlow.collectLatest { useAdaptive ->")
        assertTrue("adaptive colours collector is missing", start > 0)
        val end = player.indexOf("launch { viewModel.currentPlayingSong", start)
        assertTrue("adaptive colours collector end is missing", end > start)
        val block = player.substring(start, end)
        val offStart = block.indexOf("if (!useAdaptive)")
        val onStart = block.indexOf("} else {", offStart)
        assertTrue("adaptive off branch is missing", offStart >= 0 && onStart > offStart)
        val off = block.substring(offStart, onStart)
        assertTrue(
            "adaptive off must keep the blur view visible with the blur switch",
            off.contains("ivBlurredBackground.isVisible = isBlurredModeCached"),
        )
        assertFalse("adaptive off must not hide the blur view", off.contains("isVisible = false"))
        assertTrue(
            "adaptive off must reload the blurred cover",
            off.contains("updateBlurredBackground("),
        )
        assertFalse(
            "no blur decision may pass the adaptive setting",
            player.contains("showCoverBlur(isBlurredModeCached, useAdaptive") ||
                player.contains("showCoverBlur(useBlurred, useAdaptiveCached)"),
        )
    }

    @Test
    fun `background layers stay on when adaptive colours are off`() {
        val transitionStart = animation.indexOf("fun setTransitionAlpha(")
        assertTrue("setTransitionAlpha is missing", transitionStart > 0)
        val transition = animation.substring(transitionStart)
        assertTrue(
            "cover blur visibility must depend on the blur switch only",
            transition.contains("val coverBlurVisible = isBlurredModeCached"),
        )
        assertFalse(
            "adaptive colours must not hide the cover blur",
            transition.contains("coverBlurVisible = isBlurredModeCached && useAdaptiveColors"),
        )
        assertTrue(
            "the blurred cover keeps its dark base",
            transition.contains("coverBlurVisible -> 0xFF101010.toInt()"),
        )
        val pageBgStart = player.indexOf("private fun playerPageBackgroundColor")
        val pageBgEnd = player.indexOf("private fun isNightMode", pageBgStart)
        assertTrue("playerPageBackgroundColor is missing", pageBgStart > 0 && pageBgEnd > pageBgStart)
        val pageBg = player.substring(pageBgStart, pageBgEnd)
        assertTrue(pageBg.contains("showCoverBlur(isBlurredModeCached)"))
        assertFalse("the page background must not check adaptive colours", pageBg.contains("useAdaptive"))
    }

    @Test
    fun `portrait and landscape player layouts both have the blur and scrim layers`() {
        val layouts = listOf(
            File(resRoot, "layout/fragment_player.xml"),
            File(resRoot, "layout-land/fragment_player.xml"),
        )
        for (layout in layouts) {
            assertTrue("missing player layout ${layout.path}", layout.isFile)
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(layout)
            val nodes = doc.getElementsByTagName("*")
            val ids = LinkedHashSet<String>()
            for (i in 0 until nodes.length) {
                val element = nodes.item(i) as? Element ?: continue
                val id = element.getAttribute("android:id")
                if (id.startsWith("@+id/") || id.startsWith("@id/")) {
                    ids += id.substringAfter("/")
                }
            }
            listOf("playerPageBackground", "ivBlurredBackground", "playerScrim").forEach { id ->
                assertTrue("${layout.name} must have the $id layer", id in ids)
            }
        }
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
}
