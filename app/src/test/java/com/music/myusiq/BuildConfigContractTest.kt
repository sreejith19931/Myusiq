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
    fun `the release script is only a tag helper, not a second release route`() {
        val script = file("scripts/release.sh").readText()
        // The old script hardcoded Windows signing tools, edited the removed
        // docs/main.js, referenced an undefined $REPO and picked an APK with
        // head -1 (which could grab the Play flavor). CI owns the build now.
        listOf("aapt.exe", "apksigner.bat", "docs/main.js", "head -1", "\$REPO").forEach { broken ->
            assertFalse("the deprecated release script piece is back: $broken", script.contains(broken))
        }
        assertTrue("the script must still push the tag for CI", script.contains("git tag -a"))
        assertTrue("the script must not build or upload APKs itself", !script.contains("./gradlew"))
    }

    @Test
    fun `the app and the tests use one coroutines version`() {
        val toml = file("gradle/libs.versions.toml").readText()
        // One version key now, shared by the test and runtime artifacts, so
        // bumping one cannot leave the other behind.
        assertFalse(toml.contains("coroutinesAndroid"))
        assertTrue(version(toml, "coroutines").isNotBlank())
        assertTrue(
            Regex("kotlinx-coroutines-android\"[^\\n]*version\\.ref = \"coroutines\"")
                .containsMatchIn(toml),
        )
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
