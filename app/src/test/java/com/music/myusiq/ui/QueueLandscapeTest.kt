package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Queue tab has an empty-state button in portrait only. The landscape
 * layout missed it, so `findViewById` returned null and the Queue tab crashed
 * on rotate. Both layouts must carry the button, and the lookup must be safe.
 */
class QueueLandscapeTest {

    private val portrait = "app/src/main/res/layout/fragment_queue.xml"
    private val landscape = "app/src/main/res/layout-land/fragment_queue.xml"

    @Test
    fun `both queue layouts have the empty state button`() {
        assertTrue("portrait lost the button", file(portrait).readText().contains("@+id/btnQueueEmptyAction"))
        assertTrue("landscape lost the button", file(landscape).readText().contains("@+id/btnQueueEmptyAction"))
    }

    @Test
    fun `the queue fragment looks the button up safely`() {
        val source = file("app/src/main/java/com/music/myusiq/ui/QueueFragment.kt").readText()
        val line = source.lines().first { it.contains("btnQueueEmptyAction") }
        assertTrue("the lookup needs a null-safe call: $line", line.contains("findViewById<View?>"))
        assertTrue("the listener needs a safe call: $line", line.contains(")?.setOnClickListener"))
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
}
