package com.music.myusiq.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node

/**
 * Layout structure checks for the 2.0.7 rows. A MaterialCardView is a
 * FrameLayout, so two direct children are drawn on top of each other. Each
 * row must sit in its own slot inside a vertical container.
 */
class LayoutOverlapTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"

    private fun layout(name: String): Element {
        val candidates = listOf(
            File("app/src/main/res/layout/$name"),
            File("../app/src/main/res/layout/$name"),
        )
        val file = candidates.firstOrNull { it.exists() } ?: error("Missing layout: $name")
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun elementChildren(node: Element): List<Element> {
        val out = mutableListOf<Element>()
        var child = node.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE) out += child as Element
            child = child.nextSibling
        }
        return out
    }

    private fun descendants(node: Element): List<Element> {
        val out = mutableListOf<Element>()
        elementChildren(node).forEach { child ->
            out += child
            out += descendants(child)
        }
        return out
    }

    private fun idOf(element: Element): String? =
        element.getAttributeNS(androidNs, "id").takeIf { it.isNotEmpty() }

    private fun attr(element: Element, name: String): String =
        element.getAttributeNS(androidNs, name)

    private fun isFrameContainer(element: Element): Boolean {
        val name = element.tagName.substringAfterLast('.')
        return name == "FrameLayout" || name == "MaterialCardView" || name == "CardView"
    }

    private fun byId(root: Element, id: String): Element =
        descendants(root).singleOrNull { idOf(it) == "@+id/$id" }
            ?: error("Missing @+id/$id")

    private fun parentIn(root: Element, target: Element): Element? =
        descendants(root).firstOrNull { target in elementChildren(it) }

    private fun ancestorCard(root: Element, target: Element): Element? {
        var parent = parentIn(root, target)
        while (parent != null) {
            if (isFrameContainer(parent)) return parent
            parent = parentIn(root, parent)
        }
        return null
    }

    @Test
    fun `look and feel typography card stacks both rows vertically`() {
        val root = layout("fragment_settings_appearance.xml")
        val typographySwitch = byId(root, "switchAppTypography")
        val skipRow = byId(root, "rowSkipTips")
        val skipSwitch = byId(root, "switchSkipTips")

        val typographyRow = byId(root, "rowAppTypography")
        val card = ancestorCard(root, typographyRow)
            ?: error("Typography row must sit in a card")
        assertEquals("Skip tips row must be in the same card", card, ancestorCard(root, skipRow))

        // A FrameLayout draws direct children on top of each other. The card
        // must hold one vertical stack, and that stack must hold both rows.
        val cardChildren = elementChildren(card)
        assertEquals("A card must have exactly one direct child", 1, cardChildren.size)
        val stack = cardChildren.single()
        assertEquals("LinearLayout", stack.tagName.substringAfterLast('.'))
        assertEquals("vertical", attr(stack, "orientation"))

        val stackChildren = elementChildren(stack)
        val typographyIndex = stackChildren.indexOf(typographyRow)
        val skipIndex = stackChildren.indexOf(skipRow)
        assertTrue("Typography row must be a direct child of the stack", typographyIndex >= 0)
        assertTrue("Skip tips row must be a direct child of the stack", skipIndex >= 0)
        assertTrue("Skip tips row must come after App Typography", skipIndex > typographyIndex)
        assertEquals("Skip tips switch must sit in its own row", skipRow, parentIn(root, skipSwitch))

        val between = stackChildren.subList(typographyIndex + 1, skipIndex)
        assertTrue(
            "A 1dp divider must sit between the two rows",
            between.any {
                it.tagName.substringAfterLast('.') == "View" &&
                    attr(it, "layout_height") == "1dp"
            },
        )

        // The normal row height, padding and orientation stay the same in both themes.
        for (row in listOf(typographyRow, skipRow)) {
            assertEquals("horizontal", attr(row, "orientation"))
            assertEquals("match_parent", attr(row, "layout_width"))
            assertEquals("wrap_content", attr(row, "layout_height"))
            assertEquals("12dp", attr(row, "padding"))
        }
    }

    @Test
    fun `rows added in 2_0_7 are not direct children of a FrameLayout`() {
        // Every row or row block added or changed in 2.0.7 must live inside a
        // LinearLayout, never beside a sibling in a FrameLayout/card.
        val changed = mapOf(
            "fragment_settings_appearance.xml" to listOf("rowAppTypography", "rowSkipTips", "switchSkipTips"),
            "fragment_equalizer.xml" to listOf("tvActiveEqPreset"),
            "fragment_settings_maintenance.xml" to listOf("backupStatusCard"),
            "dialog_page_guide.xml" to listOf("btnGuideSkipTips"),
            "dialog_changelog.xml" to listOf("btnChangelogSkipTips"),
            "dialog_sleep_timer.xml" to listOf("tvSleepTimerCountdown"),
        )
        for ((layoutName, ids) in changed) {
            val root = layout(layoutName)
            for (id in ids) {
                val element = byId(root, id)
                val parent = parentIn(root, element)
                assertNotNull("$layoutName: @id/$id must have a parent", parent)
                assertTrue(
                    "$layoutName: @id/$id must not be a direct child of ${parent!!.tagName}",
                    !isFrameContainer(parent),
                )
                val parentName = parent.tagName.substringAfterLast('.')
                assertEquals(
                    "$layoutName: @id/$id parent must be a LinearLayout",
                    "LinearLayout",
                    parentName,
                )
                assertTrue(
                    "$layoutName: @id/$id parent must set an orientation",
                    attr(parent, "orientation") in listOf("vertical", "horizontal"),
                )
            }
        }

        // The backup status card added in 2.0.7 also stacks its children.
        val maintenanceRoot = layout("fragment_settings_maintenance.xml")
        val backupCard = byId(maintenanceRoot, "backupStatusCard")
        assertTrue(isFrameContainer(backupCard))
        val backupChildren = elementChildren(backupCard)
        assertEquals("Backup status card must have exactly one direct child", 1, backupChildren.size)
        assertEquals("vertical", attr(backupChildren.single(), "orientation"))

        // The Sleep Timer sheet added a ScrollView wrapper; a ScrollView also
        // holds one child, and that child must stack the timer controls.
        val timerRoot = layout("dialog_sleep_timer.xml")
        assertEquals("ScrollView", timerRoot.tagName.substringAfterLast('.'))
        val scrollChildren = elementChildren(timerRoot)
        assertEquals("ScrollView must have exactly one direct child", 1, scrollChildren.size)
        assertEquals("LinearLayout", scrollChildren.single().tagName.substringAfterLast('.'))
        assertEquals("vertical", attr(scrollChildren.single(), "orientation"))
    }
}
