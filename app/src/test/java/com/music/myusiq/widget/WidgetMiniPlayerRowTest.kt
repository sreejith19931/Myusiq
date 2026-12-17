package com.music.myusiq.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The mini player row must keep its shape in both states it appears (compact
 * and expanded) and in both looks (glass and solid).
 *
 * The check reads the widget layouts: every control is one size on one row, the
 * gap between every pair is the same, the space at both ends is the same, and
 * the row is pinned, so the track text cannot push it off centre.
 */
class WidgetMiniPlayerRowTest {

    private val layoutRoot: File = listOf(
        File("src/main/res/layout"),
        File("app/src/main/res/layout"),
    ).firstOrNull { it.isDirectory }
        ?: error("Cannot find src/main/res/layout from ${File(".").absolutePath}")

    private val androidNs = "http://schemas.android.com/apk/res/android"

    private data class Case(val file: String, val compact: Boolean)

    private val cases = listOf(
        Case("layout_widget_standard.xml", compact = true),
        Case("layout_widget_solid.xml", compact = true),
        Case("layout_widget_expanded.xml", compact = false),
        Case("layout_widget_solid_expanded.xml", compact = false),
    )

    private fun parse(file: String): Element {
        val factory = DocumentBuilderFactory.newInstance()
        // The android:id and layout attributes live in the android namespace.
        factory.isNamespaceAware = true
        val document = factory.newDocumentBuilder().parse(File(layoutRoot, file))
        return document.documentElement
    }

    private fun elements(root: Element): List<Element> {
        val out = ArrayList<Element>()
        val children = root.childNodes
        for (i in 0 until children.length) {
            val element = children.item(i) as? Element ?: continue
            out += element
            out += elements(element)
        }
        return out
    }

    private fun Element.attr(name: String): String {
        val namespaced = getAttributeNS(androidNs, name)
        return if (namespaced.isNotEmpty()) namespaced else getAttribute("android:$name")
    }

    private fun Element.id(): String = attr("id").substringAfter('/')

    private fun Element.dp(name: String): Int {
        val raw = attr(name)
        require(raw.endsWith("dp")) { "${id()} has no dp value for $name: '$raw'" }
        return raw.removeSuffix("dp").trim().toInt()
    }

    private fun row(file: String): Element =
        elements(parse(file)).firstOrNull { it.id() == "widgetControls" }
            ?: error("$file has no widgetControls row")

    private fun controls(file: String): List<Element> {
        val children = row(file).childNodes
        val out = ArrayList<Element>()
        for (i in 0 until children.length) {
            val element = children.item(i) as? Element ?: continue
            out += element
        }
        return out
    }

    @Test
    fun `play, previous and next sit on one row with one height`() {
        cases.forEach { case ->
            val row = row(case.file)
            val buttons = controls(case.file)
            assertEquals("${case.file} row direction", "horizontal", row.attr("orientation"))
            assertTrue("${case.file} needs three controls", buttons.size >= 3)
            val ids = buttons.map { it.id() }
            assertTrue("${case.file} has no play button", ids.contains("widgetBtnPlayPause"))
            assertTrue("${case.file} has no previous button", ids.contains("widgetBtnPrev"))
            assertTrue("${case.file} has no next button", ids.contains("widgetBtnNext"))
            // One height and one width for every control on the row.
            assertEquals(
                "${case.file} heights differ: ${buttons.map { it.dp("layout_height") }}",
                1,
                buttons.map { it.dp("layout_height") }.toSet().size,
            )
            assertEquals(
                "${case.file} widths differ: ${buttons.map { it.dp("layout_width") }}",
                1,
                buttons.map { it.dp("layout_width") }.toSet().size,
            )
        }
    }

    @Test
    fun `the gap between each control is the same`() {
        cases.forEach { case ->
            val buttons = controls(case.file)
            val gaps = buttons.drop(1).map { it.dp("layout_marginStart") }
            assertEquals(
                "${case.file} gaps are not equal: $gaps",
                1,
                gaps.toSet().size,
            )
            val firstStart = buttons.first().attr("layout_marginStart")
            assertTrue(
                "${case.file} first control starts at the row edge, was '$firstStart'",
                firstStart.isEmpty() || firstStart == "0dp",
            )
        }
    }

    @Test
    fun `the space at both ends of the row is the same`() {
        cases.forEach { case ->
            val row = row(case.file)
            val start = row.getAttributeNS(androidNs, "paddingStart")
            val end = row.getAttributeNS(androidNs, "paddingEnd")
            assertEquals("${case.file} start padding", start, end)
        }
    }

    @Test
    fun `every control shares one vertical centre line`() {
        cases.forEach { case ->
            val row = row(case.file)
            val buttons = controls(case.file)
            // One height for all, and the row centres them vertically.
            assertTrue(
                "${case.file} must centre its controls",
                row.getAttributeNS(androidNs, "gravity").contains("center_vertical"),
            )
            val height = buttons.first().dp("layout_height")
            assertEquals("${case.file} row height", height, row.dp("layout_height"))
        }
    }

    @Test
    fun `the track text keeps its space and cannot move the row`() {
        cases.forEach { case ->
            val root = parse(case.file)
            val row = row(case.file)
            val title = elements(root).first { it.id() == "widgetTitle" }
            val artist = elements(root).first { it.id() == "widgetArtist" }
            assertEquals("${case.file} title must stay on one line", "1", title.attr("maxLines"))
            assertEquals("${case.file} artist must stay on one line", "1", artist.attr("maxLines"))
            if (case.compact) {
                // The row is pinned to the end and centred on the bar, and the
                // text is bounded by the row, so it cannot push it.
                assertEquals("${case.file} row must be centred", "true", row.attr("layout_centerVertical"))
                assertEquals("${case.file} row must sit at the end", "true", row.attr("layout_alignParentEnd"))
                val text = elements(root).first { it.id() == "widgetTextContainer" }
                assertEquals("${case.file} text must stop at the row", "@id/widgetControls", text.attr("layout_toStartOf"))
            } else {
                // The row is pinned to the bottom, so a larger font cannot move it.
                assertEquals("${case.file} row must sit at the bottom", "true", row.attr("layout_alignParentBottom"))
                assertEquals("${case.file} row must sit at the end", "true", row.attr("layout_alignParentEnd"))
                assertNotNull("${case.file} needs an info container", elements(root).firstOrNull { it.id() == "widgetInfoContainer" })
            }
        }
    }
}
