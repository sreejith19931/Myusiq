package com.music.myusiq.audio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Shared, live-editable configuration for [ParametricEqProcessor], persisted
 * in app_prefs. The processor follows [configVersion] so UI edits apply
 * glitch-free mid-stream.
 *
 * The band JSON is read on the first read of a value, not in
 * Application.onCreate: the equaliser is off in most sessions, and the parse
 * sat on the start-up path before the first row was drawn.
 */
object ParametricEqStore {

    data class Band(
        val freqHz: Double,
        val gainDb: Double,
        val q: Double,
    )

    /** Set by [attach], so the first read can load without a caller context. */
    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var loaded: Boolean = false

    @Volatile
    private var enabledValue: Boolean = false

    @Volatile
    private var preampValue: Double = 0.0

    @Volatile
    private var bandsValue: List<Band> = emptyList()

    val enabled: Boolean
        get() {
            ensureLoaded()
            return enabledValue
        }

    val preampDb: Double
        get() {
            ensureLoaded()
            return preampValue
        }

    val bands: List<Band>
        get() {
            ensureLoaded()
            return bandsValue
        }

    @Volatile
    var configVersion: Long = 0L
        private set

    private const val KEY_ENABLED = "peq_enabled"
    private const val KEY_PREAMP = "peq_preamp_db"
    private const val KEY_BANDS = "peq_bands_json"

    /**
     * Remembers the application context so [ensureLoaded] can run on the first
     * read. Cheap enough for Application.onCreate: it stores one reference and
     * reads no preference.
     */
    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * Loads the stored bands once. Safe from more than one thread; after the
     * first call this is one volatile read.
     */
    fun ensureLoaded() {
        if (loaded) return
        val context = appContext ?: return
        synchronized(this) {
            if (loaded) return
            load(context)
        }
    }

    fun load(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
        enabledValue = prefs.getBoolean(KEY_ENABLED, false)
        preampValue = Double.fromBits(prefs.getLong(KEY_PREAMP, 0.0.toRawBits()))
        bandsValue = parseBandsJson(prefs.getString(KEY_BANDS, null))
        loaded = true
        configVersion++
    }

    fun setEnabled(context: Context, value: Boolean) {
        enabledValue = value
        prefs(context).edit().putBoolean(KEY_ENABLED, value).apply()
        configVersion++
    }

    fun setBands(context: Context, newBands: List<Band>, newPreampDb: Double = preampValue) {
        bandsValue = newBands.filter { it.freqHz > 0.0 }
        preampValue = newPreampDb
        prefs(context).edit()
            .putString(KEY_BANDS, bandsToJson(bandsValue))
            .putLong(KEY_PREAMP, preampValue.toRawBits())
            .apply()

        configVersion++
    }

    fun setPreamp(context: Context, value: Double) {
        preampValue = value
        prefs(context).edit().putLong(KEY_PREAMP, value.toRawBits()).apply()
        configVersion++
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)

    private fun bandsToJson(bands: List<Band>): String {
        val array = JSONArray()
        bands.forEach { b ->
            array.put(JSONObject().apply {
                put("f", b.freqHz)
                put("g", b.gainDb)
                put("q", b.q)
            })
        }
        return array.toString()
    }

    private fun parseBandsJson(json: String?): List<Band> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(json)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                Band(o.optDouble("f", 0.0), o.optDouble("g", 0.0), o.optDouble("q", 1.4))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Parses an AutoEQ parametric CSV. Accepted shapes:
     *  - optional header row ("frequency (Hz),gain (dB),q" — skipped)
     *  - optional "preamp,X,q" row → global preamp
     *  - data rows: frequency,gain,q (extra columns ignored)
     */
    fun parseAutoEqCsv(csv: String): Pair<List<Band>, Double> {
        val bands = mutableListOf<Band>()
        var preamp = 0.0
        var firstRowIsHeader = true
        csv.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            val cols = line.split(',').map { it.trim() }
            if (cols.isEmpty()) return@forEach

            if (cols[0].equals("preamp", ignoreCase = true) || cols[0].equals("preamp (dB)", ignoreCase = true)) {
                preamp = cols.getOrNull(1)?.toDoubleOrNull() ?: 0.0
                return@forEach
            }

            val freq = cols.getOrNull(0)?.toDoubleOrNull()
            val gain = cols.getOrNull(1)?.toDoubleOrNull()
            val q = cols.getOrNull(2)?.toDoubleOrNull()
            if (freq == null || gain == null || q == null) {
                // Header or unsupported row — only treat the very first data-less
                // row as a header; anything else is skipped.
                return@forEach
            }
            if (firstRowIsHeader) firstRowIsHeader = false
            if (freq in 10.0..24000.0) {
                bands.add(Band(freq, gain, q.coerceIn(0.1, 18.0)))
            }
        }
        // Cap the chain at 16 bands to keep CPU sane
        return Pair(bands.take(16), preamp)
    }
}
