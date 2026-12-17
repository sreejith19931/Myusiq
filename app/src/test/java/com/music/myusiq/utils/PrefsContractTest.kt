package com.music.myusiq.utils

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** I1: every app_prefs key is defined once and screens use typed accessors. */
class PrefsContractTest {

    private val prefsPath = "app/src/main/java/com/music/myusiq/utils/MyusiqPrefs.kt"

    private fun prefsSource(): String = file(prefsPath).readText()

    private fun declaredKeys(): Map<String, String> {
        val source = prefsSource()
        return Regex("const val (KEY_[A-Z0-9_]+) = \"([^\"]+)\"")
            .findAll(source)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test
    fun `every key constant has one unique value`() {
        val keys = declaredKeys()
        assertTrue("expected a full key table, found ${keys.size}", keys.size >= 28)
        assertEquals("duplicate key values", keys.size, keys.values.toSet().size)
        keys.values.forEach { value ->
            assertTrue("blank key value", value.isNotBlank())
        }
    }

    @Test
    fun `every key is listed in ALL_KEYS and has typed accessors`() {
        val source = prefsSource()
        val keys = declaredKeys()
        assertTrue(source.contains("val ALL_KEYS: List<String>"))
        for (name in keys.keys) {
            val uses = Regex("\\b$name\\b").findAll(source).count()
            assertTrue("$name is not in ALL_KEYS or has no accessor (uses=$uses)", uses >= 3)
            assertTrue("$name missing from ALL_KEYS", Regex("ALL_KEYS[\\s\\S]*\\b$name\\b").containsMatchIn(source))
        }
    }

    @Test
    fun `screens never write raw app_prefs keys or open the file directly`() {
        val keys = declaredKeys().values
        val uiDir = file("app/src/main/java/com/music/myusiq/ui")
        val offenders = ArrayList<String>()
        uiDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { sourceFile ->
            val text = sourceFile.readText()
            if (text.contains("getSharedPreferences(\"app_prefs\"")) {
                offenders.add("${sourceFile.name}: direct app_prefs")
            }
            for (key in keys) {
                if (text.contains("\"$key\"")) {
                    offenders.add("${sourceFile.name}: raw key $key")
                }
            }
        }
        assertTrue("Raw app_prefs use must go through MyusiqPrefs: $offenders", offenders.isEmpty())
    }

    @Test
    fun `service and app code never hardcode app_prefs key strings`() {
        val keys = declaredKeys().values
        val root = file("app/src/main/java")
        val exempt = setOf("MyusiqPrefs.kt", "BackupPrefPolicy.kt")
        val offenders = ArrayList<String>()
        root.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name !in exempt }.forEach { sourceFile ->
            val text = sourceFile.readText()
            for (key in keys) {
                if (text.contains("\"$key\"")) {
                    offenders.add("${sourceFile.name}: $key")
                }
            }
        }
        assertTrue("Hardcoded app_prefs keys outside MyusiqPrefs: $offenders", offenders.isEmpty())
    }

    @Test
    fun `audio settings all use the facade constants`() {
        val audio = file("app/src/main/java/com/music/myusiq/ui/AudioSettingsFragment.kt").readText()
        assertFalse(audio.contains("getSharedPreferences(\"audio_prefs\""))
        assertTrue(audio.contains("MyusiqPrefs.isDuckingEnabled"))
        assertTrue(audio.contains("MyusiqPrefs.isShakeToShuffleEnabled"))
        assertTrue(audio.contains("MyusiqPrefs.showAudioQualityBadge"))
    }

    private fun file(path: String): File {
        val candidates = listOf(File(path), File("../$path"))
        return candidates.firstOrNull { it.exists() }
            ?: error("Missing file: $path (checked ${candidates.map { it.absolutePath }})")
    }
}
