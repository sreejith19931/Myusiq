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

    // --- Keys (single source of truth) ---
    const val KEY_CROSSFADE_ENABLED = "crossfade_enabled"
    const val KEY_CROSSFADE_DURATION = "crossfade_duration" // float seconds
    const val KEY_FADE_IN = "audio_fade_in"
    const val KEY_REPLAY_GAIN = "replaygain_enabled"
    const val KEY_AUTO_DJ = "auto_dj_enabled"
    const val KEY_FILTER_SHORT_AUDIO = "filter_short_audio"
    const val KEY_REVERB_PRESET = "audio_reverb_preset"
    const val KEY_PLAYBACK_SPEED = "playback_speed"
    const val KEY_BLUETOOTH_RESUME = "bluetooth_resume_on_connect"
    const val KEY_BLUETOOTH_STOP = "bluetooth_stop_on_unplug"
    const val KEY_DUCKING = "audio_ducking"
    const val KEY_SHAKE_TO_SHUFFLE = "shake_to_shuffle"
    const val KEY_SHOW_QUALITY_BADGE = "show_audio_quality_badge"
    const val KEY_AUTOPLAY_SONG_RADIO = "autoplay_song_radio"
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
    const val KEY_AUTO_IMPROVE_METADATA = "auto_improve_metadata"
    const val KEY_BACKGROUND_AUTO_SCAN = "background_auto_scan"
    const val KEY_JANITOR_INITIAL_SCAN_DONE = "janitor_initial_scan_done"
    const val KEY_LAST_TAB = "last_tab"
    const val KEY_RESTORE_OFFER_SHOWN = "restore_offer_shown"

    /** Every key this facade owns, for contract tests and allowlists. */
    val ALL_KEYS: List<String> = listOf(
        KEY_CROSSFADE_ENABLED,
        KEY_CROSSFADE_DURATION,
        KEY_FADE_IN,
        KEY_REPLAY_GAIN,
        KEY_AUTO_DJ,
        KEY_FILTER_SHORT_AUDIO,
        KEY_REVERB_PRESET,
        KEY_PLAYBACK_SPEED,
        KEY_BLUETOOTH_RESUME,
        KEY_BLUETOOTH_STOP,
        KEY_DUCKING,
        KEY_SHAKE_TO_SHUFFLE,
        KEY_SHOW_QUALITY_BADGE,
        KEY_AUTOPLAY_SONG_RADIO,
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
        KEY_AUTO_IMPROVE_METADATA,
        KEY_BACKGROUND_AUTO_SCAN,
        KEY_JANITOR_INITIAL_SCAN_DONE,
        KEY_LAST_TAB,
        KEY_RESTORE_OFFER_SHOWN,
    )

    fun get(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // --- Typed read/write helpers ---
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

    /** Stored as float by settings UI, but historically also as int - read either. */
    fun crossfadeDurationSeconds(context: Context): Float {
        val prefs = get(context)
        return try {
            prefs.getFloat(KEY_CROSSFADE_DURATION, 2.0f)
        } catch (_: ClassCastException) {
            try {
                prefs.getInt(KEY_CROSSFADE_DURATION, 2).toFloat()
            } catch (_: Exception) {
                2.0f
            }
        } catch (_: Exception) {
            2.0f
        }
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

    fun reverbPreset(context: Context, def: Int = 0): Int =
        int(get(context), KEY_REVERB_PRESET, def)

    fun setReverbPreset(context: Context, preset: Int) =
        putInt(context, KEY_REVERB_PRESET, preset)

    fun playbackSpeed(context: Context, def: Float = 1.0f): Float =
        float(get(context), KEY_PLAYBACK_SPEED, def)

    fun resumeOnBluetoothConnect(context: Context): Boolean =
        bool(get(context), KEY_BLUETOOTH_RESUME)

    fun stopOnBluetoothUnplug(context: Context): Boolean =
        bool(get(context), KEY_BLUETOOTH_STOP, true)

    /** Lower the music while another app plays a short sound. On by default. */
    fun isDuckingEnabled(context: Context): Boolean =
        bool(get(context), KEY_DUCKING, true)

    fun isShakeToShuffleEnabled(context: Context): Boolean =
        bool(get(context), KEY_SHAKE_TO_SHUFFLE)

    fun showAudioQualityBadge(context: Context): Boolean =
        bool(get(context), KEY_SHOW_QUALITY_BADGE, true)

    fun isAutoplaySongRadioEnabled(context: Context): Boolean =
        bool(get(context), KEY_AUTOPLAY_SONG_RADIO, true)

    // --- Sort orders ---
    fun trackSortOrder(context: Context, def: String = "ALPHABETICAL"): String =
        string(get(context), KEY_TRACK_SORT_ORDER, def)

    fun setTrackSortOrder(context: Context, value: String) =
        putString(context, KEY_TRACK_SORT_ORDER, value)

    fun trackSortDirection(context: Context, def: String = "ASCENDING"): String =
        string(get(context), KEY_TRACK_SORT_DIRECTION, def)

    fun setTrackSortDirection(context: Context, value: String) =
        putString(context, KEY_TRACK_SORT_DIRECTION, value)

    fun albumSortOrder(context: Context, def: String = "ALPHABETICAL"): String =
        string(get(context), KEY_ALBUM_SORT_ORDER, def)

    fun setAlbumSortOrder(context: Context, value: String) =
        putString(context, KEY_ALBUM_SORT_ORDER, value)

    fun albumSortDirection(context: Context, def: String = "ASCENDING"): String =
        string(get(context), KEY_ALBUM_SORT_DIRECTION, def)

    fun setAlbumSortDirection(context: Context, value: String) =
        putString(context, KEY_ALBUM_SORT_DIRECTION, value)

    // --- Theme and appearance ---
    fun cachedThemeMode(context: Context, def: String = "system"): String =
        string(get(context), KEY_CACHED_THEME_MODE, def)

    fun setCachedThemeMode(context: Context, mode: String) =
        putString(context, KEY_CACHED_THEME_MODE, mode)

    fun cachedColorStyle(context: Context, def: String = "system_colors"): String =
        string(get(context), KEY_CACHED_COLOR_STYLE, def)

    fun setCachedColorStyle(context: Context, style: String) =
        putString(context, KEY_CACHED_COLOR_STYLE, style)

    fun cachedUseCustomFont(context: Context, def: Boolean = true): Boolean =
        bool(get(context), KEY_CACHED_USE_CUSTOM_FONT, def)

    fun setCachedUseCustomFont(context: Context, enabled: Boolean) =
        putBool(context, KEY_CACHED_USE_CUSTOM_FONT, enabled)

    fun isFftVisualizerEnabled(context: Context): Boolean =
        bool(get(context), KEY_FFT_VISUALIZER)

    fun setFftVisualizerEnabled(context: Context, enabled: Boolean) =
        putBool(context, KEY_FFT_VISUALIZER, enabled)

    // --- Lyrics ---
    fun isTapLyricToSeekEnabled(context: Context, def: Boolean = true): Boolean =
        bool(get(context), KEY_TAP_LYRIC_TO_SEEK, def)

    fun setTapLyricToSeekEnabled(context: Context, enabled: Boolean) =
        putBool(context, KEY_TAP_LYRIC_TO_SEEK, enabled)

    fun globalLyricOffsetMs(context: Context): Long =
        long(get(context), KEY_GLOBAL_LYRIC_OFFSET_MS, 0L)

    fun setGlobalLyricOffsetMs(context: Context, ms: Long) =
        putLong(context, KEY_GLOBAL_LYRIC_OFFSET_MS, ms)

    // --- Library and maintenance ---
    fun isAutoImproveMetadataEnabled(context: Context): Boolean =
        bool(get(context), KEY_AUTO_IMPROVE_METADATA)

    fun setAutoImproveMetadataEnabled(context: Context, enabled: Boolean) =
        putBool(context, KEY_AUTO_IMPROVE_METADATA, enabled)

    fun isBackgroundAutoScanEnabled(context: Context): Boolean =
        bool(get(context), KEY_BACKGROUND_AUTO_SCAN)

    fun setBackgroundAutoScanEnabled(context: Context, enabled: Boolean) =
        putBool(context, KEY_BACKGROUND_AUTO_SCAN, enabled)

    /** True when either legacy switch is on; the settings UI shows one switch. */
    fun isAutoImproveOrBackgroundScanEnabled(context: Context): Boolean =
        isAutoImproveMetadataEnabled(context) || isBackgroundAutoScanEnabled(context)

    fun isJanitorInitialScanDone(context: Context): Boolean =
        bool(get(context), KEY_JANITOR_INITIAL_SCAN_DONE)

    fun setJanitorInitialScanDone(context: Context, done: Boolean = true) =
        putBool(context, KEY_JANITOR_INITIAL_SCAN_DONE, done)

    // --- Navigation and one-time prompts ---
    fun lastTab(context: Context, def: Int): Int =
        int(get(context), KEY_LAST_TAB, def)

    fun setLastTab(context: Context, tabId: Int) =
        putInt(context, KEY_LAST_TAB, tabId)

    fun isRestoreOfferShown(context: Context): Boolean =
        bool(get(context), KEY_RESTORE_OFFER_SHOWN)

    fun setRestoreOfferShown(context: Context, shown: Boolean = true) =
        putBool(context, KEY_RESTORE_OFFER_SHOWN, shown)
}
