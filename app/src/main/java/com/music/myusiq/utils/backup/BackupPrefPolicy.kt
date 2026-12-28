package com.music.myusiq.utils.backup

/**
 * Which app_prefs keys may leave or enter a backup file.
 *
 * A backup used to copy every key of app_prefs. On an upgraded phone the
 * legacy scrobble keys could still sit there until the scrobbling manager ran,
 * and the plain JSON file then carried API keys, secrets and session tokens.
 *
 * Export and restore both use this explicit allowlist. Anything not named
 * here is left out, and any key that looks like a credential is refused even
 * if someone adds it to the list by mistake.
 */
object BackupPrefPolicy {

    /** Keys of app_prefs that belong to audio, playback, theme cache and library UI. */
    val EXPORTABLE_APP_PREFS: Set<String> = setOf(
        // Playback & audio (MyusiqPrefs and the reverb colour)
        "crossfade_enabled",
        "crossfade_duration",
        "audio_fade_in",
        "replaygain_enabled",
        "auto_dj_enabled",
        "filter_short_audio",
        "audio_reverb_preset",
        "reverb_preset",
        "playback_speed",
        "playback_pitch",
        "skip_silence_enabled",
        "audio_balance",
        "audio_mono",
        "bluetooth_resume_on_connect",
        "bluetooth_stop_on_unplug",
        "audio_ducking",
        "shake_to_shuffle",
        "show_audio_quality_badge",
        // Sorting
        "track_sort_order",
        "track_sort_direction",
        "album_sort_order",
        "album_sort_direction",
        // Theme and UI caches
        "cached_theme_mode",
        "cached_color_style",
        "cached_use_custom_font",
        "tap_lyric_to_seek_enabled",
        "lyric_global_offset_ms",
        "last_tab",
        "restore_offer_shown",
        "skip_tips",
        "offline_only",
        "mood_online_lookup",
        "restored_folders_checked",
        // Parametric EQ and visualiser
        "peq_enabled",
        "peq_preamp_db",
        "peq_bands_json",
        "fft_visualizer_enabled",
        // Janitor and metadata helpers
        "auto_improve_metadata",
        "background_auto_scan",
        "janitor_initial_scan_done",
        "janitor_scope_folders",
        "janitor_dismissed_matches",
    )

    /** Parts of a key name that always mean a credential. */
    private val SECRET_MARKERS = listOf(
        "scrobble",
        "token",
        "secret",
        "password",
        "session_key",
        "api_key",
        "apikey",
    )

    /** True when the key looks like a credential and must never be exported. */
    fun isSecretKey(key: String): Boolean {
        val lower = key.lowercase()
        return SECRET_MARKERS.any { lower.contains(it) }
    }

    /** True when the key may be exported from, and restored into, app_prefs. */
    fun allowsAppPref(key: String): Boolean = key in EXPORTABLE_APP_PREFS && !isSecretKey(key)

    /** Filters app_prefs entries down to the export allowlist. */
    fun exportable(entries: List<BackupPref>): List<BackupPref> =
        entries.filter { entry -> entry.key?.let(::allowsAppPref) == true }

    /** Filters an old backup's app_prefs down to the restore allowlist. */
    fun restoreable(entries: List<BackupPref>): List<BackupPref> =
        entries.filter { entry -> entry.key?.let(::allowsAppPref) == true }

    /**
     * Keys of the equaliser store (`music_player_equalizer_settings`) that may
     * leave or enter a backup. The store used to be copied raw, so a
     * hand-edited backup could inject arbitrary keys. Only the profile keys
     * EqualizerManager actually reads are allowed.
     */
    private val EQ_PREF_KEY = Regex(
        "^(" +
            "eq_prof_\\d+_(custom_band_\\d+|bass_boost|virtualizer|reverb|loudness|active_preset)" +
            "|eq_enabled_prof_\\d+" +
            "|user_custom_presets_json" +
            ")$"
    )

    /** True when the key may be exported from, and restored into, the equaliser prefs. */
    fun allowsEqPref(key: String): Boolean = EQ_PREF_KEY.matches(key) && !isSecretKey(key)

    /** Filters equaliser prefs down to the allowlist on export. */
    fun exportableEq(entries: List<BackupPref>): List<BackupPref> =
        entries.filter { entry -> entry.key?.let(::allowsEqPref) == true }

    /** Filters an old backup's equaliser prefs down to the allowlist on restore. */
    fun restoreableEq(entries: List<BackupPref>): List<BackupPref> =
        entries.filter { entry -> entry.key?.let(::allowsEqPref) == true }

    /** Folder preferences are not credentials, but strip any secret-looking key anyway. */
    fun sanitizeFolders(entries: List<BackupPref>): List<BackupPref> =
        entries.filter { entry ->
            val key = entry.key?.takeIf { it.isNotBlank() } ?: return@filter false
            !isSecretKey(key)
        }
}
