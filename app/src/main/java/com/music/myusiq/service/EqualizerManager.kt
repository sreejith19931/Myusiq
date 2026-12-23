package com.music.myusiq.service

import android.content.Context
import android.content.SharedPreferences
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import com.music.myusiq.utils.AppLog as Log
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
object EqualizerManager {
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    @Suppress("DEPRECATION")
    private var virtualizer: Virtualizer? = null
    private var presetReverb: PresetReverb? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null

    private var currentAudioSessionId: Int = 0
    private const val PREFS_NAME = "music_player_equalizer_settings"
    const val PROFILE_SPEAKER = 0
    const val PROFILE_WIRED = 1
    const val PROFILE_BLUETOOTH = 2

    private var equalizerSecondary: Equalizer? = null
    private var bassBoostSecondary: BassBoost? = null
    @Suppress("DEPRECATION")
    private var virtualizerSecondary: Virtualizer? = null
    private var presetReverbSecondary: PresetReverb? = null
    private var loudnessEnhancerSecondary: LoudnessEnhancer? = null
    private var secondaryAudioSessionId: Int = 0

    private var currentActiveProfile = PROFILE_SPEAKER

    private val _isEqualizerEnabled = MutableStateFlow(value = false)
    val isEqualizerEnabled: StateFlow<Boolean> = _isEqualizerEnabled.asStateFlow()
    private val _activeHardwareRoute = MutableStateFlow(PROFILE_SPEAKER)
    val activeHardwareRoute: StateFlow<Int> = _activeHardwareRoute.asStateFlow()
    private val _activePreset = MutableStateFlow("Flat")
    val activePreset: StateFlow<String> = _activePreset.asStateFlow()

    private val _bassBoostStrength = MutableStateFlow<Short>(0)
    val bassBoostStrength: StateFlow<Short> = _bassBoostStrength.asStateFlow()

    private val _virtualizerStrength = MutableStateFlow<Short>(0)
    val virtualizerStrength: StateFlow<Short> = _virtualizerStrength.asStateFlow()

    private val _presetReverbPreset = MutableStateFlow<Short>(0)
    val presetReverbPreset: StateFlow<Short> = _presetReverbPreset.asStateFlow()

    private val _loudnessGain = MutableStateFlow(0)
    val loudnessGain: StateFlow<Int> = _loudnessGain.asStateFlow()

    // One ordered IO lane for preference writes. Every write captures its
    // profile before dispatch and uses commit() so a quick app kill cannot
    // drop the last EQ change.
    private val storageIoScope = CoroutineScope(Dispatchers.IO.limitedParallelism(1) + Job())
    private val storageWriteLock = Any()

    private fun persist(context: Context, block: SharedPreferences.Editor.() -> Unit) {
        val appContext = context.applicationContext
        storageIoScope.launch {
            synchronized(storageWriteLock) {
                try {
                    val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val editor = prefs.edit()
                    editor.block()
                    if (!editor.commit()) {
                        Log.w("EqualizerManager", "EQ preference commit failed")
                    }
                } catch (e: Exception) {
                    Log.e("EqualizerManager", "Could not save EQ preference", e)
                }
            }
        }
    }

