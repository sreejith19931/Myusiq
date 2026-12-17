package com.music.myusiq

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One release route: the tag is pushed and CI makes the GitHub release. The
 * script must not make a second release, upload assets or announce anywhere,
 * and the phone download link must point at the GitHub release.
 */
class BuildRouteTest {

    private val script = file("scripts/release.sh").readText()

    @Test
    fun `the script does not create a second release`() {
        assertFalse("the API release call is back", script.contains("api.github.com/repos"))
        assertFalse("the upload call is back", script.contains("uploads.github.com"))
        assertFalse("the Telegram announcement is back", script.contains("MYUSIQ_TG"))
        assertFalse("the PR creation is back", script.contains("pull requests"))
    }

    @Test
    fun `the script still tags and pushes`() {
        assertTrue(script.contains("git tag -a"))
        assertTrue(script.contains("git push origin main"))
        assertTrue(script.contains("releases/download/\$TAG"))
    }

    @Test
    fun `the CI workflow owns the release`() {
        val ci = file(".github/workflows/build.yml").readText()
        assertTrue(ci.contains("softprops/action-gh-release") || ci.contains("gh release"))
    }

    @Test
    fun `the release version and target SDKs are set`() {
        val props = file("gradle.properties").readText()
        assertTrue(props.contains("MYUSIQ_VERSION_NAME=2.0.5"))
        assertTrue(props.contains("MYUSIQ_VERSION_CODE=12005"))
        val appGradle = file("app/build.gradle.kts").readText()
        assertTrue(
            "the phone app must target API 36 or newer",
            Regex("targetSdk = (3[6-9]|[4-9][0-9])").containsMatchIn(appGradle),
        )
        assertTrue("minify must stay on for release", appGradle.contains("isMinifyEnabled = true"))
        assertTrue("resource shrinking must stay on for release", appGradle.contains("isShrinkResources = true"))
        val wearGradle = file("wear/build.gradle.kts").readText()
        assertTrue(
            "the watch app must target API 35 or newer",
            Regex("targetSdk = (3[5-9]|[4-9][0-9])").containsMatchIn(wearGradle),
        )
        assertTrue("wear minify must stay on for release", wearGradle.contains("isMinifyEnabled = true"))
        assertTrue("wear resource shrinking must stay on for release", wearGradle.contains("isShrinkResources = true"))
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File("../$path")
}
