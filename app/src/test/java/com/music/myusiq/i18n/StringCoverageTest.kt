package com.music.myusiq.i18n

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every shipped string must exist in Hindi, Tamil and Malayalam.
 *
 * The check reads the resource XML files directly, so it also covers the
 * strings that are split over several files. Strings marked
 * `translatable="false"` are not required. Every file in `values/` is read,
 * including the turn 4 files.
 */
class StringCoverageTest {

    private data class Entry(
        val formats: Set<String>,
        val quantities: Set<String>,
        val text: String,
    )

    private val resRoot: File = listOf(
        File("src/main/res"),
        File("app/src/main/res"),
    ).firstOrNull { it.isDirectory }
        ?: error("Cannot find src/main/res from ${File(".").absolutePath}")

    private val baseDir = File(resRoot, "values")
    private val locales = listOf("hi", "ta", "ml")

    private fun readFile(file: File): Map<String, Entry> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val result = LinkedHashMap<String, Entry>()
        val nodes = doc.documentElement.childNodes
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as? Element ?: continue
            val tag = element.tagName
            if (tag != "string" && tag != "plurals") continue
            if (element.getAttribute("translatable") == "false") continue
            val name = element.getAttribute("name")
            val formats = LinkedHashSet<String>()
            val quantities = LinkedHashSet<String>()
            val texts = StringBuilder()
            if (tag == "string") {
                formats += formatSpecifiers(element.textContent)
                texts.append(element.textContent)
            } else {
                val items = element.childNodes
                for (j in 0 until items.length) {
                    val item = items.item(j) as? Element ?: continue
                    if (item.tagName != "item") continue
                    quantities += item.getAttribute("quantity")
                    formats += formatSpecifiers(item.textContent)
                    texts.append(item.textContent)
                }
            }
            result[name] = Entry(formats, quantities, texts.toString())
        }
        return result
    }

    private fun baseEntries(): Map<String, Entry> {
        val files = xmlFiles(baseDir)
        assertTrue("No base string files in $baseDir", files.isNotEmpty())
        val result = LinkedHashMap<String, Entry>()
        files.forEach { result.putAll(readFile(it)) }
        return result
    }

    private fun localeEntries(language: String): Map<String, Entry> {
        val result = LinkedHashMap<String, Entry>()
        xmlFiles(File(resRoot, "values-$language")).forEach { result.putAll(readFile(it)) }
        return result
    }

    private fun xmlFiles(dir: File): List<File> =
        (dir.listFiles() ?: emptyArray())
            .filter { it.isFile && it.name.endsWith(".xml") }
            .sortedBy { it.name }

    private fun formatSpecifiers(text: String): Set<String> =
        Regex("%(?:\\d+\\$)?[sd]").findAll(text).map { it.value }.toSet()

    @Test
    fun `every shipped string exists in all three languages`() {
        val base = baseEntries()
        assertTrue("Base strings look empty", base.size > 500)
        for (language in locales) {
            val translated = localeEntries(language)
            val missing = base.keys.filterNot { it in translated }.sorted()
            assertTrue(
                "$language is missing ${missing.size} strings, first: ${missing.take(10)}",
                missing.isEmpty(),
            )
        }
    }

    @Test
    fun `the placeholders match the English source`() {
        val base = baseEntries()
        for (language in locales) {
            val translated = localeEntries(language)
            val wrong = base.entries.mapNotNull { (key, entry) ->
                val other = translated[key] ?: return@mapNotNull null
                if (entry.formats == other.formats) null
                else "$key: expected ${entry.formats.sorted()}, got ${other.formats.sorted()}"
            }
            assertTrue("$language has placeholder problems, first: ${wrong.take(10)}", wrong.isEmpty())
        }
    }

    @Test
    fun `the plurals keep their quantities`() {
        val base = baseEntries().filterValues { it.quantities.isNotEmpty() }
        for (language in locales) {
            val translated = localeEntries(language)
            val wrong = base.entries.mapNotNull { (key, entry) ->
                val other = translated[key] ?: return@mapNotNull null
                val lost = entry.quantities - other.quantities
                if (lost.isEmpty()) null else "$key: missing $lost"
            }
            assertTrue("$language plurals are short, first: ${wrong.take(10)}", wrong.isEmpty())
        }
    }

    @Test
    fun `the watch strings exist in all three languages`() {
        val wearRoot = listOf(File("wear/src/main/res"), File("../wear/src/main/res"))
            .firstOrNull { it.isDirectory }
            ?: error("Cannot find wear/src/main/res from ${File(".").absolutePath}")
        val base = LinkedHashMap<String, Entry>()
        xmlFiles(File(wearRoot, "values")).forEach { base.putAll(readFile(it)) }
        assertTrue("Wear strings look empty", base.size > 20)
        for (language in locales) {
            val translated = LinkedHashMap<String, Entry>()
            xmlFiles(File(wearRoot, "values-$language")).forEach { translated.putAll(readFile(it)) }
            val missing = base.keys.filterNot { it in translated }.sorted()
            assertTrue(
                "wear $language is missing ${missing.size} strings, first: ${missing.take(10)}",
                missing.isEmpty(),
            )
            val wrong = base.entries.mapNotNull { (key, entry) ->
                val other = translated[key] ?: return@mapNotNull null
                if (entry.formats == other.formats) null
                else "$key: expected ${entry.formats.sorted()}, got ${other.formats.sorted()}"
            }
            assertTrue("wear $language has placeholder problems, first: ${wrong.take(10)}", wrong.isEmpty())
        }
    }

    @Test
    fun `the languages really carry text`() {
        val base = baseEntries()
        for (language in locales) {
            val translated = localeEntries(language)
            val english = translated.entries.count { (key, value) ->
                base[key]?.text == value.text
            }
            // A few keys are the same in every language (0, AUDIO, numbers).
            assertTrue(
                "$language has $english keys with no text of its own",
                english < 20,
            )
        }
    }
}
