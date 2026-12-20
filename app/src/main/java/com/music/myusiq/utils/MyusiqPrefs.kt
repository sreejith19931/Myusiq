package com.music.myusiq.utils

import android.content.Context
import android.content.SharedPreferences

/**
 * Typed facade over the shared "app_prefs" preferences.
 *
 * Every setting lives here as a named constant and typed accessor, so UI and
 * playback code never touch raw string keys. Changing a key name is one edit
 * in this file, and a unit test guards that no screen writes raw keys again.
 */
object MyusiqPrefs {

    const val PREFS_NAME = "app_prefs"

    const val MIN_CROSSFADE_SECONDS = 1f
    const val MAX_CROSSFADE_SECONDS = 10f
    const val DEFAULT_CROSSFADE_SECONDS = 2f

    // --- Keys (single source of truth) ---
    const val KEY_CROSSFADE_ENABLED = "crossfade_enabled"
    const val KEY_CROSSFADE_DURATION = "crossfade_duration" // float seconds
    const val KEY_FADE_IN = "audio_fade_in"
    const val KEY_REPLAY_GAIN = "replaygain_enabled"
    const val KEY_AUTO_DJ = "auto_dj_enabled"
    const val KEY_FILTER_SHORT_AUDIO = "filter_short_audio"
    const val KEY_REVERB_PRESET = "audio_reverb_preset"
    const val LEGACY_KEY_REVERB_PRESET = "reverb_preset"
    const val KEY_PLAYBACK_SPEED = "playback_speed"
    const val KEY_PLAYBACK_PITCH = "playback_pitch"
    const val KEY_SKIP_SILENCE = "skip_silence_enabled"
    const val KEY_AUDIO_BALANCE = "audio_balance"
    const val KEY_AUDIO_MONO = "audio_mono"
    const val KEY_BLUETOOTH_RESUME = "bluetooth_resume_on_connect"
    const val KEY_BLUETOOTH_STOP = "bluetooth_stop_on_unplug"
    const val KEY_DUCKING = "audio_ducking"
    const val KEY_SHAKE_TO_SHUFFLE = "shake_to_shuffle"
    const val KEY_AUDIO_QUALITY_BADGE = "show_audio_quality_badge"
    const val KEY_TRACK_SORT_ORDER = "track_sort_order"
    const val KEY_TRACK_SORT_DIRECTION = "track_sort_direction"
    const val KEY_ALBUM_SORT_ORDER = "album_sort_order"
    const val KEY_ALBUM_SORT_DIRECTION = "album_sort_direction"

    const val KEY_CACHED_THEME_MODE = "cached_theme_mode"
    const val KEY_CACHED_COLOR_STYLE = "cached_color_style"
    const val KEY_CACHED_USE_CUSTOM_FONT = "cached_use_custom_font"
    const val KEY_FFT_VISUALIZER = "fft_visualizer_enabled"
    const val KEY_TAP_LYRIC_TO_SEEK = "tap_lyric_to_seek_enabled"
    const val KEY_GLOBAL_LYRIC_OFFSET_MS = "lyric_global_offset_ms"
    const val KEY_AUTO_IMPROVE = "auto_improve_metadata"
    const val KEY_BACKGROUND_AUTO_SCAN = "background_auto_scan"
    const val KEY_JANITOR_INITIAL_SCAN_DONE = "janitor_initial_scan_done"
    const val KEY_LAST_TAB = "last_tab"
    const val KEY_RESTORE_OFFER_SHOWN = "restore_offer_shown"
    const val KEY_SKIP_TIPS = "skip_tips"
    const val KEY_OFFLINE_ONLY = "offline_only"
    const val KEY_MOOD_ONLINE_LOOKUP = "mood_online_lookup"
    const val KEY_LAST_BACKUP_AT = "last_backup_at"

