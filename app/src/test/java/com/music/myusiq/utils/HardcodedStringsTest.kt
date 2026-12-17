package com.music.myusiq.utils

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** R22/I11: previously hardcoded UI strings live in resources. */
class HardcodedStringsTest {

    private fun file(path: String): File {
        val candidates = listOf(File(path), File("../$path"))
        return candidates.firstOrNull { it.exists() }
            ?: error("Missing file: $path (checked ${candidates.map { it.absolutePath }})")
    }

    @Test
    fun `new i18n string keys exist`() {
        val strings = file("app/src/main/res/values/strings_i18n.xml").readText()
        listOf(
            "i18n_settings",
            "i18n_rescan_started",
            "i18n_folder_restrictions_cleared",
            "i18n_rescan_to_apply",
            "i18n_auto_improve_enabled",
            "i18n_auto_improve_disabled",
            "i18n_janitor_preparing_library_scan",
            "i18n_janitor_preparing_updates",
            "i18n_janitor_requesting_write_permissions",
            "i18n_janitor_awaiting_write_permission",
            "i18n_janitor_updating_progress",
            "i18n_janitor_searching_online",
            "i18n_janitor_stopped_partial",
            "i18n_janitor_all_assigned",
            "i18n_janitor_found_online_matches",
            "i18n_janitor_no_online_matches",
            "i18n_janitor_edit_fix_title",
            "i18n_export_failed",
            "i18n_share_equalizer_preset",
            "i18n_profile_device_speaker",
            "i18n_profile_wired_headphones",
            "i18n_profile_bluetooth_audio",
            "i18n_guide_equalizer_title",
            "i18n_guide_janitor_title",
            "i18n_guide_albums_title",
            "i18n_guide_tracks_title",
            "i18n_custom_folder",
            "i18n_no_whitelist_dirs",
            "i18n_whitelist_active_one",
            "i18n_whitelist_active_other",
            "i18n_tracks_found_one",
            "i18n_tracks_found_other",
            "i18n_found_lyrics_for",
            "i18n_share_lyric_poster",
            "i18n_recap_plays",
            "i18n_match_confidence",
            "i18n_scheduled_no_folder",
            "i18n_scheduled_no_password",
            "i18n_scheduled_folder_unwritable",
            "i18n_scheduled_create_failed",
            "i18n_scheduled_export_failed",
            "i18n_scheduled_saved",
            "i18n_scheduled_saved_with_removed",
        ).forEach { key ->
            assertTrue("missing string $key", strings.contains("name=\"$key\""))
        }
    }

    @Test
    fun `hardcoded spots now use string resources`() {
        val expectations = mapOf(
            "app/src/main/java/com/music/myusiq/ui/LibrarySettingsFragment.kt" to listOf(
                "R.string.i18n_rescan_started",
                "R.string.i18n_folder_restrictions_cleared",
                "R.string.i18n_auto_improve_enabled",
                "R.string.i18n_auto_improve_disabled",
            ),
            "app/src/main/java/com/music/myusiq/ui/SettingsFragment.kt" to listOf("R.string.i18n_settings"),
            "app/src/main/java/com/music/myusiq/ui/SetupFoldersFragment.kt" to listOf(
                "R.string.i18n_no_whitelist_dirs",
                "R.string.i18n_whitelist_active_one",
                "R.string.i18n_tracks_found_one",
            ),
            "app/src/main/java/com/music/myusiq/ui/components/JanitorReviewBottomSheet.kt" to listOf(
                "R.string.i18n_janitor_preparing_library_scan",
                "R.string.i18n_janitor_preparing_updates",
                "R.string.i18n_janitor_updating_progress",
                "R.string.i18n_janitor_searching_online",
                "R.string.i18n_janitor_stopped_partial",
                "R.string.i18n_janitor_edit_fix_title",
                "R.string.cancel",
            ),
            "app/src/main/java/com/music/myusiq/ui/EqualizerFragment.kt" to listOf(
                "R.string.i18n_export_failed",
                "R.string.i18n_profile_device_speaker",
                "R.string.i18n_guide_equalizer_title",
            ),
            "app/src/main/java/com/music/myusiq/ui/PlayerFragment.kt" to listOf(
                "R.string.i18n_found_lyrics_for",
                "R.string.i18n_share_lyric_poster",
            ),
            "app/src/main/java/com/music/myusiq/ui/adapters/RecapAdapter.kt" to listOf(
                "R.string.i18n_recap_plays",
            ),
            "app/src/main/java/com/music/myusiq/ui/TracksFragment.kt" to listOf(
                "R.string.i18n_guide_tracks_title",
                "R.string.save",
                "R.string.cancel",
                "R.string.delete",
            ),
            "app/src/main/java/com/music/myusiq/service/ScheduledBackupWorker.kt" to listOf(
                "R.string.i18n_scheduled_no_folder",
                "R.string.i18n_scheduled_saved_with_removed",
            ),
        )
        expectations.forEach { (path, keys) ->
            val source = file(path).readText()
            keys.forEach { key ->
                assertTrue("$path should reference $key", source.contains(key))
            }
        }
    }

    @Test
    fun `known hardcoded literals are gone`() {
        listOf(
            "app/src/main/java/com/music/myusiq/ui/LibrarySettingsFragment.kt",
            "app/src/main/java/com/music/myusiq/ui/components/JanitorReviewBottomSheet.kt",
            "app/src/main/java/com/music/myusiq/ui/EqualizerFragment.kt",
            "app/src/main/java/com/music/myusiq/ui/PlayerFragment.kt",
        ).forEach { path ->
            val source = file(path).readText()
            listOf(
                "Indexing storage & scanning music library...",
                "Preparing metadata updates...",
                "All tracks already have artwork and metadata assigned!",
                "No online matches found",
                "Export failed: ",
                "Found lyrics for ",
                "Share Lyric Poster",
            ).forEach { literal ->
                assertFalse("$path still contains literal: $literal", source.contains("\"$literal"))
            }
        }
    }
}
