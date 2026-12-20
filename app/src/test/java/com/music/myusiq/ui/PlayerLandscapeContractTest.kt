package com.music.myusiq.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The player page has a separate landscape layout. It once missed most of the
 * tools that portrait had (Cast, lyric tools, sleep timer, poster, help), so
 * those buttons vanished on rotate. Both layouts must now carry the same
 * tools, and anything that only exists in portrait must be read null-safely.
 */
class PlayerLandscapeContractTest {

    private val resRoot = listOf(File("src/main/res"), File("app/src/main/res"))
        .firstOrNull { it.isDirectory }
        ?: error("Cannot find src/main/res from ${File(".").absolutePath}")

    private val portraitFile = File(resRoot, "layout/fragment_player.xml")
    private val landscapeFile = File(resRoot, "layout-land/fragment_player.xml")
    private val fragmentFile = listOf(
        File("src/main/java/com/music/myusiq/ui/PlayerFragment.kt"),
        File("app/src/main/java/com/music/myusiq/ui/PlayerFragment.kt"),
    ).first { it.exists() }

    private fun ids(file: File): Set<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("*")
        val result = LinkedHashSet<String>()
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as? Element ?: continue
            val id = element.getAttribute("android:id")
            if (id.startsWith("@+id/") || id.startsWith("@id/")) {
                result += id.substringAfter("/")
            }
        }
        return result
    }

    @Test
    fun `landscape player keeps every tool from portrait`() {
        val portrait = ids(portraitFile)
        val landscape = ids(landscapeFile)
        val tools = listOf(
            "mediaRouteButton", "btnPlayerHelp", "btnLyricsTransliterate", "btnLyricsEdit",
            "btnLyricsResetSearch", "btnLyricsPoster", "btnLyricsMinus", "btnLyricsPlus",
            "tvLyricsOffset", "layoutSuggestionBanner", "btnSleepTimer", "tvSleepTimerStatus",
            "btnDrivingMode", "btnPlaybackSpeed", "btnFavorite", "btnEqToggle",
        )
        for (tool in tools) {
            assertTrue("portrait layout lost $tool", tool in portrait)
            assertTrue("landscape layout lost $tool", tool in landscape)
        }
        val missingFromLandscape = (portrait intersect landscape).size
        assertTrue("the layouts share too few views ($missingFromLandscape)", missingFromLandscape >= 50)
    }

    @Test
    fun `portrait-only views are read null-safely`() {
        val portraitOnly = ids(portraitFile) - ids(landscapeFile)
        val source = fragmentFile.readLines()
        assertTrue("expected a portrait-only quality badge", "tvAudioQualityBadge" in portraitOnly)
        for (id in portraitOnly) {
            val refs = source.filter { it.contains("R.id.$id") && !it.trimStart().startsWith("//") }
            for (line in refs) {
                assertTrue(
                    "portrait-only view $id needs a null-safe lookup: ${line.trim()}",
                    line.contains("?.") || line.contains("findViewById") && line.contains("?."),
                )
            }
        }
    }

    @Test
    fun `the player fragment binds every shared tool`() {
        val shared = ids(portraitFile) intersect ids(landscapeFile)
        val source = fragmentFile.readText()
        listOf(
            "mediaRouteButton", "btnPlayerHelp", "btnLyricsTransliterate", "btnLyricsEdit",
            "btnLyricsResetSearch", "btnLyricsPoster", "tvLyricsOffset", "btnSleepTimer",
        ).forEach { id ->
            assertTrue("${id} must be shared by both layouts", id in shared)
            assertTrue("PlayerFragment must bind $id", source.contains("R.id.$id"))
        }
    }
}
