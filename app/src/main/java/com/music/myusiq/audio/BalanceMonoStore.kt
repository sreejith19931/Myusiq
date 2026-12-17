package com.music.myusiq.audio

import android.content.Context
import com.music.myusiq.utils.MyusiqPrefs

/**
 * Shared, live-editable balance and mono settings, persisted in app_prefs.
 * [BalanceMonoProcessor] reads [config] for every buffer, so an edit applies
 * without restarting playback.
 */
object BalanceMonoStore {
    @Volatile
    private var appContext: Context? = null

    @Volatile
    var balance: Float = 0f
        private set

    @Volatile
    var mono: Boolean = false
        private set

    @Volatile
    var configVersion: Long = 0L
        private set

    val config: BalanceMonoConfig
        get() = BalanceMonoConfig(balance, mono)

    fun attach(context: Context) {
        appContext = context.applicationContext
        load(context)
    }

    fun load(context: Context) {
        val ctx = context.applicationContext
        balance = BalanceMonoMath.sanitizeBalance(MyusiqPrefs.audioBalance(ctx))
        mono = MyusiqPrefs.audioMonoEnabled(ctx)
        configVersion++
    }

    fun setBalance(context: Context, value: Float) {
        val safe = BalanceMonoMath.sanitizeBalance(value)
        balance = safe
        prefs(context).edit().putFloat(MyusiqPrefs.KEY_AUDIO_BALANCE, safe).apply()
        configVersion++
    }

    fun setMono(context: Context, enabled: Boolean) {
        mono = enabled
        prefs(context).edit().putBoolean(MyusiqPrefs.KEY_AUDIO_MONO, enabled).apply()
        configVersion++
    }

    private fun prefs(context: Context) =
        (appContext ?: context.applicationContext).getSharedPreferences(MyusiqPrefs.PREFS_NAME, Context.MODE_PRIVATE)
}
