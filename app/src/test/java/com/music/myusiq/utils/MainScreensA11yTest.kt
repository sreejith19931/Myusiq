package com.music.myusiq.utils

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TalkBack labels and large-text layout on the main screens. */
class MainScreensA11yTest {

    @Test
    fun `the player equalizer button has a spoken label and does not clip at large text`() {
        val layout = file("app/src/main/res/layout/fragment_player.xml").readText()
        assertTrue(layout.contains("@+id/btnEqToggle"))
        val button = layout.substringAfter("@+id/btnEqToggle").substringBefore("/>")
        assertTrue("EQ button needs a content description", button.contains("android:contentDescription"))
        assertTrue("EQ button must keep its text in one line", button.contains("android:singleLine=\"true\""))
        val utility = layout.substringAfter("@+id/layoutUtilityControls").substringBefore(">")
        assertTrue("utility row must grow with the font", utility.contains("android:layout_height=\"wrap_content\""))
        assertTrue("utility row keeps its 64dp touch height", utility.contains("android:minHeight=\"64dp\""))
        val player = file("app/src/main/java/com/music/myusiq/ui/PlayerFragment.kt").readText()
        assertTrue(player.contains("R.string.eq_player_desc"))
        assertTrue("the toggle must use EqualizerManager", player.contains("toggleEqualizer"))
        assertTrue("the preset picker must use EqualizerManager", player.contains("applyPresetToHardware"))
    }

    @Test
    fun `the alphabet bubble grows with a large letter and settings icons are decorative`() {
        val tracks = file("app/src/main/res/layout/fragment_tracks.xml").readText()
        val bubble = tracks.substringAfter("@+id/cardAlphabetBubble").substringBefore(">")
        assertTrue(bubble.contains("android:layout_height=\"wrap_content\""))
        assertTrue(bubble.contains("android:minHeight=\"64dp\""))
        val hub = file("app/src/main/res/layout/view_settings_hub_item.xml").readText()
        assertFalse("hub icon must not read as a separate label", hub.contains("settings_category_icon"))
        assertTrue(hub.contains("android:importantForAccessibility=\"no\""))
    }

    @Test
    fun `the main track row icon buttons carry labels`() {
        val row = file("app/src/main/res/layout/item_track.xml").readText()
        listOf("@+id/btnTrackOptions", "@+id/ivFavoriteIndicator").forEach { id ->
            val tag = row.substringAfter(id).substringBefore("/>")
            assertTrue("$id needs a label", tag.contains("android:contentDescription"))
        }
    }

    @Test
    fun `the theme picker has three preview cards with spoken labels`() {
        val layout = file("app/src/main/res/layout/fragment_settings_appearance.xml").readText()
        listOf("@+id/cardThemeLight", "@+id/cardThemeDark", "@+id/cardThemeSystem").forEach { id ->
            assertTrue("missing $id", layout.contains(id))
            val card = layout.substringAfter(id).substringBefore(">")
            assertTrue("$id must be clickable", card.contains("android:clickable=\"true\""))
            assertTrue("$id must be focusable", card.contains("android:focusable=\"true\""))
        }
        assertFalse("the old toggle group must be gone", layout.contains("toggleThemeMode"))
        val fragment = file("app/src/main/java/com/music/myusiq/ui/AppearanceSettingsFragment.kt").readText()
        assertTrue(fragment.contains("R.string.theme_preview_content_desc"))
    }

    @Test
    fun `the Janitor shows the offline badge and the retry button`() {
        val sheet = file("app/src/main/res/layout/dialog_janitor_review.xml").readText()
        assertTrue(sheet.contains("@+id/tvJanitorOfflineBadge"))
        assertTrue(sheet.contains("@+id/btnRetryOnlineFailed"))
        val fragment = file("app/src/main/res/layout/fragment_library_janitor.xml").readText()
        assertTrue(fragment.contains("@+id/tvJanitorOffline"))
        val sheetCode = file("app/src/main/java/com/music/myusiq/ui/components/JanitorReviewBottomSheet.kt").readText()
        assertTrue(sheetCode.contains("OfflineGate.networkAllowed()"))
        assertTrue(sheetCode.contains("failedOnlineItems"))
        assertTrue("apply must confirm a dry run first", sheetCode.contains("JanitorDryRun.summarize"))
    }

    private fun file(path: String): File {
        val candidates = listOf(File(path), File("../$path"))
        return candidates.firstOrNull { it.exists() }
            ?: error("Missing file: $path (checked ${candidates.map { it.absolutePath }})")
    }
}
