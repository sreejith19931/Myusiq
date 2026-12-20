package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Offline only hides the Janitor online search controls and blocks the dialog. */
class JanitorOfflineSearchTest {

    private fun read(path: String): String {
        val candidates = listOf(File(path), File("../$path"))
        val file = candidates.firstOrNull { it.exists() } ?: error("Missing file: $path")
        return file.readText().replace("\r\n", "\n")
    }

    @Test
    fun `offline mode hides the per-track search icon and blocks the search dialog`() {
        val sheet = read("app/src/main/java/com/music/myusiq/ui/components/JanitorReviewBottomSheet.kt")
        val adapter = sheet.substringAfter("class JanitorReviewAdapter")
        assertTrue(adapter.contains("val onlineAllowed = OfflineGate.networkAllowed()"))
        assertTrue(adapter.contains("holder.btnSearchOnlineTrack?.isVisible = onlineAllowed"))
        assertTrue(adapter.contains("holder.layoutFoundSection?.isClickable = onlineAllowed"))
        assertTrue(adapter.contains("holder.btnSearchOnlineTrack?.setOnClickListener(null)"))
        assertTrue(adapter.contains("holder.layoutFoundSection?.setOnClickListener(null)"))
        assertTrue(
            "the per-track search action must stop when offline",
            adapter.contains("fun triggerOnlineSearch() {\n            if (!OfflineGate.networkAllowed())"),
        )

        val manual = sheet.substringAfter("private fun showManualSearchDialog(")
            .substringBefore("/** Field names for the review summary")
        val guard = manual.indexOf("if (!OfflineGate.networkAllowed())")
        val inflate = manual.indexOf("LayoutInflater.from(context).inflate(R.layout.dialog_manual_cloud_search")
        assertTrue("the manual search dialog needs an offline guard", guard >= 0)
        assertTrue("the guard must run before the dialog is built", guard < inflate)
        assertTrue(manual.contains("R.string.janitor_offline_badge"))

        val inline = sheet.substringAfter("private fun showInlineEditDialog(")
            .substringBefore("private fun showManualSearchDialog(")
        assertTrue(
            "the inline edit Search online button must hide when offline",
            inline.contains("isVisible = OfflineGate.networkAllowed()"),
        )
    }
}
