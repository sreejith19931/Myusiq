package com.music.myusiq

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import com.music.myusiq.data.AppDatabase
import com.music.myusiq.service.PlaybackPersistence
import com.music.myusiq.ui.ThemeSettingsManager
import com.music.myusiq.utils.AppLog
import com.music.myusiq.utils.CrashLog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine

class MainApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val database: AppDatabase by lazy { DatabaseProvider.getDatabase(this) }
    companion object {
        lateinit var appContext: Context
            private set
    }
    val playbackPersistence: PlaybackPersistence by lazy {
        PlaybackPersistence(this)
    }

    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
        // A crash from the last run is offered in the next bug report.
        CrashLog.install(this)
        AppLog.i("MainApplication", "Myusiq started")
        // Move legacy scrobble secrets out of app_prefs before any backup can
        // export the file (R4). Cheap: only touches prefs when a legacy key is
        // still there.
        com.music.myusiq.utils.ScrobbleManager.migrateLegacySecretsNow(this)
        // Cache the "Offline only" switch before any background lookup can run.
        com.music.myusiq.utils.OfflineGate.refresh(this)
        // Only a reference is stored here: the band JSON is read on the first
        // read of the equaliser, not before the first row is drawn.
        com.music.myusiq.audio.ParametricEqStore.attach(this)
        // Balance and mono are two small values, read once here so the audio
        // processor has them before the first track starts.
        com.music.myusiq.audio.BalanceMonoStore.attach(this)

        val themeSettingsManager = ThemeSettingsManager(this)

        // Apply cached theme mode immediately from SharedPreferences without blocking main thread on DataStore
        val cachedMode = com.music.myusiq.utils.MyusiqPrefs.cachedThemeMode(this)
        themeSettingsManager.applyThemeMode(cachedMode)

        // Asynchronously observe future theme preference updates and keep the
        // synchronous SharedPreferences cache in step with the saved values.
        // Long-press launcher shortcuts are published at runtime so their
        // intents carry the per-install internal action token.
        applicationScope.launch { com.music.myusiq.utils.AppShortcuts.publish(this@MainApplication) }

        applicationScope.launch {
            combine(
                themeSettingsManager.themeModeFlow,
                themeSettingsManager.colorStyleFlow,
                themeSettingsManager.useCustomFontFlow,
            ) { mode, style, font -> Triple(mode, style, font) }.collect { (mode, style, font) ->
                themeSettingsManager.applyThemeMode(mode)
                com.music.myusiq.utils.MyusiqPrefs.setCachedThemeMode(this@MainApplication, mode)
                com.music.myusiq.utils.MyusiqPrefs.setCachedColorStyle(this@MainApplication, style)
                com.music.myusiq.utils.MyusiqPrefs.setCachedUseCustomFont(this@MainApplication, font)
            }
        }

        // Keep the nightly metadata pass alive across restarts and restores.
        com.music.myusiq.service.JanitorAutoImprove.ensureScheduled(this)

        // The home screen widgets follow the phone theme; a start after a theme
        // switch must not leave them in the old look.
        com.music.myusiq.service.WidgetThemeSync.syncIfThemeChanged(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // A phone switched to light or dark repaints both widget looks at once.
        com.music.myusiq.service.WidgetThemeSync.syncIfThemeChanged(this)
    }

    override fun onTerminate() {
        super.onTerminate()
        applicationScope.cancel()
    }
}