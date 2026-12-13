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

    private fun file(path: String) = if (File(path).exists()) File(path) else File("../$path")
}