    val TEN_BAND_FREQUENCIES = intArrayOf(31, 63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    private val currentLoaded10BandGains = ShortArray(10)

    val presetsMap = mapOf(
        "Flat"         to shortArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
        "Classical"    to shortArrayOf(500, 400, 300, 200, -100, -200, 200, 400, 500, 600),
        "Pop"          to shortArrayOf(-200, -100, 0, 200, 400, 500, 300, 100, -100, -200),
        "Rock"         to shortArrayOf(600, 500, 300, 100, -100, -200, 100, 300, 500, 700),
        "Bass Boost"   to shortArrayOf(900, 800, 600, 400, 200, 0, 0, 0, 0, 0),
        "Treble Boost" to shortArrayOf(0, 0, 0, 0, 0, 200, 400, 600, 800, 1000),
        "Vocal Focus"  to shortArrayOf(-400, -300, -100, 200, 500, 600, 400, 100, -200, -300),
        "Custom"       to shortArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
    )

    @Synchronized
    fun initEqualizer(context: Context, audioSessionId: Int) {
        if (audioSessionId <= 0) return

        // If it's already the primary, nothing to do
        if (currentAudioSessionId == audioSessionId && equalizer != null) return

        // If it's the secondary, promote it to primary
        if (secondaryAudioSessionId == audioSessionId && equalizerSecondary != null) {
            val oldEq = equalizer
            val oldBb = bassBoost
            val oldVirt = virtualizer
            val oldRev = presetReverb
            val oldLoud = loudnessEnhancer
            val oldId = currentAudioSessionId

            equalizer = equalizerSecondary
            bassBoost = bassBoostSecondary
            virtualizer = virtualizerSecondary
            presetReverb = presetReverbSecondary
            loudnessEnhancer = loudnessEnhancerSecondary
            currentAudioSessionId = secondaryAudioSessionId

            equalizerSecondary = oldEq
            bassBoostSecondary = oldBb
            virtualizerSecondary = oldVirt
            presetReverbSecondary = oldRev
            loudnessEnhancerSecondary = oldLoud
            secondaryAudioSessionId = oldId
            return
        }

        // Otherwise, initialize it as the primary and move the current primary to secondary
        try {
            releaseSecondaryInstance()

            equalizerSecondary = equalizer
            bassBoostSecondary = bassBoost
            virtualizerSecondary = virtualizer
            presetReverbSecondary = presetReverb
            loudnessEnhancerSecondary = loudnessEnhancer
            secondaryAudioSessionId = currentAudioSessionId

            currentAudioSessionId = audioSessionId
            try {
                equalizer = Equalizer(0, audioSessionId)

                try {
                    bassBoost = BassBoost(0, audioSessionId)
                } catch (e: Exception) {
                    Log.e("EqualizerManager", "Failed to create BassBoost instance", e)
                    bassBoost = null
                }

                try {
                    @Suppress("DEPRECATION")
                    virtualizer = Virtualizer(0, audioSessionId)
                    try {
                        @Suppress("DEPRECATION")
                        virtualizer?.forceVirtualizationMode(Virtualizer.VIRTUALIZATION_MODE_BINAURAL)
                    } catch (_: Exception) {}
                } catch (e: Exception) {
                    Log.e("EqualizerManager", "Failed to create Virtualizer instance", e)
                    virtualizer = null
                }

                try {
                    presetReverb = PresetReverb(0, audioSessionId)
                } catch (e: Exception) {
                    Log.e("EqualizerManager", "Failed to create PresetReverb instance", e)
                    presetReverb = null
                }

                try {
                    loudnessEnhancer = LoudnessEnhancer(audioSessionId)
                } catch (e: Exception) {
                    Log.e("EqualizerManager", "Failed to create LoudnessEnhancer instance", e)
                    loudnessEnhancer = null
                }

                loadProfileSettings(context.applicationContext, currentActiveProfile)
            } catch (e: Exception) {
                Log.e("EqualizerManager", "Failed to create Equalizer instance", e)
                equalizer = null
            }
        } catch (e: Exception) {
            Log.e("EqualizerManager", "Error in initEqualizer wrapper", e)
        }
    }

    private fun releaseSecondaryInstance() {
        runCatching { equalizerSecondary?.enabled = false }
        runCatching { equalizerSecondary?.release() }
        runCatching { bassBoostSecondary?.enabled = false }
        runCatching { bassBoostSecondary?.release() }
        runCatching { virtualizerSecondary?.enabled = false }
        runCatching { virtualizerSecondary?.release() }
        runCatching { presetReverbSecondary?.enabled = false }
        runCatching { presetReverbSecondary?.release() }
        runCatching { loudnessEnhancerSecondary?.enabled = false }
        runCatching { loudnessEnhancerSecondary?.release() }

        equalizerSecondary = null
        bassBoostSecondary = null
        virtualizerSecondary = null
        presetReverbSecondary = null
        loudnessEnhancerSecondary = null
    }

    private fun get10BandLevelsForProfile(context: Context, profileIndex: Int): ShortArray {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val gains = ShortArray(10)
        for (i in 0 until 10) {
            gains[i] = prefs.getInt("eq_prof_${profileIndex}_custom_band_$i", 0).toShort()
        }
        return gains
    }

    private fun apply10BandLevelsToEqualizer(eq: Equalizer?, gains: ShortArray) {
        if (eq == null) return
        try {
            val numHwBands = eq.numberOfBands.toInt()
            if (numHwBands <= 0) return

            val hwFreqs = IntArray(numHwBands) { i -> eq.getCenterFreq(i.toShort()) / 1000 }
            val hwRange = eq.bandLevelRange
            val minLevel = hwRange[0]
            val maxLevel = hwRange[1]

            for (h in 0 until numHwBands) {
                val hFreq = hwFreqs[h].toDouble().coerceAtLeast(1.0)
                val logHFreq = ln(hFreq)

                var totalWeight = 0.0
                var weightedGain = 0.0

                for (i in 0 until gains.size.coerceAtMost(TEN_BAND_FREQUENCIES.size)) {
                    val bandFreq = TEN_BAND_FREQUENCIES[i].toDouble()
                    val logBandFreq = ln(bandFreq)
                    val dist = abs(logHFreq - logBandFreq)
                    val weight = exp(- (dist * dist) / 0.5)
                    weightedGain += gains[i] * weight
                    totalWeight += weight
                }

                val finalGain = if (totalWeight > 0.0) (weightedGain / totalWeight).toInt().toShort() else 0.toShort()
                val clampedGain = finalGain.coerceIn(minLevel, maxLevel)
                eq.setBandLevel(h.toShort(), clampedGain)
            }
        } catch (e: Exception) {
            Log.e("EqualizerManager", "Error applying 10-band levels to HW Equalizer", e)
        }
    }

    @Synchronized
    private fun applyToInstance(
        eq: Equalizer?,
        bb: BassBoost?,
        virt: Virtualizer?,
        rev: PresetReverb?,
        loud: LoudnessEnhancer?,
        context: Context,
        presetName: String,
        isEnabled: Boolean
    ) {
        val gains = if (presetName == "Custom") {
            get10BandLevelsForProfile(context, currentActiveProfile)
        } else {
            getAllPresets(context)[presetName] ?: ShortArray(10)
        }
        System.arraycopy(gains, 0, currentLoaded10BandGains, 0, gains.size.coerceAtMost(10))

        eq?.let {
            try {
                it.enabled = isEnabled
                apply10BandLevelsToEqualizer(it, currentLoaded10BandGains)
            } catch (e: Exception) {
                Log.e("EqualizerManager", "Error applying EQ settings", e)
            }
        }

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // Bass Boost
        val savedBass = prefs.getInt("eq_prof_${currentActiveProfile}_bass_boost", 0).toShort()
        _bassBoostStrength.value = savedBass
        bb?.let {
            try {
                it.setStrength(savedBass)
            } catch (e: Exception) {
                Log.e("EqualizerManager", "Error setting BassBoost strength", e)
            }
            try {
                it.enabled = isEnabled
            } catch (e: Exception) {
                Log.e("EqualizerManager", "Error enabling BassBoost", e)
            }
        }

        // Virtualizer
        val savedVirt = prefs.getInt("eq_prof_${currentActiveProfile}_virtualizer", 0).toShort()
        _virtualizerStrength.value = savedVirt
        virt?.let {
            try {
                @Suppress("DEPRECATION")
                it.forceVirtualizationMode(Virtualizer.VIRTUALIZATION_MODE_BINAURAL)
            } catch (_: Exception) {}
            try {
                it.setStrength(savedVirt)
            } catch (e: Exception) {
                Log.e("EqualizerManager", "Error setting Virtualizer strength", e)
            }
            try {
                it.enabled = isEnabled
            } catch (e: Exception) {
                Log.e("EqualizerManager", "Error enabling Virtualizer", e)
            }
        }

        // Preset Reverb
        val savedRev = prefs.getInt("eq_prof_${currentActiveProfile}_reverb", 0).toShort()
        _presetReverbPreset.value = savedRev
        rev?.let {
            try {
                it.preset = savedRev
                it.enabled = isEnabled && savedRev > 0
            } catch (e: Exception) {
                Log.e("EqualizerManager", "Error applying PresetReverb", e)
            }
        }

        // Loudness Enhancer
        val savedLoud = prefs.getInt("eq_prof_${currentActiveProfile}_loudness", 0)
        _loudnessGain.value = savedLoud
        loud?.let {
            try {
                it.setTargetGain(savedLoud)
                it.enabled = isEnabled && savedLoud > 0
            } catch (e: Exception) {
                Log.e("EqualizerManager", "Error applying LoudnessEnhancer", e)
            }
        }
    }

    private fun saveEqualizerEnabledState(context: Context, isEnabled: Boolean, profile: Int = currentActiveProfile) {
        persist(context) { putBoolean("eq_enabled_prof_$profile", isEnabled) }
    }

    @Synchronized
    fun setBassBoostStrength(context: Context, strength: Short) {
        val profile = currentActiveProfile
        _bassBoostStrength.value = strength

        if (strength > 0 && !_isEqualizerEnabled.value) {
            _isEqualizerEnabled.value = true
            saveEqualizerEnabledState(context, true, profile)
        }

        val isEnabled = _isEqualizerEnabled.value

        fun applyTo(bb: BassBoost?) {
            bb?.let {
                try {
                    it.setStrength(strength)
                } catch (e: Exception) {
                    Log.e("EqualizerManager", "Error setting BassBoost strength", e)
                }
                try {
                    it.enabled = isEnabled
                } catch (e: Exception) {
                    Log.e("EqualizerManager", "Error enabling BassBoost", e)
                }
            }
        }

        applyTo(bassBoost)
        applyTo(bassBoostSecondary)

        persist(context) {
            putInt("eq_prof_${profile}_bass_boost", strength.toInt())
        }
    }

    @Synchronized
    fun setVirtualizerStrength(context: Context, strength: Short) {
        val profile = currentActiveProfile
        _virtualizerStrength.value = strength

        if (strength > 0 && !_isEqualizerEnabled.value) {
            _isEqualizerEnabled.value = true
            saveEqualizerEnabledState(context, true, profile)
        }

        val isEnabled = _isEqualizerEnabled.value

        fun applyTo(v: Virtualizer?) {
            v?.let {
                try {
                    @Suppress("DEPRECATION")
                    it.forceVirtualizationMode(Virtualizer.VIRTUALIZATION_MODE_BINAURAL)
                } catch (_: Exception) {}
                try {
                    it.setStrength(strength)
                } catch (e: Exception) {
                    Log.e("EqualizerManager", "Error setting Virtualizer strength", e)
                }
                try {
                    it.enabled = isEnabled
                } catch (e: Exception) {
                    Log.e("EqualizerManager", "Error enabling Virtualizer", e)
                }
            }
        }

        applyTo(virtualizer)
        applyTo(virtualizerSecondary)

        persist(context) {
            putInt("eq_prof_${profile}_virtualizer", strength.toInt())
        }
    }

    @Synchronized
    fun setPresetReverb(context: Context, preset: Short) {
        val profile = currentActiveProfile
        _presetReverbPreset.value = preset
        if (preset > 0 && !_isEqualizerEnabled.value) {
            _isEqualizerEnabled.value = true
            saveEqualizerEnabledState(context, true, profile)
        }

        val isEnabled = _isEqualizerEnabled.value && preset > 0

        try {
            presetReverb?.let {
                it.preset = preset
                it.enabled = isEnabled
            }
            presetReverbSecondary?.let {
                it.preset = preset
                it.enabled = isEnabled
            }
        } catch (e: Exception) {
            Log.e("EqualizerManager", "Error setting PresetReverb", e)
        }

        persist(context) {
            putInt("eq_prof_${profile}_reverb", preset.toInt())
        }
    }

    @Synchronized
    fun setLoudnessGain(context: Context, gainmB: Int) {
        val profile = currentActiveProfile
        _loudnessGain.value = gainmB
        if (gainmB > 0 && !_isEqualizerEnabled.value) {
            _isEqualizerEnabled.value = true
            saveEqualizerEnabledState(context, true, profile)
        }

        val isEnabled = _isEqualizerEnabled.value && gainmB > 0

        try {
            loudnessEnhancer?.let {
                it.setTargetGain(gainmB)
                it.enabled = isEnabled
            }
            loudnessEnhancerSecondary?.let {
                it.setTargetGain(gainmB)
                it.enabled = isEnabled
            }
        } catch (e: Exception) {
            Log.e("EqualizerManager", "Error setting LoudnessEnhancer gain", e)
        }

        persist(context) {
            putInt("eq_prof_${profile}_loudness", gainmB)
        }
    }

    fun getUserCustomPresets(context: Context): Map<String, ShortArray> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return parseUserCustomPresets(prefs.getString("user_custom_presets_json", "{}"))
    }

