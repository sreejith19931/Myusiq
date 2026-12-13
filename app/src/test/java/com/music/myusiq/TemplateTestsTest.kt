package com.music.myusiq

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The two template tests were still in the tree. They prove nothing and count
 * in the test total, so they must not come back.
 */
class TemplateTestsTest {

    @Test
    fun `the template tests are gone`() {
        listOf(
            "app/src/test/java/com/music/myusiq/ExampleUnitTest.kt",
            "app/src/androidTest/java/com/music/myusiq/ExampleInstrumentedTest.kt",
        ).forEach { path ->
            assertFalse("$path is back", File(path).exists() || File("../$path").exists())
        }
    }
}
