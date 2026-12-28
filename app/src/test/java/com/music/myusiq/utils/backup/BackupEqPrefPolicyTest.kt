package com.music.myusiq.utils.backup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** B1: equaliser prefs are allowlisted on export and restore like app_prefs. */
class BackupEqPrefPolicyTest {

    @Test
    fun `only known equaliser profile keys are allowed`() {
        listOf(
            "eq_enabled_prof_0",
            "eq_enabled_prof_3",
            "eq_prof_0_active_preset",
            "eq_prof_0_custom_band_0",
            "eq_prof_0_custom_band_9",
            "eq_prof_2_bass_boost",
            "eq_prof_2_virtualizer",
            "eq_prof_2_reverb",
            "eq_prof_2_loudness",
            "user_custom_presets_json",
        ).forEach { key ->
            assertTrue("expected EQ key: $key", BackupPrefPolicy.allowsEqPref(key))
        }
        listOf(
            "evil_key",
            "eq_prof_x_bass_boost",
            "eq_prof_0_unknown",
            "eq_prof_0_custom_band_x",
            "eq_prof_0_active_preset_token",
            "last_backup_at",
            "",
        ).forEach { key ->
            assertFalse("must reject EQ key: $key", BackupPrefPolicy.allowsEqPref(key))
        }
    }

    @Test
    fun `export and restore filter equaliser prefs down to the allowlist`() {
        val entries = listOf(
            BackupPref("eq_enabled_prof_0", BackupPref.TYPE_BOOLEAN, "true"),
            BackupPref("evil_injected", BackupPref.TYPE_STRING, "x"),
        )
        assertTrue(BackupPrefPolicy.exportableEq(entries).map { it.key } == listOf("eq_enabled_prof_0"))
        assertTrue(BackupPrefPolicy.restoreableEq(entries).map { it.key } == listOf("eq_enabled_prof_0"))
    }
}
