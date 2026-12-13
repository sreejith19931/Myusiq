package com.music.myusiq

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the build settings that were wrong: the release script looked for an APK
 * path that Gradle no longer writes, the app and the tests used two coroutines
 * versions, `shared` sat below both consumers, the build heap was small, and
 * four libraries nothing imports were still packaged.
 */
class BuildConfigContractTest {

    @Test
    fun `the release script finds the APK Gradle writes`() {
        val script = file("scripts/release.sh").readText()
        assertFalse(script.contains("apk/release/app-release.apk"))
        assertTrue(script.contains("find app/build/outputs/apk"))
        assertTrue(script.contains("find wear/build/outputs/apk"))
    }

    @Test
    fun `the app and the tests use one coroutines version`() {
        val toml = file("gradle/libs.versions.toml").readText()
        val tests = version(toml, "coroutines")
        val app = version(toml, "coroutinesAndroid")
        assertEquals(tests, app)
    }

    @Test
    fun `shared has the same SDK floor as the app`() {
        val shared = file("shared/build.gradle.kts").readText()
        assertTrue(shared.contains("minSdk = 26"))
    }

    @Test
    fun `the build has enough heap`() {
        val props = file("gradle.properties").readText()
        assertTrue(props.contains("-Xmx4096m"))
        assertTrue(props.contains("kotlin.daemon.jvmargs"))
    }

    @Test
    fun `unused libraries are not packaged`() {
        val declared = file("app/build.gradle.kts").readLines().map { it.trim() }.toSet()
        listOf(
            "implementation(libs.jsoup)",
            "implementation(libs.androidx.media)",
            "implementation(libs.androidx.ui.graphics)",
        ).forEach { dep ->
            assertFalse("$dep is declared but nothing imports it", dep in declared)
        }
    }

    private fun version(toml: String, key: String): String {
        val match = Regex("(?m)^$key\\s*=\\s*\"([^\"]+)\"").find(toml)
        assertTrue("$key is missing from libs.versions.toml", match != null)
        return match!!.groupValues[1]
    }

    /** The test runs from the module folder, so try the module and the repo root. */
    private fun file(path: String): File =
        listOf(File(path), File("../$path"), File(path.removePrefix("app/")))
            .firstOrNull { it.exists() }
            ?: error("missing $path")
}
