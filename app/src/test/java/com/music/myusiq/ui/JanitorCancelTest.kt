package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cancel stops the review and keeps what is already fixed. It must not
 * fingerprint the rows the user never decided on, and it must not record them
 * as dismissed, because both hide those proposals for good.
 */
class JanitorCancelTest {

    private val source = file("app/src/main/java/com/music/myusiq/ui/components/JanitorReviewBottomSheet.kt")

    @Test
    fun `cancel marks nothing as reviewed`() {
        val cancel = cancelBlock()
        assertFalse("Cancel still calls markAllReviewed", cancel.contains("markAllReviewed"))
        assertFalse("Cancel still records dismissals", cancel.contains("recordDismissed"))
    }

    @Test
    fun `cancel stops the work and says so`() {
        val cancel = cancelBlock()
        assertTrue(cancel.contains("cancelJanitorScan"))
        assertTrue(cancel.contains("cancelBulkUpdate"))
        assertTrue("the screen must say the scan stopped", cancel.contains("R.string.janitor_scan_stopped"))
        assertTrue(
            "the message needs a string",
            file("app/src/main/res/values/strings.xml").readText().contains("name=\"janitor_scan_stopped\""),
        )
    }

    private fun cancelBlock(): String {
        val text = source.readText()
        val start = text.indexOf("btnCancel.setOnClickListener {")
        assertTrue("Cancel listener is missing", start >= 0)
        val end = text.indexOf("\n        }", start)
        return text.substring(start, end)
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File("../$path")
}