    /** Every key this facade owns, for contract tests and allowlists. */
    val ALL_KEYS: List<String> = listOf(
        KEY_CROSSFADE_ENABLED,
        KEY_CROSSFADE_DURATION,
        KEY_FADE_IN,
        KEY_REPLAY_GAIN,
        KEY_AUTO_DJ,
        KEY_FILTER_SHORT_AUDIO,
        KEY_REVERB_PRESET,
        LEGACY_KEY_REVERB_PRESET,
        KEY_PLAYBACK_SPEED,
        KEY_PLAYBACK_PITCH,
        KEY_SKIP_SILENCE,
        KEY_AUDIO_BALANCE,
        KEY_AUDIO_MONO,
        KEY_BLUETOOTH_RESUME,
        KEY_BLUETOOTH_STOP,
        KEY_DUCKING,
        KEY_SHAKE_TO_SHUFFLE,
        KEY_AUDIO_QUALITY_BADGE,
        KEY_TRACK_SORT_ORDER,
        KEY_TRACK_SORT_DIRECTION,
        KEY_ALBUM_SORT_ORDER,
        KEY_ALBUM_SORT_DIRECTION,
        KEY_CACHED_THEME_MODE,
        KEY_CACHED_COLOR_STYLE,
        KEY_CACHED_USE_CUSTOM_FONT,
        KEY_FFT_VISUALIZER,
        KEY_TAP_LYRIC_TO_SEEK,
        KEY_GLOBAL_LYRIC_OFFSET_MS,
        KEY_AUTO_IMPROVE,
        KEY_BACKGROUND_AUTO_SCAN,
        KEY_JANITOR_INITIAL_SCAN_DONE,
        KEY_LAST_TAB,
        KEY_RESTORE_OFFER_SHOWN,
        KEY_SKIP_TIPS,
        KEY_OFFLINE_ONLY,
        KEY_MOOD_ONLINE_LOOKUP,
        KEY_LAST_BACKUP_AT,
    )