    private fun parseUserCustomPresets(jsonStr: String?): MutableMap<String, ShortArray> {
        val map = mutableMapOf<String, ShortArray>()
        try {
            val json = org.json.JSONObject(jsonStr ?: "{}")
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val array = json.getJSONArray(key)
                val shorts = ShortArray(array.length())
                for (i in 0 until array.length()) {
                    shorts[i] = array.getInt(i).toShort()
                }
                map[key] = shorts
            }
        } catch (_: Exception) {}
        return map
    }

    private fun encodeUserCustomPresets(presets: Map<String, ShortArray>): String {
        val json = org.json.JSONObject()
        presets.forEach { (k, v) ->
            val arr = org.json.JSONArray()
            v.forEach { arr.put(it.toInt()) }
            json.put(k, arr)
        }
        return json.toString()
    }

    /**
     * Read-modify-write of the custom preset map on the same ordered IO lane
     * as [persist], with commit() inside the lock, so two quick saves/deletes
     * cannot drop each other or race with other EQ preference writes.
     */
    private fun updateUserCustomPresets(
        context: Context,
        change: (MutableMap<String, ShortArray>) -> Unit,
    ) {
        val appContext = context.applicationContext
        storageIoScope.launch {
            synchronized(storageWriteLock) {
                try {
                    val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val current = parseUserCustomPresets(prefs.getString("user_custom_presets_json", "{}"))
                    change(current)
                    if (!prefs.edit().putString("user_custom_presets_json", encodeUserCustomPresets(current)).commit()) {
                        Log.w("EqualizerManager", "Custom preset commit failed")
                    }
                } catch (e: Exception) {
                    Log.e("EqualizerManager", "Could not save custom presets", e)
                }
            }
        }
    }

    fun saveUserCustomPreset(context: Context, presetName: String, bandLevels: ShortArray) {
        val copy = bandLevels.copyOf()
        updateUserCustomPresets(context) { current -> current[presetName] = copy }
    }

    fun deleteUserCustomPreset(context: Context, presetName: String) {
        updateUserCustomPresets(context) { current -> current.remove(presetName) }
    }

    fun getAllPresets(context: Context): Map<String, ShortArray> {
        return presetsMap + getUserCustomPresets(context)
    }

    fun updateDetectedHardwareRoute(profileIndex: Int) {
        _activeHardwareRoute.value = profileIndex
    }

    fun detectActiveAudioProfile(audioManager: android.media.AudioManager): Int {
        val devices = audioManager.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
        for (device in devices) {
            when (device.type) {
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                android.media.AudioDeviceInfo.TYPE_HEARING_AID,
                android.media.AudioDeviceInfo.TYPE_BLE_HEADSET,
                android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER -> return PROFILE_BLUETOOTH

                android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
                android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
                android.media.AudioDeviceInfo.TYPE_USB_DEVICE -> return PROFILE_WIRED

                else -> {}
            }
        }
        return PROFILE_SPEAKER
    }

    @Synchronized
    fun handleAudioDeviceRouting(context: Context, audioManager: android.media.AudioManager) {
        val detectedProfile = detectActiveAudioProfile(audioManager)
        _activeHardwareRoute.value = detectedProfile
        if (currentActiveProfile != detectedProfile) {
            switchProfile(context, detectedProfile)
            Log.d("EqualizerManager", "Auto-switched EQ profile to $detectedProfile")
        } else {
            // Same route as before: still make sure the parametric store is
            // pointing at it (it may have started on the speaker profile).
            com.music.myusiq.audio.ParametricEqStore.selectRoute(context.applicationContext, detectedProfile)
        }
    }

    @Synchronized
    fun switchProfile(context: Context, profileIndex: Int) {
        currentActiveProfile = profileIndex
        // The parametric EQ keeps one profile per route too, so the device
        // selector switches both equalisers together.
        com.music.myusiq.audio.ParametricEqStore.selectRoute(context.applicationContext, profileIndex)
        loadProfileSettings(context.applicationContext, profileIndex)
    }

    @Synchronized
    private fun loadProfileSettings(context: Context, profileIndex: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val isEnabled = prefs.getBoolean("eq_enabled_prof_$profileIndex", false)
        val activePresetName = prefs.getString("eq_prof_${profileIndex}_active_preset", "Flat") ?: "Flat"

        _activePreset.value = activePresetName
        _isEqualizerEnabled.value = isEnabled
        applyToInstance(
            equalizer, bassBoost, virtualizer, presetReverb, loudnessEnhancer,
            context, activePresetName, isEnabled
        )
        applyToInstance(
            equalizerSecondary, bassBoostSecondary, virtualizerSecondary, presetReverbSecondary, loudnessEnhancerSecondary,
            context, activePresetName, isEnabled
        )
    }

    @Synchronized
    fun applyPresetToHardware(context: Context, presetName: String, saveState: Boolean = true): Boolean {
        val allPresets = getAllPresets(context)
        if (!allPresets.containsKey(presetName)) return false
        _activePreset.value = presetName

        val isEnabled = _isEqualizerEnabled.value
        applyToInstance(
            equalizer, bassBoost, virtualizer, presetReverb, loudnessEnhancer,
            context, presetName, isEnabled
        )
        applyToInstance(
            equalizerSecondary, bassBoostSecondary, virtualizerSecondary, presetReverbSecondary, loudnessEnhancerSecondary,
            context, presetName, isEnabled
        )

        if (saveState) {
            val profile = currentActiveProfile
            persist(context) {
                putString("eq_prof_${profile}_active_preset", presetName)
            }
        }
        return true
    }

    fun getActivePresetForProfile(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString("eq_prof_${currentActiveProfile}_active_preset", "Flat") ?: "Flat"
    }

    @Synchronized
    fun toggleEqualizer(context: Context, isEnabled: Boolean) {
        val profile = currentActiveProfile
        _isEqualizerEnabled.value = isEnabled
        try {
            if (!isEnabled) {
                // Zero out parameters before unhooking DSP nodes to avoid AudioFlinger transient volume spikes
                try { bassBoost?.setStrength(0) } catch (_: Exception) {}
                try { bassBoostSecondary?.setStrength(0) } catch (_: Exception) {}
                try { virtualizer?.setStrength(0) } catch (_: Exception) {}
                try { virtualizerSecondary?.setStrength(0) } catch (_: Exception) {}
                apply10BandLevelsToEqualizer(equalizer, ShortArray(10))
                apply10BandLevelsToEqualizer(equalizerSecondary, ShortArray(10))
            } else {
                apply10BandLevelsToEqualizer(equalizer, currentLoaded10BandGains)
                apply10BandLevelsToEqualizer(equalizerSecondary, currentLoaded10BandGains)
                try { bassBoost?.setStrength(_bassBoostStrength.value) } catch (_: Exception) {}
                try { bassBoostSecondary?.setStrength(_bassBoostStrength.value) } catch (_: Exception) {}
                try { virtualizer?.setStrength(_virtualizerStrength.value) } catch (_: Exception) {}
                try { virtualizerSecondary?.setStrength(_virtualizerStrength.value) } catch (_: Exception) {}
            }

            equalizer?.enabled = isEnabled
            equalizerSecondary?.enabled = isEnabled

            bassBoost?.enabled = isEnabled
            bassBoostSecondary?.enabled = isEnabled

            virtualizer?.enabled = isEnabled
            virtualizerSecondary?.enabled = isEnabled

            val savedRev = _presetReverbPreset.value
            presetReverb?.enabled = isEnabled && savedRev > 0
            presetReverbSecondary?.enabled = isEnabled && savedRev > 0

            val savedLoud = _loudnessGain.value
            loudnessEnhancer?.enabled = isEnabled && savedLoud > 0
            loudnessEnhancerSecondary?.enabled = isEnabled && savedLoud > 0
        } catch (e: Exception) {
            Log.e("EqualizerManager", "Error toggling equalizer", e)
        }

        saveEqualizerEnabledState(context, isEnabled, profile)
    }

    fun getNumberOfBands(): Short = 10.toShort()

    fun getCenterFrequency(band: Short): Int {
        val index = band.toInt()
        if (index in TEN_BAND_FREQUENCIES.indices) {
            return TEN_BAND_FREQUENCIES[index] * 1000
        }
        return 0
    }

    fun getBandLevelRange(): ShortArray = shortArrayOf(-1500, 1500)

    @Synchronized
    fun getBandLevel(band: Short): Short {
        val index = band.toInt()
        if (index in 0 until 10) {
            return currentLoaded10BandGains[index]
        }
        return 0
    }

    @Synchronized
    fun setBandLevel(context: Context, band: Short, level: Short) {
        val bIndex = band.toInt()
        if (bIndex !in 0 until 10) return
        val profile = currentActiveProfile

        currentLoaded10BandGains[bIndex] = level
        _activePreset.value = "Custom"

        if (!_isEqualizerEnabled.value) {
            _isEqualizerEnabled.value = true
            saveEqualizerEnabledState(context, true, profile)
        }

        equalizer?.let {
            it.enabled = _isEqualizerEnabled.value
            apply10BandLevelsToEqualizer(it, currentLoaded10BandGains)
        }
        equalizerSecondary?.let {
            it.enabled = _isEqualizerEnabled.value
            apply10BandLevelsToEqualizer(it, currentLoaded10BandGains)
        }

        persist(context) {
            putInt("eq_prof_${profile}_custom_band_$bIndex", level.toInt())
            putString("eq_prof_${profile}_active_preset", "Custom")
        }
    }

    fun saveCustomPresetSelection(context: Context, profileIndex: Int) {
        _activePreset.value = "Custom"
        persist(context) {
            putString("eq_prof_${profileIndex}_active_preset", "Custom")
        }
    }

    @Synchronized
    fun release() {
        runCatching { equalizer?.enabled = false }
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.enabled = false }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.enabled = false }
        runCatching { virtualizer?.release() }
        runCatching { presetReverb?.enabled = false }
        runCatching { presetReverb?.release() }
        runCatching { loudnessEnhancer?.enabled = false }
        runCatching { loudnessEnhancer?.release() }

        releaseSecondaryInstance()

        equalizer = null
        bassBoost = null
        virtualizer = null
        presetReverb = null
        loudnessEnhancer = null
        equalizerSecondary = null
        currentAudioSessionId = 0
        secondaryAudioSessionId = 0
        _isEqualizerEnabled.value = false
    }
}