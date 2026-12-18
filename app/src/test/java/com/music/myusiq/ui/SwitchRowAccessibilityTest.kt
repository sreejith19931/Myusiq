package com.music.myusiq.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node

/**
 * Checks that every switch row in Settings and Equalizer toggles its switch
 * from the full row and exposes one TalkBack switch control per row.
 */
class SwitchRowAccessibilityTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"
    private val layouts = listOf(
        "fragment_settings_appearance.xml",
        "fragment_settings_audio.xml",
        "fragment_settings_library.xml",
        "fragment_settings_lyrics.xml",
        "fragment_equalizer.xml",
    )

    private fun file(path: String): File {
        val candidates = listOf(File(path), File("../$path"))
        return candidates.firstOrNull { it.exists() } ?: error("Missing file: $path")
    }

    private fun read(path: String): String = file(path).readText().replace("\r\n", "\n")

    private fun layout(name: String): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newDocumentBuilder()
            .parse(file("app/src/main/res/layout/$name"))
            .documentElement
    }

    private fun descendants(node: Element): List<Element> {
        val out = mutableListOf<Element>()
        fun walk(element: Element) {
            var child = element.firstChild
            while (child != null) {
                if (child.nodeType == Node.ELEMENT_NODE) {
                    val elementChild = child as Element
                    out += elementChild
                    walk(elementChild)
                }
                child = child.nextSibling
            }
        }
        walk(node)
        return out
    }

    private fun parentOf(root: Element, target: Element): Element? {
        for (parent in descendants(root)) {
            var child = parent.firstChild
            while (child != null) {
                if (child === target) return parent
                child = child.nextSibling
            }
        }
        return null
    }

    private fun attr(element: Element, name: String): String =
        element.getAttributeNS(androidNs, name)

    private fun idOf(element: Element): String =
        element.getAttributeNS(androidNs, "id")

    @Test
    fun `every switch row in settings and equalizer is clickable and focusable`() {
        var count = 0
        for (name in layouts) {
            val root = layout(name)
            val switches = descendants(root)
                .filter { it.tagName.substringAfterLast('.') == "MaterialSwitch" }
            assertTrue("$name must contain switch rows", switches.isNotEmpty())
            for (switch in switches) {
                val switchId = idOf(switch)
                val row = parentOf(root, switch)
                    ?: error("$name: $switchId has no parent row")
                val rowId = idOf(row)
                assertEquals(
                    "$name: $switchId parent must be a LinearLayout",
                    "LinearLayout",
                    row.tagName.substringAfterLast('.'),
                )
                assertTrue(
                    "$name: $switchId parent must have a row id",
                    rowId.startsWith("@+id/row"),
                )
                assertEquals("$name: $rowId must be clickable", "true", attr(row, "clickable"))
                assertEquals("$name: $rowId must be focusable", "true", attr(row, "focusable"))
                assertEquals(
                    "$name: $rowId must show a ripple",
                    "?attr/selectableItemBackground",
                    attr(row, "background"),
                )
                count++
            }
        }
        assertEquals(27, count)
    }

    @Test
    fun `settings fragments bind switch rows and keep one TalkBack control`() {
        val fragments = listOf(
            "AppearanceSettingsFragment.kt",
            "AudioSettingsFragment.kt",
            "LibrarySettingsFragment.kt",
            "LyricsSettingsFragment.kt",
            "EqualizerFragment.kt",
        )
        for (name in fragments) {
            val source = read("app/src/main/java/com/music/myusiq/ui/$name")
            assertTrue("$name must bind its switch rows", source.contains("bindSwitchRows()"))
        }
        val library = read("app/src/main/java/com/music/myusiq/ui/LibrarySettingsFragment.kt")
        assertTrue(
            "Auto-Improve row must not toggle twice",
            !library.contains("switchAutoImprove.isChecked = !switchAutoImprove.isChecked"),
        )
        val helper = read("app/src/main/java/com/music/myusiq/ui/SwitchRow.kt")
        assertTrue(helper.contains("row.setOnClickListener"))
        assertTrue(helper.contains("toggle()"))
        assertTrue(helper.contains("info.className = \"android.widget.Switch\""))
        assertTrue(helper.contains("info.isCheckable = true"))
        assertTrue(helper.contains("info.isChecked = this@bindClickableRow.isChecked"))
        assertTrue(helper.contains("ACTION_CLICK"))
        assertTrue(helper.contains("IMPORTANT_FOR_ACCESSIBILITY_NO"))
    }
}
