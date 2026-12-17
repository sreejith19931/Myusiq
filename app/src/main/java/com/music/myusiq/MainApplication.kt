package com.music.myusiq

import android.app.Application
import android.content.Context
import com.music.myusiq.data.AppDatabase
import com.music.myusiq.service.PlaybackPersistence
import com.music.myusiq.ui.ThemeSettingsManager
import com.music.myusiq.utils.AppLog
import com.music.myusiq.utils.CrashLog
import kotlinx.coroutines.*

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
        // Only a reference is stored here: the band JSON is read on the first
        // read of the equaliser, not before the first row is drawn.
        com.music.myusiq.audio.ParametricEqStore.attach(this)

        val themeSettingsManager = ThemeSettingsManager(this)

        // Apply cached theme mode immediately from SharedPreferences without blocking main thread on DataStore
        val cachedMode = com.music.myusiq.utils.MyusiqPrefs.cachedThemeMode(this)
        themeSettingsManager.applyThemeMode(cachedMode)

        // Asynchronously observe future theme preference updates
        applicationScope.launch {
            themeSettingsManager.themeModeFlow.collect { mode ->
                themeSettingsManager.applyThemeMode(mode)
            }
        }
    }

    /**
     * With the theme on System, a phone light/dark switch changes the app
     * theme without any settings write; repaint the widgets to follow it.
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val mode = com.music.myusiq.utils.MyusiqPrefs.cachedThemeMode(this)
        if (mode == "system" || mode.isBlank()) {
            runCatching {
                com.music.myusiq.service.MyusiqWidgetProvider.refreshAllWidgets(this)
                com.music.myusiq.service.MyusiqSolidWidgetProvider.refreshAllWidgets(this)
            }
        }
    }

    override fun onTerminate() {
        super.onTerminate()
        applicationScope.cancel()
    }
}