    fun get(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // --- Typed read/write helpers (escape hatch for keys not yet modeled) ---
    fun bool(prefs: SharedPreferences, key: String, def: Boolean = false): Boolean = prefs.getBoolean(key, def)
    fun int(prefs: SharedPreferences, key: String, def: Int = 0): Int = prefs.getInt(key, def)
    fun float(prefs: SharedPreferences, key: String, def: Float = 0f): Float = prefs.getFloat(key, def)
    fun string(prefs: SharedPreferences, key: String, def: String = ""): String = prefs.getString(key, def) ?: def
    fun long(prefs: SharedPreferences, key: String, def: Long = 0L): Long = prefs.getLong(key, def)

    fun putBool(context: Context, key: String, value: Boolean) {
        get(context).edit().putBoolean(key, value).apply()
    }

    fun putInt(context: Context, key: String, value: Int) {
        get(context).edit().putInt(key, value).apply()
    }

    fun putFloat(context: Context, key: String, value: Float) {
        get(context).edit().putFloat(key, value).apply()
    }

    fun putString(context: Context, key: String, value: String) {
        get(context).edit().putString(key, value).apply()
    }

    fun putLong(context: Context, key: String, value: Long) {
        get(context).edit().putLong(key, value).apply()
    }

    // --- Audio settings ---
    fun isCrossfadeEnabled(context: Context): Boolean =
        bool(get(context), KEY_CROSSFADE_ENABLED)

    fun sanitizeCrossfadeDuration(value: Int): Int =
        value.coerceIn(MIN_CROSSFADE_SECONDS.toInt(), MAX_CROSSFADE_SECONDS.toInt())

    fun sanitizeCrossfadeDuration(seconds: Float): Float {
        if (!seconds.isFinite()) return DEFAULT_CROSSFADE_SECONDS
        return kotlin.math.round(seconds.coerceIn(MIN_CROSSFADE_SECONDS, MAX_CROSSFADE_SECONDS))
    }

    /**
     * Stored as float by settings UI, but historically also as int - read either.
     * The slider accepts whole seconds from 1 to 10, so older or damaged values
     * are snapped into that range instead of crashing the settings screen.
     */
    fun crossfadeDurationSeconds(context: Context): Float {
        val prefs = get(context)
        val raw = try {
            prefs.getFloat(KEY_CROSSFADE_DURATION, DEFAULT_CROSSFADE_SECONDS)
        } catch (_: ClassCastException) {
            try {
                prefs.getInt(KEY_CROSSFADE_DURATION, DEFAULT_CROSSFADE_SECONDS.toInt()).toFloat()
            } catch (_: Exception) {
                DEFAULT_CROSSFADE_SECONDS
            }
        } catch (_: Exception) {
            DEFAULT_CROSSFADE_SECONDS
        }
        return sanitizeCrossfadeDuration(raw)
    }

    fun getCrossfadeDuration(context: Context): Int = crossfadeDurationSeconds(context).toInt()

    fun setCrossfadeDuration(context: Context, seconds: Int) {
        putFloat(context, KEY_CROSSFADE_DURATION, sanitizeCrossfadeDuration(seconds.toFloat()))
    }

    fun isFadeInEnabled(context: Context): Boolean =
        bool(get(context), KEY_FADE_IN)

    fun isReplayGainEnabled(context: Context): Boolean =
        bool(get(context), KEY_REPLAY_GAIN)

    fun isAutoDjEnabled(context: Context): Boolean =
        bool(get(context), KEY_AUTO_DJ, true)

    fun isFilterShortAudioEnabled(context: Context): Boolean =
        bool(get(context), KEY_FILTER_SHORT_AUDIO, true)

    fun setFilterShortAudioEnabled(context: Context, enabled: Boolean) =
        putBool(context, KEY_FILTER_SHORT_AUDIO, enabled)

    fun isDuckingEnabled(context: Context): Boolean =
        bool(get(context), KEY_DUCKING, true)

    fun isShakeToShuffleEnabled(context: Context): Boolean =
        bool(get(context), KEY_SHAKE_TO_SHUFFLE, false)

    fun showAudioQualityBadge(context: Context): Boolean =
        bool(get(context), KEY_AUDIO_QUALITY_BADGE, true)

    fun isAutoImproveEnabled(context: Context): Boolean =
        bool(get(context), KEY_AUTO_IMPROVE, false) ||
            bool(get(context), KEY_BACKGROUND_AUTO_SCAN, false)

    fun reverbPreset(context: Context, def: Int = 0): Int {
        val prefs = get(context)
        // Older builds wrote "reverb_preset"; keep reading it until the user
        // picks a preset again, then save under the shared key.
        val key = if (!prefs.contains(KEY_REVERB_PRESET) && prefs.contains(LEGACY_KEY_REVERB_PRESET)) {
            LEGACY_KEY_REVERB_PRESET
        } else {
            KEY_REVERB_PRESET
        }
        return int(prefs, key, def)
    }

    fun setReverbPreset(context: Context, preset: Int) {
        get(context).edit()
            .putInt(KEY_REVERB_PRESET, preset)
            .remove(LEGACY_KEY_REVERB_PRESET)
            .apply()
    }

    fun playbackSpeed(context: Context, def: Float = 1.0f): Float =
        float(get(context), KEY_PLAYBACK_SPEED, def)

    fun setPlaybackSpeed(context: Context, speed: Float) {
        putFloat(context, KEY_PLAYBACK_SPEED, speed.coerceIn(0.5f, 2f))
    }

    fun playbackPitch(context: Context, def: Float = 1.0f): Float =
        float(get(context), KEY_PLAYBACK_PITCH, def)

    fun setPlaybackPitch(context: Context, pitch: Float) {
        putFloat(context, KEY_PLAYBACK_PITCH, pitch.coerceIn(0.5f, 2f))
    }

    fun skipSilenceEnabled(context: Context): Boolean =
        bool(get(context), KEY_SKIP_SILENCE, false)

    fun setSkipSilenceEnabled(context: Context, enabled: Boolean) =
        putBool(context, KEY_SKIP_SILENCE, enabled)

    /** -1.0 is full left, 0.0 is centre, +1.0 is full right. */
    fun audioBalance(context: Context, def: Float = 0.0f): Float =
        float(get(context), KEY_AUDIO_BALANCE, def).coerceIn(-1f, 1f)

    fun setAudioBalance(context: Context, balance: Float) {
        putFloat(context, KEY_AUDIO_BALANCE, balance.coerceIn(-1f, 1f))
    }

    fun audioMonoEnabled(context: Context): Boolean =
        bool(get(context), KEY_AUDIO_MONO, false)

    fun setAudioMonoEnabled(context: Context, enabled: Boolean) =
        putBool(context, KEY_AUDIO_MONO, enabled)

    fun resumeOnBluetoothConnect(context: Context): Boolean =
        bool(get(context), KEY_BLUETOOTH_RESUME)

    fun stopOnBluetoothUnplug(context: Context): Boolean =
        bool(get(context), KEY_BLUETOOTH_STOP, true)

    fun isTapLyricToSeekEnabled(context: Context, def: Boolean = true): Boolean =
        bool(get(context), KEY_TAP_LYRIC_TO_SEEK, def)

    fun setTapLyricToSeekEnabled(context: Context, enabled: Boolean) =
        putBool(context, KEY_TAP_LYRIC_TO_SEEK, enabled)

    fun isFftVisualizerEnabled(context: Context): Boolean =
        bool(get(context), KEY_FFT_VISUALIZER, false)

    fun setFftVisualizerEnabled(context: Context, enabled: Boolean) =
        putBool(context, KEY_FFT_VISUALIZER, enabled)

    fun isAutoImproveMetadataEnabled(context: Context): Boolean =
        bool(get(context), KEY_AUTO_IMPROVE, false)

    fun setAutoImproveMetadataEnabled(context: Context, enabled: Boolean) =
        putBool(context, KEY_AUTO_IMPROVE, enabled)

    fun isBackgroundAutoScanEnabled(context: Context): Boolean =
        bool(get(context), KEY_BACKGROUND_AUTO_SCAN, false)

    fun setBackgroundAutoScanEnabled(context: Context, enabled: Boolean) =
        putBool(context, KEY_BACKGROUND_AUTO_SCAN, enabled)

    /** True when either legacy switch is on; the settings UI shows one switch. */
    fun isAutoImproveOrBackgroundScanEnabled(context: Context): Boolean =
        isAutoImproveMetadataEnabled(context) || isBackgroundAutoScanEnabled(context)

    fun isJanitorInitialScanDone(context: Context): Boolean =
        bool(get(context), KEY_JANITOR_INITIAL_SCAN_DONE)

    fun setJanitorInitialScanDone(context: Context, done: Boolean = true) =
        putBool(context, KEY_JANITOR_INITIAL_SCAN_DONE, done)

    // --- Sorting, theme cache and lyric offset ---
    fun trackSortOrder(context: Context, def: String = "title"): String =
        string(get(context), KEY_TRACK_SORT_ORDER, def)

    fun setTrackSortOrder(context: Context, order: String) =
        putString(context, KEY_TRACK_SORT_ORDER, order)

    fun trackSortDirection(context: Context, def: String = "asc"): String =
        string(get(context), KEY_TRACK_SORT_DIRECTION, def)

    fun setTrackSortDirection(context: Context, direction: String) =
        putString(context, KEY_TRACK_SORT_DIRECTION, direction)

    fun albumSortOrder(context: Context, def: String = "title"): String =
        string(get(context), KEY_ALBUM_SORT_ORDER, def)

    fun setAlbumSortOrder(context: Context, order: String) =
        putString(context, KEY_ALBUM_SORT_ORDER, order)

    fun albumSortDirection(context: Context, def: String = "asc"): String =
        string(get(context), KEY_ALBUM_SORT_DIRECTION, def)

    fun setAlbumSortDirection(context: Context, direction: String) =
        putString(context, KEY_ALBUM_SORT_DIRECTION, direction)

    fun cachedThemeMode(context: Context, def: String = "system"): String {
        val fallback = def.ifBlank { "system" }
        return string(get(context), KEY_CACHED_THEME_MODE, fallback).ifBlank { fallback }
    }

    fun setCachedThemeMode(context: Context, mode: String) =
        putString(context, KEY_CACHED_THEME_MODE, mode)

    fun cachedColorStyle(context: Context, def: String = "system_colors"): String {
        val fallback = def.ifBlank { "system_colors" }
        return string(get(context), KEY_CACHED_COLOR_STYLE, fallback).ifBlank { fallback }
    }

    fun setCachedColorStyle(context: Context, style: String) =
        putString(context, KEY_CACHED_COLOR_STYLE, style)

    fun cachedUseCustomFont(context: Context): Boolean =
        bool(get(context), KEY_CACHED_USE_CUSTOM_FONT, true)

    fun setCachedUseCustomFont(context: Context, enabled: Boolean) =
        putBool(context, KEY_CACHED_USE_CUSTOM_FONT, enabled)

    /**
     * True when the user turned on "Offline only": no mood genre lookup, no
     * Janitor online match, no lyrics search, no update check, no scrobbling.
     */
    fun isOfflineOnly(context: Context): Boolean =
        bool(get(context), KEY_OFFLINE_ONLY, false)

    fun setOfflineOnly(context: Context, enabled: Boolean) {
        putBool(context, KEY_OFFLINE_ONLY, enabled)
        OfflineGate.setOfflineOnlyForTest(enabled)
    }

    /**
     * Automatic mood genre lookup (iTunes, Deezer, MusicBrainz). Off when the
     * user turned it off, and always off while "Offline only" is on.
     */
    fun isMoodOnlineLookupEnabled(context: Context): Boolean =
        !isOfflineOnly(context) &&
            bool(get(context), KEY_MOOD_ONLINE_LOOKUP, true)

    fun setMoodOnlineLookupEnabled(context: Context, enabled: Boolean) =
        putBool(context, KEY_MOOD_ONLINE_LOOKUP, enabled)

    /** Time of the last finished manual backup export, or 0 when none ran. */
    fun lastBackupAt(context: Context): Long =
        long(get(context), KEY_LAST_BACKUP_AT, 0L)

    fun setLastBackupAt(context: Context, at: Long) =
        putLong(context, KEY_LAST_BACKUP_AT, at)

    fun globalLyricOffsetMs(context: Context): Long =
        long(get(context), KEY_GLOBAL_LYRIC_OFFSET_MS, 0L)

    fun setGlobalLyricOffsetMs(context: Context, ms: Long) =
        putLong(context, KEY_GLOBAL_LYRIC_OFFSET_MS, ms)

    // --- Navigation and one-time prompts ---
    fun lastTab(context: Context, def: Int): Int =
        int(get(context), KEY_LAST_TAB, def)

    fun setLastTab(context: Context, tabId: Int) =
        putInt(context, KEY_LAST_TAB, tabId)

    fun isRestoreOfferShown(context: Context): Boolean =
        bool(get(context), KEY_RESTORE_OFFER_SHOWN)

    fun setRestoreOfferShown(context: Context, shown: Boolean = true) =
        putBool(context, KEY_RESTORE_OFFER_SHOWN, shown)

    /** True when the user asked to stop showing What's new cards and page guides. */
    fun skipTips(context: Context): Boolean =
        bool(get(context), KEY_SKIP_TIPS, false)

    fun setSkipTips(context: Context, skip: Boolean) =
        putBool(context, KEY_SKIP_TIPS, skip)
}
