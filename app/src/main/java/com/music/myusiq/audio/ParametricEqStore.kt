package com.music.myusiq.audio

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Shared, live-editable configuration for [ParametricEqProcessor], persisted
 * in app_prefs. The processor follows [configVersion] so UI edits apply
 * glitch-free mid-stream.
 *
 * Each audio route (device speaker, wired headphones, Bluetooth) keeps its own
 * parametric profile, following [EqualizerManager.activeHardwareRoute] through
 * [selectRoute]. The old single profile (peq_enabled, peq_preamp_db,
 * peq_bands_json) is copied to all three routes once on first load, so an
 * update changes nothing for existing users and old backups still restore.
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

    const val ROUTE_COUNT = 3
    const val KEY_MIGRATED = "peq_route_migrated"

    // Limits and steps shared with the controls in EqualizerFragment.
    const val MIN_FREQUENCY_HZ = 10.0
    const val MAX_FREQUENCY_HZ = 24000.0
    const val MIN_GAIN_DB = -12.0
    const val MAX_GAIN_DB = 12.0
    const val GAIN_STEP_DB = 0.5
    const val MIN_Q = 0.2
    const val MAX_Q = 16.0
    const val Q_STEP = 0.1
    const val MIN_PREAMP_DB = -12.0
    const val MAX_PREAMP_DB = 12.0
    const val PREAMP_STEP_DB = 0.5
    private const val LEGACY_ENABLED = "peq_enabled"
    private const val LEGACY_PREAMP = "peq_preamp_db"
    private const val LEGACY_BANDS = "peq_bands_json"
    private const val ROUTE_ENABLED = "enabled"
    private const val ROUTE_PREAMP = "preamp_db"
    private const val ROUTE_BANDS = "bands_json"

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

    /** 0 = speaker, 1 = wired, 2 = Bluetooth. */
    @Volatile
    var activeRoute: Int = 0
        private set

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

    /** One consistent read for the audio processor. */
    data class Snapshot(
        val enabled: Boolean,
        val bands: List<Band>,
        val preampDb: Double,
        val version: Long,
    )

    fun snapshot(): Snapshot = Snapshot(enabled, bands, preampDb, configVersion)

    fun sanitizeRoute(route: Int): Int = route.coerceIn(0, ROUTE_COUNT - 1)

    private fun snap(value: Double, min: Double, max: Double, step: Double): Double {
        val clamped = value.coerceIn(min, max)
        val steps = kotlin.math.round((clamped - min) / step)
        return (kotlin.math.round((min + steps * step) * 1_000_000.0) / 1_000_000.0)
            .coerceIn(min, max)
    }

    fun sanitizeFrequency(value: Double): Double =
        if (value.isFinite()) value.coerceIn(MIN_FREQUENCY_HZ, MAX_FREQUENCY_HZ) else 1000.0

    fun snapGain(value: Double): Double =
        if (value.isFinite()) snap(value, MIN_GAIN_DB, MAX_GAIN_DB, GAIN_STEP_DB) else 0.0

    fun snapQ(value: Double): Double =
        if (value.isFinite()) snap(value, MIN_Q, MAX_Q, Q_STEP) else 1.4

    fun snapPreamp(value: Double): Double =
        if (value.isFinite()) snap(value, MIN_PREAMP_DB, MAX_PREAMP_DB, PREAMP_STEP_DB) else 0.0

    /** Keeps every stored or imported band inside the ranges the UI sliders can show. */
    fun sanitizeBand(band: Band): Band = Band(
        freqHz = sanitizeFrequency(band.freqHz),
        gainDb = snapGain(band.gainDb),
        q = snapQ(band.q),
    )

    fun routeKey(route: Int, name: String): String = "peq_route_${sanitizeRoute(route)}_$name"

    /**
     * Remembers the application context so [ensureLoaded] can run on the first
     * read. Cheap enough for Application.onCreate: it stores one reference and
     * reads no preference.
     */
    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * Loads the stored profile once. Safe from more than one thread; after the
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
        val ctx = context.applicationContext
        val prefs = prefs(ctx)
        synchronized(this) {
            seedRoutesIfNeeded(prefs)
            readRoute(prefs, activeRoute)
            loaded = true
            configVersion++
        }
    }

    /**
     * Switches the whole parametric profile (enable, preamp, bands) to the
     * given audio route, and reloads the stored values for it.
     */
    fun selectRoute(context: Context, route: Int) {
        val ctx = context.applicationContext
        val prefs = prefs(ctx)
        val safeRoute = sanitizeRoute(route)
        synchronized(this) {
            seedRoutesIfNeeded(prefs)
            activeRoute = safeRoute
            readRoute(prefs, safeRoute)
            loaded = true
            configVersion++
        }
    }

    fun setEnabled(context: Context, value: Boolean) {
        enabledValue = value
        val prefs = prefs(context)
        seedRoutesIfNeeded(prefs)
        prefs.edit().putBoolean(routeKey(activeRoute, ROUTE_ENABLED), value).apply()
        loaded = true
        configVersion++
    }

    fun setBands(context: Context, newBands: List<Band>, newPreampDb: Double = preampValue) {
        bandsValue = newBands.filter { it.freqHz > 0.0 }.map { sanitizeBand(it) }
        preampValue = snapPreamp(newPreampDb)
        val prefs = prefs(context)
        seedRoutesIfNeeded(prefs)
        prefs.edit()
            .putString(routeKey(activeRoute, ROUTE_BANDS), bandsToJson(bandsValue))
            .putLong(routeKey(activeRoute, ROUTE_PREAMP), preampValue.toRawBits())
            .apply()
        loaded = true
        configVersion++
    }

    fun setPreamp(context: Context, value: Double) {
        val safe = snapPreamp(value)
        preampValue = safe
        val prefs = prefs(context)
        seedRoutesIfNeeded(prefs)
        prefs.edit().putLong(routeKey(activeRoute, ROUTE_PREAMP), safe.toRawBits()).apply()
        loaded = true
        configVersion++
    }

    /**
     * One-time copy of the old single profile into all three routes. An old
     * backup has no [KEY_MIGRATED] and only the old keys, so a restore gets the
     * same copy on its first load.
     */
    private fun seedRoutesIfNeeded(prefs: SharedPreferences) {
        if (prefs.getBoolean(KEY_MIGRATED, false)) return
        val enabled = prefs.getBoolean(LEGACY_ENABLED, false)
        val preamp = prefs.getLong(LEGACY_PREAMP, 0.0.toRawBits())
        val bands = prefs.getString(LEGACY_BANDS, null)
        val editor = prefs.edit()
        for (route in 0 until ROUTE_COUNT) {
            editor.putBoolean(routeKey(route, ROUTE_ENABLED), enabled)
            editor.putLong(routeKey(route, ROUTE_PREAMP), preamp)
            editor.putString(routeKey(route, ROUTE_BANDS), bands)
        }
        editor.putBoolean(KEY_MIGRATED, true)
        editor.apply()
    }

    private fun readRoute(prefs: SharedPreferences, route: Int) {
        enabledValue = prefs.getBoolean(routeKey(route, ROUTE_ENABLED), false)
        preampValue = snapPreamp(
            Double.fromBits(prefs.getLong(routeKey(route, ROUTE_PREAMP), 0.0.toRawBits()))
        )
        bandsValue = parseBandsJson(prefs.getString(routeKey(route, ROUTE_BANDS), null))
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
                val f = o.optDouble("f", 0.0)
                if (!f.isFinite() || f <= 0.0) return@mapNotNull null
                sanitizeBand(Band(f, o.optDouble("g", 0.0), o.optDouble("q", 1.4)))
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
            if (freq == null || gain == null || q == null ||
                !freq.isFinite() || !gain.isFinite() || !q.isFinite()
            ) {
                // Header, NaN or unsupported row.
                return@forEach
            }
            if (firstRowIsHeader) firstRowIsHeader = false
            if (freq in MIN_FREQUENCY_HZ..MAX_FREQUENCY_HZ) {
                bands.add(sanitizeBand(Band(freq, gain, q)))
            }
        }
        // Cap the chain at 16 bands to keep CPU sane
        return Pair(bands.take(16), snapPreamp(preamp))
    }
}
