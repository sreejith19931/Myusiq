package com.music.myusiq.ui

import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.annotation.SuppressLint
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.net.Uri
import android.provider.MediaStore
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.graphics.Outline
import android.view.ViewGroup
import android.view.animation.AnticipateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.music.myusiq.utils.AppLog as Log
import com.music.myusiq.utils.InternalIntentGuard
import androidx.activity.enableEdgeToEdge
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.TopTrack
import com.music.myusiq.data.dao.SongHistoryDao
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.combine
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.navigationrail.NavigationRailView
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import com.music.myusiq.R
import com.music.myusiq.MainApplication
import com.music.myusiq.ui.adapters.RecapAdapter
import com.google.android.material.color.DynamicColors
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.*
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.time.Duration.Companion.seconds

class MainActivity : AppCompatActivity(), SensorEventListener {
    private val viewModel: PlaybackViewModel by viewModels()
    private lateinit var themeSettingsManager: ThemeSettingsManager
    private lateinit var themeManager: ThemeManager
    private lateinit var permissionManager: PermissionManager
    
    private lateinit var miniPlayerBar: LinearLayout
    private lateinit var bottomSheetBehavior: BottomSheetBehavior<View>
    private lateinit var bottomNavigationView: BottomNavigationView
    private var navigationRail: NavigationRailView? = null
    private lateinit var swipablePlayerSheet: View
    private lateinit var fullPlayerContainer: View
    private lateinit var layoutExitConfirm: View
    
    private lateinit var deleteResultLauncher: ActivityResultLauncher<IntentSenderRequest>
    private lateinit var editActionLauncher: ActivityResultLauncher<IntentSenderRequest>
    
    private lateinit var sharedPreferences: SharedPreferences
    lateinit var inAppUpdates: InAppUpdates
        private set
    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private var shakeTimestamp: Long = 0
    private var isNavigating = false
    private var exitConfirmJob: Job? = null
    private var overlayHideRunnable: Runnable? = null
    private var playerSurfaceColor: Int? = null

    private val backPressedCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            val overlay = findViewById<View>(R.id.fullScreenOverlayContainer)
            val currentFragment = supportFragmentManager.findFragmentById(R.id.navHostFragment)
            val topFragment = supportFragmentManager.fragments.lastOrNull { it.isVisible }

            if (overlay.isVisible) {
                hideFullScreenOverlay()
            } else if (bottomSheetBehavior.state == BottomSheetBehavior.STATE_EXPANDED) {
                bottomSheetBehavior.state = BottomSheetBehavior.STATE_COLLAPSED
            } else if (topFragment is BackPressHandler && topFragment.onBackPressed()) {
                return
            } else if (currentFragment is BackPressHandler && currentFragment.onBackPressed()) {
                return
            } else if (viewModel.lastSearchQuery.isNotBlank()) {
                viewModel.applyFilterAndSearch("")
                return
            } else if (supportFragmentManager.backStackEntryCount > 0) {
                supportFragmentManager.popBackStack()
            } else if (layoutExitConfirm.isVisible) {
                moveTaskToBack(true)
                finish()
            } else {
                showExitConfirmPopup()
            }
        }
    }

    private fun showExitConfirmPopup() {
        layoutExitConfirm.findViewById<View>(R.id.btnDismissExit).setOnClickListener {
            hideExitConfirmPopup()
        }
        
        layoutExitConfirm.visibility = View.VISIBLE
        layoutExitConfirm.alpha = 0f
        layoutExitConfirm.animate()
            .alpha(1f)
            .setDuration(300L)
            .start()
            
        exitConfirmJob?.cancel()
        exitConfirmJob = lifecycleScope.launch {
            delay(5.seconds)
            hideExitConfirmPopup()
        }
    }

    private fun hideExitConfirmPopup() {
        if (!::layoutExitConfirm.isInitialized || (layoutExitConfirm.visibility != View.VISIBLE)) return
        
        layoutExitConfirm.animate()
            .alpha(0f)
            .setDuration(300L)
            .withEndAction { 
                layoutExitConfirm.visibility = View.GONE 
            }
            .start()
        
        exitConfirmJob?.cancel()
        exitConfirmJob = null
    }

    /**
     * The phone switched between light and dark, or the user picked a mode.
     * The screen is repainted in place: the song keeps playing, the player
     * sheet keeps its state and no page is rebuilt from the start.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val style = com.music.myusiq.utils.MyusiqPrefs.cachedColorStyle(this)
        val font = com.music.myusiq.utils.MyusiqPrefs.cachedUseCustomFont(this)
        // The Activity is not recreated for uiMode, so the new night colours are
        // synced here and every page, sheet and dialog is built again.
        ThemeApplier.applyPaletteNow(this, style, font, newConfig.uiMode)
        applyThemeChrome()
        // Settings pages and subpages cannot always be detached/attached in
        // place. Recreate then, staying on the same page from saved state.
        ThemeApplier.refreshVisibleScreen(this, recreateOnFailure = true)
        viewModel.notifySettingsChanged()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::bottomSheetBehavior.isInitialized) {
            outState.putInt("player_sheet_state", bottomSheetBehavior.state)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        sharedPreferences = com.music.myusiq.utils.MyusiqPrefs.get(this)

        // Apply cached theme settings synchronously from SharedPreferences before super.onCreate()
        val cachedMode = com.music.myusiq.utils.MyusiqPrefs.cachedThemeMode(this)
        val cachedStyle = com.music.myusiq.utils.MyusiqPrefs.cachedColorStyle(this)
        val cachedFont = com.music.myusiq.utils.MyusiqPrefs.cachedUseCustomFont(this)
        
        when (cachedMode) {
            "light" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
            "dark" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
            else -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        }

        themeSettingsManager = ThemeSettingsManager(this)
        themeSettingsManager.applyColorStyle(this, cachedStyle)
        themeSettingsManager.applyTypography(this, cachedFont)

        super.onCreate(savedInstanceState)

        // AppCompat can reset the Activity theme and the night resources while
        // it resolves the mode during super.onCreate(). Apply the complete
        // theme again (palette, phone colours, typography, window background
        // and bars) after that and before the first view is inflated, so the
        // first draw after start or recreate never shows stale colours.
        ThemeApplier.applyPaletteNow(this, cachedStyle, cachedFont)

        themeSettingsManager = ThemeSettingsManager(this)
        themeManager = ThemeManager(this)
        permissionManager = PermissionManager(this)
        inAppUpdates = InAppUpdates(this)
        handleShortcutIntent(intent)

        lifecycleScope.launch {
            combine(
                themeSettingsManager.themeModeFlow,
                themeSettingsManager.colorStyleFlow,
                themeSettingsManager.useCustomFontFlow
            ) { m, s, f -> Triple(m, s, f) }.collect { (m, s, f) ->
                com.music.myusiq.utils.MyusiqPrefs.setCachedThemeMode(this@MainActivity, m)
                com.music.myusiq.utils.MyusiqPrefs.setCachedColorStyle(this@MainActivity, s)
                com.music.myusiq.utils.MyusiqPrefs.setCachedUseCustomFont(this@MainActivity, f)
            }
        }
        // The bars follow the surface that is painted, not the phone mode:
        // Light plus a dark palette painted dark icons on a dark bar.
        val barSurface = ThemeUtils.getThemeColor(this, com.google.android.material.R.attr.colorSurface)
        val barSurfaceIsDark = com.music.myusiq.utils.SystemBarIcons.isDark(barSurface)
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ) { _ -> barSurfaceIsDark },
            navigationBarStyle = androidx.activity.SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ) { _ -> barSurfaceIsDark },
        )

        setContentView(R.layout.activity_main)

        setupUI()
        setupViewModelObservers()
        viewModel.bindToPlaybackService(this)
        setupLaunchers()
        
        savedInstanceState?.let {
            val state = it.getInt("player_sheet_state", BottomSheetBehavior.STATE_COLLAPSED)
            // Apply state immediately if possible, or use post to ensure view is measured
            bottomSheetBehavior.state = state
            val offset = if (state == BottomSheetBehavior.STATE_EXPANDED) 1f else 0f
            syncNavigationState(offset)
            swipablePlayerSheet.post {
                (supportFragmentManager.findFragmentByTag("TAB_PLAYER") as? PlayerFragment)?.setTransitionAlpha(offset)
            }
        }
        
        val availableReplay = ReplayManager.getAvailableReplay(this)
        if (availableReplay != null) {
            lifecycleScope.launch(Dispatchers.IO) {
                val db = (application as MainApplication).database
                val topTracks = db.songHistoryDao().getTopTracksInRange(availableReplay.startTime, availableReplay.endTime, 10)
                if (topTracks.size >= 5) {
                    withContext(Dispatchers.Main) { showReplayOverlay(availableReplay) }
                }
            }
        }
        
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fullPlayerFragmentContainer, PlayerFragment(), "TAB_PLAYER")
                .commit()
        }

        mediaPermissionWasGranted = androidx.core.content.ContextCompat.checkSelfPermission(
            this,
            permissionManager.mediaPermission(),
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        permissionManager.onStoragePermissionGranted = {
            mediaPermissionWasGranted = true
            viewModel.loadSongs()
            permissionManager.checkNotificationPermission()
            checkRestoredFoldersOnce()
            // The library has been asked for; the next frame after it lands is
            // the moment the user can see the app. Logcat now has a number.
            window.decorView.post { reportFullyDrawn() }
        }
        permissionManager.onStoragePermissionDenied = {
            showPermissionDeniedNotice(
                permissionManager.mediaPermission(),
                R.string.storage_permission_denied,
            )
        }
        permissionManager.onNotificationPermissionResult = { granted ->
            if (!granted) {
                showPermissionDeniedNotice(
                    android.Manifest.permission.POST_NOTIFICATIONS,
                    R.string.notification_permission_denied,
                )
            }
        }
        permissionManager.checkAndRequestStoragePermission()

        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        
        onBackPressedDispatcher.addCallback(this, backPressedCallback)

        showDatabaseRecoveryNotice()
        setupBulkUpdateObserver()

        // What's New and the update check are not needed to draw the first
        // row, so they wait for the first layout of the list instead of
        // holding up the start-up path.
        findViewById<View?>(R.id.navHostFragment)?.post {
            if (isFinishing || isDestroyed) return@post
            ChangelogManager.checkAndShowChangelog(this)
            inAppUpdates.onLaunch()
        }

        if (intent?.getBooleanExtra(EXTRA_AUTO_START_JANITOR, false) == true) {
            intent.removeExtra(EXTRA_AUTO_START_JANITOR)
            // MainActivity is exported for the launcher, so any app can send
            // this extra. Never start a library scan straight from the intent:
            // the Janitor notification only opens a confirmation first.
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.library_janitor)
                .setMessage(R.string.janitor_checking_health)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.janitor_auto_fix) { _, _ ->
                    if (isFinishing || isDestroyed) return@setPositiveButton
                    val fragment = LibraryJanitorFragment().apply {
                        arguments = Bundle().apply {
                            putBoolean("auto_start_scan", true)
                        }
                    }
                    supportFragmentManager.beginTransaction()
                        .setCustomAnimations(R.anim.slide_in_right, R.anim.slide_out_left, R.anim.slide_in_left, R.anim.slide_out_right)
                        .add(R.id.navHostFragment, fragment)
                        .addToBackStack(null)
                        .commit()
                }
                .show()
        }
    }

    /**
     * DatabaseProvider moves an unreadable database aside instead of deleting
     * it. Say where the old copy went, so a reset is never silent.
     */
    private fun showDatabaseRecoveryNotice() {
        val path = com.music.myusiq.DatabaseProvider.consumeRecoveryNotice(this) ?: return
        // The copy lives in app storage, which no file manager can open. Point
        // the user at the screen that can export it instead of at a path.
        Log.w("MainActivity", "The database could not be opened and was moved aside: $path")
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.recovered_data_title)
            .setMessage(R.string.database_recovery_notice)
            .setNegativeButton(R.string.recovered_data_close, null)
            .setPositiveButton(R.string.recovered_data_export) { _, _ ->
                viewModel.navigateToTab(R.id.dest_settings)
            }
            .show()
    }

    /**
     * Android Auto Backup can bring the folder list from an old phone, where
     * the tree permissions do not exist. The library then scans empty with no
     * explanation. Check once per install, and only when the library is empty.
     */
    private fun checkRestoredFoldersOnce() {
        val prefs = getSharedPreferences("db_recovery_prefs", MODE_PRIVATE)
        if (prefs.getBoolean("restored_folders_checked", false)) return
        lifecycleScope.launch {
            val unreadable = withContext(Dispatchers.IO) {
                val songs = runCatching {
                    com.music.myusiq.data.platform.AndroidMusicScanner(applicationContext).scanAllSongs()
                }.getOrDefault(emptyList())
                if (songs.isNotEmpty()) {
                    0
                } else {
                    com.music.myusiq.utils.BackupManager.restoredFoldersUnreadable(applicationContext)
                }
            }
            prefs.edit().putBoolean("restored_folders_checked", true).apply()
            if (unreadable > 0 && !isFinishing) showRestoredFoldersNotice()
        }
    }

    private fun showRestoredFoldersNotice() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.restored_folders_title)
            .setMessage(R.string.restored_folders_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.restored_folders_action) { _, _ ->
                viewModel.navigateToTab(R.id.dest_folders)
            }
            .show()
    }

    /**
     * Item 9: a refused permission is not silent. If Android will not ask
     * again, the dialog offers the app settings page.
     */
    private fun showPermissionDeniedNotice(permission: String, messageRes: Int) {
        val askAgain = permissionManager.canAskAgain(permission)
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.permission_needed_title)
            .setMessage(messageRes)
            .setNegativeButton(R.string.cancel, null)
        if (askAgain) {
            // A first "no" is not permanent. Offer the dialog again and keep a
            // route to Settings, so the user is never left on a blank screen.
            builder.setPositiveButton(R.string.permission_try_again) { _, _ ->
                permissionManager.requestAgain(permission)
            }
            builder.setNeutralButton(R.string.open_settings) { _, _ ->
                permissionManager.openAppSettings()
            }
        } else {
            builder.setPositiveButton(R.string.open_settings) { _, _ -> permissionManager.openAppSettings() }
        }
        builder.show()
    }

    /**
     * Re-applies the adaptive mini-player tint from the current palette.
     * Used after theme changes: the currentBgColor collector can miss an
     * emission that happens while the activity is being relaunched by a
     * night-mode change, leaving the bar in the previous theme's color.
     */
    fun refreshMiniPlayerTint() {
        if (!::miniPlayerBar.isInitialized) return
        val themeSurface = ThemeUtils.getThemeColor(this, com.google.android.material.R.attr.colorSurface)
        val tint = miniPlayerTint(themeSurface, viewModel.currentBgColor.value)
        miniPlayerBar.background?.mutate()?.setTint(tint)
    }

    private fun useAdaptiveColors(): Boolean =
        com.music.myusiq.utils.AdaptiveColorPolicy.isAlbumArtThemingEnabled(this)

    /**
     * The mini player follows the cover while adaptive colours are on. With
     * adaptive colours off it follows the player surface really on screen:
     * a dark blurred player keeps a dark mini bar with light ink in Light too.
     */
    private fun miniPlayerTint(themeSurface: Int, adaptive: Int?): Int =
        com.music.myusiq.utils.AdaptiveColorPolicy
            .miniPlayerTint(themeSurface, adaptive, useAdaptiveColors(), playerSurfaceColor)

    private fun pageSurfaceColor(): Int =
        ThemeUtils.getThemeColor(this, com.google.android.material.R.attr.colorSurface)

    /** The surface behind the status bar: player when expanded, else page. */
    fun barSurfaceColor(): Int {
        val playerVisible = ::bottomSheetBehavior.isInitialized &&
            bottomSheetBehavior.state == BottomSheetBehavior.STATE_EXPANDED
        return if (playerVisible) playerSurfaceColor ?: pageSurfaceColor() else pageSurfaceColor()
    }

    /** Sets the bar icon style from the surface that is actually on screen. */
    fun updateSystemBarIcons() {
        if (isFinishing || isDestroyed) return
        ThemeApplier.applySystemBarIcons(window, barSurfaceColor())
    }

    /** Paints the root, navigation, window and mini-player from the current theme. */
    private fun applyThemeChrome() {
        if (!::miniPlayerBar.isInitialized) return
        val themeSurface = ThemeUtils.getThemeColor(this, com.google.android.material.R.attr.colorSurface)
        val pageColor = themeSurface
        val themePrimary = ThemeUtils.getThemeColor(this, androidx.appcompat.R.attr.colorPrimary)
        val themeOnPrimary = ThemeUtils.getThemeColor(this, com.google.android.material.R.attr.colorOnPrimary)
        val themeSecondaryContainer = ThemeUtils.getThemeColor(this, com.google.android.material.R.attr.colorSecondaryContainer)
        val themeOnSecondaryContainer = ThemeUtils.getThemeColor(this, com.google.android.material.R.attr.colorOnSecondaryContainer)
        val themeOnSurface = ThemeUtils.getThemeColor(this, com.google.android.material.R.attr.colorOnSurface)
        val themeOnSurfaceVariant = ThemeUtils.getThemeColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant)
        val themeOutlineVariant = ThemeUtils.getThemeColor(this, com.google.android.material.R.attr.colorOutlineVariant)
        val themeSurfaceContainerLow = ThemeUtils.getThemeColor(this, com.google.android.material.R.attr.colorSurfaceContainerLow)
        val adaptiveColor = miniPlayerTint(themeSurface, viewModel.currentBgColor.value)

        miniPlayerBar.background?.mutate()?.setTint(adaptiveColor)
        findViewById<View>(R.id.rootContainer).setBackgroundColor(pageColor)
        findViewById<View>(R.id.rootMainLayout).setBackgroundColor(Color.TRANSPARENT)
        findViewById<View>(R.id.navHostFragment).setBackgroundColor(Color.TRANSPARENT)
        val playerSheet = findViewById<View>(R.id.swipablePlayerSheet)
        (playerSheet as? MaterialCardView)?.setCardBackgroundColor(Color.TRANSPARENT)
        playerSheet.setBackgroundColor(Color.TRANSPARENT)
        window.decorView.setBackgroundColor(pageColor)

        val iconColorStateList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf(-android.R.attr.state_checked)),
            intArrayOf(themePrimary, ColorUtils.setAlphaComponent(themePrimary, 160))
        )
        bottomNavigationView.setBackgroundColor(themeSurface)
        bottomNavigationView.backgroundTintList = ColorStateList.valueOf(themeSurface)
        bottomNavigationView.itemIconTintList = iconColorStateList
        bottomNavigationView.itemTextColor = iconColorStateList
        bottomNavigationView.itemActiveIndicatorColor = ColorStateList.valueOf(themeSecondaryContainer)
        navigationRail?.setBackgroundColor(themeSurface)
        navigationRail?.backgroundTintList = ColorStateList.valueOf(themeSurface)
        navigationRail?.itemIconTintList = iconColorStateList
        navigationRail?.itemTextColor = iconColorStateList
        navigationRail?.itemActiveIndicatorColor = ColorStateList.valueOf(themeSecondaryContainer)
        val activeIndicatorDrawable = createNavItemLineIndicator(themePrimary)
        bottomNavigationView.itemBackground = activeIndicatorDrawable
        navigationRail?.itemBackground = activeIndicatorDrawable

        // The exit banner and replay banner are inflated with the Activity, so
        // they are not rebuilt with a page. Repaint them from the live theme.
        if (::layoutExitConfirm.isInitialized) {
            (layoutExitConfirm as? MaterialCardView)?.setCardBackgroundColor(themePrimary)
            layoutExitConfirm.findViewById<TextView>(R.id.tvExitMessage)?.setTextColor(themeOnPrimary)
            layoutExitConfirm.findViewById<MaterialButton>(R.id.btnDismissExit)
                ?.setIconTint(ColorStateList.valueOf(themeOnPrimary))
        }
        findViewById<MaterialCardView>(R.id.replayBanner)?.let { card ->
            card.setCardBackgroundColor(themeSurfaceContainerLow)
            card.strokeColor = themeOutlineVariant
        }
        findViewById<ImageView>(R.id.ivReplayIcon)?.imageTintList = ColorStateList.valueOf(themePrimary)
        findViewById<TextView>(R.id.tvReplayTitle)?.setTextColor(themeOnSurface)
        findViewById<TextView>(R.id.tvReplaySubtitle)?.setTextColor(themeOnSurfaceVariant)
        findViewById<MaterialButton>(R.id.btnPlayReplay)?.let { button ->
            button.backgroundTintList = ColorStateList.valueOf(themeSecondaryContainer)
            button.setTextColor(themeOnSecondaryContainer)
            button.setIconTint(ColorStateList.valueOf(themeOnSecondaryContainer))
        }
        findViewById<MaterialButton>(R.id.btnDismissReplay)?.let { button ->
            button.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            button.setTextColor(themePrimary)
            button.setIconTint(ColorStateList.valueOf(themePrimary))
        }
        updateSystemBarIcons()
    }

    override fun onStart() {
        super.onStart()
        refreshMiniPlayerTint()
        updateSystemBarIcons()
        viewModel.setUiVisible(true)
    }

    override fun onStop() {
        viewModel.setUiVisible(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcutIntent(intent)
    }

    /**
     * App shortcuts (long-press icon): myusiq://action/shuffle_all and
     * myusiq://action/play. MainActivity is exported, so any app can send an
     * explicit intent with this URI, and launch attribution is stale on a warm
     * onNewIntent(). Only the dynamic shortcuts this app publishes carry the
     * per-install action token (AppShortcuts / InternalIntentGuard).
     * On a cold start the controller is not connected yet; the ViewModel keeps
     * the toggle request and runs it once the connection is up.
     */
    private fun handleShortcutIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme != "myusiq" || data.host != "action") return
        if (!InternalIntentGuard.isAuthorized(this, intent)) {
            Log.w("MainActivity", "Ignoring shortcut URI without a valid app token")
            return
        }
        when (data.lastPathSegment) {
            "shuffle_all" -> {
                // Library may still be loading — wait briefly, then start the mix
                lifecycleScope.launch {
                    var waited = 0
                    while (viewModel.originalTrackList.isEmpty() && waited < 15) {
                        delay(200)
                        waited++
                    }
                    if (viewModel.originalTrackList.isNotEmpty()) {
                        viewModel.shuffleAllTracks(viewModel.originalTrackList)
                    }
                }
            }
            "play" -> viewModel.togglePlayPauseWhenReady()
        }
    }

    private fun setupUI() {
        miniPlayerBar = findViewById(R.id.miniPlayerBar)
        bottomNavigationView = findViewById(R.id.bottomNavigationView)
        navigationRail = findViewById(R.id.navigationRail)
        swipablePlayerSheet = findViewById(R.id.swipablePlayerSheet)
        // Clip the sheet (and everything painted inside it — the player page
        // background included) to a rounded-TOP outline so the mini bar's top
        // corners stay rounded; the player's square background otherwise pokes
        // into the corner notches above the bar's own rounded drawable.
        val sheetRadius = 28 * resources.displayMetrics.density
        val topRoundedOutline = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val path = android.graphics.Path().apply {
                    addRoundRect(
                        android.graphics.RectF(0f, 0f, view.width.toFloat(), view.height.toFloat()),
                        floatArrayOf(sheetRadius, sheetRadius, sheetRadius, sheetRadius, 0f, 0f, 0f, 0f),
                        android.graphics.Path.Direction.CW
                    )
                }
                outline.setConvexPath(path)
            }
        }
        swipablePlayerSheet.outlineProvider = topRoundedOutline
        swipablePlayerSheet.clipToOutline = true
        findViewById<View>(R.id.playerSheetContentContainer).let {
            it.outlineProvider = topRoundedOutline
            it.clipToOutline = true
        }
        fullPlayerContainer = findViewById(R.id.fullPlayerFragmentContainer)
        layoutExitConfirm = findViewById(R.id.layoutExitConfirm)
        bottomSheetBehavior = BottomSheetBehavior.from(swipablePlayerSheet)
        
        bottomNavigationView.post { updatePeekHeight() }
        
        themeManager.setupWindowInsets(
            findViewById(R.id.rootContainer),
            findViewById(R.id.navHostFragment),
            bottomNavigationView,
            navigationRail,
            findViewById(R.id.playerSheetNavSpacer),
            layoutExitConfirm
        ) { bottomNavigationView.post { updatePeekHeight() } }

        bottomSheetBehavior.isDraggable = true
        bottomSheetBehavior.isHideable = false 
        
        val expandListener = View.OnClickListener {
            if (bottomSheetBehavior.state == BottomSheetBehavior.STATE_COLLAPSED) {
                expandFullPlayer()
            }
        }
        
        miniPlayerBar.setOnClickListener(expandListener)
        
        val miniPlayerGestureDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                    if (bottomSheetBehavior.state != BottomSheetBehavior.STATE_COLLAPSED) return false
                    val deltaX = (e1?.x ?: 0f) - e2.x
                    if (abs(deltaX) > 80 && abs(velocityX) > 80) {
                        if (deltaX > 0) viewModel.playNextSong() else viewModel.playPreviousSong()
                        return true
                    }
                    return false
                }
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean = false
            }
        )
        
        @SuppressLint("ClickableViewAccessibility")
        miniPlayerBar.setOnTouchListener { _, event ->
            miniPlayerGestureDetector.onTouchEvent(event)
        }

        swipablePlayerSheet.setOnClickListener(expandListener)
        fullPlayerContainer.setOnClickListener(expandListener)
        @SuppressLint("ClickableViewAccessibility")
        fullPlayerContainer.setOnTouchListener { _, event ->
            if (bottomSheetBehavior.state == BottomSheetBehavior.STATE_COLLAPSED) {
                miniPlayerGestureDetector.onTouchEvent(event)
            } else {
                false
            }
        }
        
        bottomSheetBehavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                syncNavigationState(if (newState == BottomSheetBehavior.STATE_EXPANDED) 1f else if (newState == BottomSheetBehavior.STATE_COLLAPSED) 0f else -1f)
                updateSystemBarIcons()
                
                when (newState) {
                    BottomSheetBehavior.STATE_EXPANDED -> {
                        miniPlayerBar.visibility = View.GONE
                        miniPlayerBar.elevation = 0f
                        miniPlayerBar.background?.alpha = 0
                        fullPlayerContainer.contentDescription = null
                        fullPlayerContainer.alpha = 1f
                        fullPlayerContainer.visibility = View.VISIBLE
                        (supportFragmentManager.findFragmentByTag("TAB_PLAYER") as? PlayerFragment)?.setTransitionAlpha(1f)
                        swipablePlayerSheet.elevation = 40 * resources.displayMetrics.density
                        
                        val themeSurface = ThemeUtils.getThemeColor(this@MainActivity, com.google.android.material.R.attr.colorSurface)
                        val adaptiveColor = miniPlayerTint(themeSurface, viewModel.currentBgColor.value)
                        miniPlayerBar.background?.mutate()?.setTint(adaptiveColor)
                    }
                    BottomSheetBehavior.STATE_COLLAPSED -> {
                        miniPlayerBar.visibility = View.VISIBLE
                        miniPlayerBar.elevation = 0f
                        miniPlayerBar.alpha = 1f
                        miniPlayerBar.background?.alpha = 255
                        fullPlayerContainer.contentDescription = miniPlayerBar.contentDescription
                        fullPlayerContainer.alpha = 1f
                        fullPlayerContainer.elevation = 4 * resources.displayMetrics.density
                        fullPlayerContainer.visibility = View.VISIBLE
                        (supportFragmentManager.findFragmentByTag("TAB_PLAYER") as? PlayerFragment)?.setTransitionAlpha(0f)
                        swipablePlayerSheet.elevation = 16 * resources.displayMetrics.density
                        
                        val themeSurface = ThemeUtils.getThemeColor(this@MainActivity, com.google.android.material.R.attr.colorSurface)
                        val adaptiveColor = miniPlayerTint(themeSurface, viewModel.currentBgColor.value)
                        miniPlayerBar.background?.mutate()?.setTint(adaptiveColor)
                    }
                    BottomSheetBehavior.STATE_HIDDEN -> {
                        miniPlayerBar.visibility = View.GONE
                    }
                    BottomSheetBehavior.STATE_DRAGGING, BottomSheetBehavior.STATE_SETTLING, BottomSheetBehavior.STATE_HALF_EXPANDED -> {
                        miniPlayerBar.visibility = View.VISIBLE
                        fullPlayerContainer.visibility = View.VISIBLE
                    }
                }
            }
            override fun onSlide(bottomSheet: View, slideOffset: Float) {
                val offset = slideOffset.coerceIn(0f, 1f)
                syncNavigationState(offset)

                val themeSurface = ThemeUtils.getThemeColor(this@MainActivity, com.google.android.material.R.attr.colorSurface)
                val adaptiveColor = miniPlayerTint(themeSurface, viewModel.currentBgColor.value)
                
                miniPlayerBar.background?.mutate()?.setTint(adaptiveColor)

                miniPlayerBar.background.alpha = ((1f - offset) * 255).toInt()
                (supportFragmentManager.findFragmentByTag("TAB_PLAYER") as? PlayerFragment)?.setTransitionAlpha(offset)

                miniPlayerBar.visibility = View.VISIBLE 
                fullPlayerContainer.alpha = 1f
                fullPlayerContainer.visibility = View.VISIBLE
                ThemeApplier.applySystemBarIcons(
                    window,
                    if (offset >= 0.5f) playerSurfaceColor ?: pageSurfaceColor() else pageSurfaceColor(),
                )
            }
        })

        swipablePlayerSheet.post {
            val offset = if (bottomSheetBehavior.state == BottomSheetBehavior.STATE_EXPANDED) 1f else 0f
            (supportFragmentManager.findFragmentByTag("TAB_PLAYER") as? PlayerFragment)?.setTransitionAlpha(offset)
            syncNavigationState(offset)
            updatePeekHeight()
        }

        val savedTab = com.music.myusiq.utils.MyusiqPrefs.lastTab(this, R.id.dest_tracks)
        val validTab = if (bottomNavigationView.menu.findItem(savedTab) != null) savedTab else R.id.dest_tracks
        bottomNavigationView.selectedItemId = validTab
        navigationRail?.selectedItemId = validTab
        
        bottomNavigationView.setOnItemSelectedListener { item ->
            if (!isNavigating) {
                isNavigating = true
                if (navigationRail?.selectedItemId != item.itemId) {
                    navigationRail?.selectedItemId = item.itemId
                }
                navigateToTab(item.itemId)
                isNavigating = false
            }
            true
        }

        navigationRail?.setOnItemSelectedListener { item ->
            if (!isNavigating) {
                isNavigating = true
                if (bottomNavigationView.selectedItemId != item.itemId) {
                    bottomNavigationView.selectedItemId = item.itemId
                }
                navigateToTab(item.itemId)
                isNavigating = false
            }
            true
        }
        
        if (supportFragmentManager.findFragmentByTag("TAB_$validTab") == null) {
            navigateToTab(validTab, initial = true)
        }
        updateSystemBarIcons()
    }

    private fun navigateToTab(id: Int, initial: Boolean = false) {
        val currentTab = com.music.myusiq.utils.MyusiqPrefs.lastTab(this, R.id.dest_tracks)
        com.music.myusiq.utils.MyusiqPrefs.setLastTab(this, id)
        val tag = "TAB_$id"
        
        supportFragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)

        val fragment = when(id) {
            R.id.dest_tracks -> TracksFragment()
            R.id.dest_playlists -> PlaylistsFragment()
            R.id.dest_queue -> QueueFragment()
            R.id.dest_albums -> AlbumsFragment()
            R.id.dest_folders -> FoldersFragment()
            R.id.dest_settings -> SettingsFragment()
            else -> TracksFragment()
        }
        
        val isSettings = id == R.id.dest_settings
        
        val transaction = supportFragmentManager.beginTransaction()
        transaction.setReorderingAllowed(true)
        
        if (!initial) {
            if (isSettings) {
                transaction.setCustomAnimations(R.anim.slide_in_up, R.anim.slide_out_down, R.anim.slide_in_up, R.anim.slide_out_down)
            } else {
                val tabs = listOf(R.id.dest_tracks, R.id.dest_queue, R.id.dest_playlists, R.id.dest_albums, R.id.dest_folders, R.id.dest_settings)
                val oldIdx = tabs.indexOf(currentTab)
                val newIdx = tabs.indexOf(id)
                
                if (newIdx > oldIdx) {
                    transaction.setCustomAnimations(R.anim.slide_in_right, R.anim.slide_out_left)
                } else {
                    transaction.setCustomAnimations(R.anim.slide_in_left, R.anim.slide_out_right)
                }
            }
        }

        transaction.replace(R.id.navHostFragment, fragment, tag).commit()
    }


    private fun setupViewModelObservers() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.currentPlayingSong.collectLatest { song -> updatePlayerUI(song) } }
                launch { viewModel.expandPlayerSignal.collectLatest { if (it) { expandFullPlayer(); viewModel.consumeExpandPlayerSignal() } } }
                launch { viewModel.pendingDeleteIntent.collectLatest { it?.let { deleteResultLauncher.launch(it) } } }
                launch { viewModel.pendingWriteIntent.collectLatest { it?.let { editActionLauncher.launch(it) } } }
                
                launch {
                    com.music.myusiq.service.SleepTimerState.secondsLeft.collectLatest { seconds ->
                        val badge = findViewById<TextView?>(R.id.tvMiniSleepTimer) ?: return@collectLatest
                        if (seconds == null) {
                            badge.visibility = View.GONE
                        } else {
                            badge.text = getString(
                                R.string.sleep_timer_badge,
                                com.music.myusiq.service.SleepTimerState.display(seconds),
                            )
                            badge.visibility = View.VISIBLE
                        }
                    }
                }
                launch { viewModel.currentBgColor.collectLatest { applyThemeChrome() } }
                launch { viewModel.currentPlayerSurfaceColor.collectLatest { color ->
                    playerSurfaceColor = color
                    refreshMiniPlayerTint()
                    updateSystemBarIcons()
                } }
                launch { viewModel.navigateToTab.collect { tabId ->
                    tabId?.let { targetTab ->
                        val navView = findViewById<BottomNavigationView>(R.id.bottomNavigationView)
                        isNavigating = true
                        if (navView.selectedItemId != targetTab) {
                            navView.selectedItemId = targetTab
                        }
                        if (navigationRail?.selectedItemId != targetTab) {
                            navigationRail?.selectedItemId = targetTab
                        }
                        isNavigating = false
                        navigateToTab(targetTab)
                        viewModel.consumeNavigateToTab()
                    }
                } }
            }
        }
    }

    private fun createNavItemLineIndicator(primaryColor: Int): StateListDrawable {
        val density = resources.displayMetrics.density
        val heightPx = (3 * density).toInt()

        val checkedShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(primaryColor)
        }

        val checkedLayer = LayerDrawable(arrayOf(checkedShape)).apply {
            setLayerGravity(0, android.view.Gravity.TOP)
            setLayerHeight(0, heightPx)
        }

        val uncheckedShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.TRANSPARENT)
        }

        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), checkedLayer)
            addState(intArrayOf(), uncheckedShape)
        }
    }

    private fun updatePlayerUI(song: Song?) {
        if (song == null) {
            // One focus target, and it says what it does.
            miniPlayerBar.contentDescription = getString(R.string.a11y_open_player_empty)
            if (!bottomSheetBehavior.isHideable) {
                bottomSheetBehavior.state = BottomSheetBehavior.STATE_COLLAPSED
                miniPlayerBar.visibility = View.VISIBLE
                miniPlayerBar.alpha = 1f
                miniPlayerBar.background?.alpha = 255
            } else {
                bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
                miniPlayerBar.visibility = View.GONE
            }
            return
        }
        
        if (bottomSheetBehavior.state == BottomSheetBehavior.STATE_HIDDEN) {
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_COLLAPSED
        }
        
        miniPlayerBar.visibility = View.VISIBLE
        miniPlayerBar.alpha = 1f
        miniPlayerBar.background?.alpha = 255
        // The whole collapsed bar is one row: its action and the track name.
        miniPlayerBar.contentDescription = getString(R.string.a11y_open_player, song.title)
        // The player container lies over the bar, so it is the node a screen
        // reader reaches while the sheet is collapsed. It carries the same label
        // and is cleared again when the sheet opens.
        fullPlayerContainer.contentDescription = if (
            bottomSheetBehavior.state == BottomSheetBehavior.STATE_COLLAPSED
        ) {
            miniPlayerBar.contentDescription
        } else {
            null
        }

        fullPlayerContainer.visibility = View.VISIBLE
        fullPlayerContainer.alpha = 1f

        val playerFrag = supportFragmentManager.findFragmentByTag("TAB_PLAYER") as? PlayerFragment
        if (bottomSheetBehavior.state == BottomSheetBehavior.STATE_COLLAPSED) {
            playerFrag?.setTransitionAlpha(0f)
            miniPlayerBar.background?.alpha = 255
        } else if (bottomSheetBehavior.state == BottomSheetBehavior.STATE_EXPANDED) {
            playerFrag?.setTransitionAlpha(1f)
            miniPlayerBar.background?.alpha = 0
        }

        bottomSheetBehavior.isHideable = false
        updatePeekHeight()
    }



    private fun updatePeekHeight() {
        val miniHeight = resources.getDimensionPixelSize(R.dimen.mini_player_height)
        val navHeight = if (bottomNavigationView.isVisible) {
            bottomNavigationView.height
        } else 0
        
        if (navHeight > 0 || !bottomNavigationView.isVisible) {
            bottomSheetBehavior.peekHeight = miniHeight + navHeight
        } else {
            bottomSheetBehavior.peekHeight = miniHeight + resources.getDimensionPixelSize(R.dimen.bottom_nav_height)
        }
    }

    fun expandFullPlayer() {
        bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    fun collapseFullPlayer() {
        bottomSheetBehavior.state = BottomSheetBehavior.STATE_COLLAPSED
    }

    fun isPlayerCollapsed(): Boolean {
        return bottomSheetBehavior.state == BottomSheetBehavior.STATE_COLLAPSED
    }

    fun playFromView(songs: List<Song>, index: Int, sourceView: View, shouldExpand: Boolean = true) {
        if (shouldExpand) {
            val location = IntArray(2)
            sourceView.getLocationOnScreen(location)
            val size = sourceView.width
            
            val playerFrag = supportFragmentManager.findFragmentByTag("TAB_PLAYER") as? PlayerFragment
            playerFrag?.setCustomMorphStart(location[0].toFloat(), location[1].toFloat(), size.toFloat())
            
            expandFullPlayer()
        }
        viewModel.playSong(songs, index, shouldExpand = false) 
    }

    private fun setupLaunchers() {
        deleteResultLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { 
            if (it.resultCode == RESULT_OK) viewModel.processTrackDeletion()
            else viewModel.consumePendingDeleteIntent()
        }
        editActionLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
            if (it.resultCode == RESULT_OK) viewModel.executePendingWrite(this)
            else viewModel.clearPendingWriteIntent()
        }
    }

    fun showReplayOverlay(info: ReplayInfo) {
        val overlay = findViewById<View>(R.id.layoutReplayOverlay)
        val tvTitle = overlay.findViewById<TextView>(R.id.tvReplayTitle)
        val tvSubtitle = overlay.findViewById<TextView>(R.id.tvReplaySubtitle)
        val btnPlay = overlay.findViewById<View>(R.id.btnPlayReplay)
        val btnDismiss = overlay.findViewById<View>(R.id.btnDismissReplay)
        val rvReplaySongs = overlay.findViewById<RecyclerView>(R.id.rvReplaySongs)
        
        tvTitle.text = info.title
        tvSubtitle.text = info.subtitle
        
        lifecycleScope.launch(Dispatchers.IO) {
            val db = (application as MainApplication).database
            val topTracks = db.songHistoryDao().getTopTracksInRange(info.startTime, info.endTime, 10)
            withContext(Dispatchers.Main) {
                if (topTracks.isNotEmpty()) {
                    rvReplaySongs.layoutManager = LinearLayoutManager(this@MainActivity)
                    rvReplaySongs.adapter = RecapAdapter(topTracks)
                    rvReplaySongs.visibility = View.VISIBLE
                } else {
                    rvReplaySongs.visibility = View.GONE
                }
            }
        }

        btnPlay.setOnClickListener {
            overlay.visibility = View.GONE
            lifecycleScope.launch(Dispatchers.IO) {
                val db = (application as MainApplication).database
                val topTracks = db.songHistoryDao().getTopTracksInRange(info.startTime, info.endTime, 10)
                val mediaItems = topTracks.mapNotNull { track ->
                    viewModel.originalTrackList.find { it.id.toString() == track.songId }
                }
                if (mediaItems.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        viewModel.playSong(mediaItems, index = 0, playImmediately = true)
                        expandFullPlayer()
                    }
                }
            }
        }
        
        btnDismiss.setOnClickListener {
            overlay.visibility = View.GONE
            ReplayManager.markAsDismissed(this, info.periodKey)
        }
        
        overlay.setOnClickListener { overlay.visibility = View.GONE }
        overlay.visibility = View.VISIBLE
    }

    fun showFullScreenOverlay(fragment: Fragment) {
        val container = findViewById<View>(R.id.fullScreenOverlayContainer)
        overlayHideRunnable?.let { container.removeCallbacks(it) }
        container.visibility = View.VISIBLE
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.slide_in_up, 0, 0, R.anim.slide_out_down)
            .replace(R.id.fullScreenOverlayContainer, fragment, "FULL_SCREEN_OVERLAY")
            .commit()
    }

    fun hideFullScreenOverlay() {
        val container = findViewById<View>(R.id.fullScreenOverlayContainer)
        supportFragmentManager.findFragmentByTag("FULL_SCREEN_OVERLAY")?.let { fragment ->
            supportFragmentManager.beginTransaction()
                .setCustomAnimations(0, R.anim.slide_out_down)
                .remove(fragment)
                .commit()
        }
        // Hide the container only after the exit animation finishes (300ms);
        // hiding it immediately clips the slide-out mid-flight.
        overlayHideRunnable?.let { container.removeCallbacks(it) }
        overlayHideRunnable = Runnable { container.visibility = View.GONE }.also {
            container.postDelayed(it, 320)
        }
    }

    private fun syncNavigationState(offset: Float) {
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val effectiveOffset = if (offset == -1f) {
            if (bottomSheetBehavior.state == BottomSheetBehavior.STATE_EXPANDED) 1f else 0f
        } else offset

        if (isLandscape) {
            bottomNavigationView.visibility = View.GONE
            navigationRail?.visibility = View.VISIBLE
            navigationRail?.translationX = -(navigationRail?.width?.toFloat() ?: 0f) * effectiveOffset
        } else {
            bottomNavigationView.visibility = View.VISIBLE
            navigationRail?.visibility = View.GONE
            bottomNavigationView.translationY = bottomNavigationView.height * effectiveOffset
        }
    }

    override fun onResume() {
        super.onResume()
        if (::permissionManager.isInitialized) reloadLibraryIfPermissionArrived()
        accelerometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        if (::inAppUpdates.isInitialized) inAppUpdates.onResume()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (::inAppUpdates.isInitialized) {
            inAppUpdates.onActivityResult(requestCode, resultCode)
        }
    }

    override fun onDestroy() {
        if (::inAppUpdates.isInitialized) inAppUpdates.onDestroy()
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        
        val isEnabled = com.music.myusiq.utils.MyusiqPrefs.isShakeToShuffleEnabled(this)
        if (!isEnabled) return

        val g = sqrt((event.values[0] * event.values[0] + event.values[1] * event.values[1] + event.values[2] * event.values[2]).toDouble()) / 9.8
        if (g > 2.7) {
            val now = System.currentTimeMillis()
            if (shakeTimestamp + 500 < now) {
                shakeTimestamp = now
                viewModel.setShuffleEnabled(!(viewModel.shuffleModeEnabled.value))
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}

    private var bulkUpdateDialog: androidx.appcompat.app.AlertDialog? = null
    private var mediaPermissionWasGranted = false
    private var tvProgressMsg: TextView? = null
    private var progressBar: com.google.android.material.progressindicator.LinearProgressIndicator? = null

    private fun setupBulkUpdateObserver() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isBulkUpdating.collect { isUpdating ->
                        val isJanitorActive = supportFragmentManager.fragments.any {
                            it is LibraryJanitorFragment && it.isVisible
                        }
                        if (isUpdating && !isJanitorActive) {
                            if (bulkUpdateDialog == null || bulkUpdateDialog?.isShowing == false) {
                                showBulkUpdateProgressDialog()
                            }
                        } else {
                            bulkUpdateDialog?.dismiss()
                            bulkUpdateDialog = null
                            tvProgressMsg = null
                            progressBar = null
                        }
                    }
                }
                launch {
                    viewModel.bulkUpdateProgress.collect { (current, total) ->
                        if (total > 0) {
                            progressBar?.max = total
                            progressBar?.progress = current
                        }
                    }
                }
                launch {
                    viewModel.bulkUpdateCurrentTitle.collect { title ->
                        val (current, total) = viewModel.bulkUpdateProgress.value
                        if (total > 0 && current > 0) {
                            tvProgressMsg?.text = getString(R.string.bulk_update_progress, current, total, title)
                        } else {
                            tvProgressMsg?.text = getString(R.string.bulk_update_preparing)
                        }
                    }
                }
            }
        }
    }

    private fun showBulkUpdateProgressDialog() {
        val density = resources.displayMetrics.density
        val padding = (20 * density).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }

        tvProgressMsg = TextView(this).apply {
            text = getString(R.string.bulk_update_preparing)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setPadding(0, 0, 0, (12 * density).toInt())
        }

        progressBar = com.google.android.material.progressindicator.LinearProgressIndicator(this).apply {
            isIndeterminate = false
            max = 100
            progress = 0
        }

        layout.addView(tvProgressMsg)
        layout.addView(progressBar)

        // A tag write on a slow card used to lock the screen: the dialog could
        // not be closed with back or a button. Cancel now stops the work.
        bulkUpdateDialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.bulk_update_dialog_title)
            .setView(layout)
            .setCancelable(true)
            .setNegativeButton(R.string.cancel) { _, _ -> stopBulkUpdate() }
            .setOnCancelListener { stopBulkUpdate() }
            .create()

        bulkUpdateDialog?.show()
    }

    private fun stopBulkUpdate() {
        viewModel.cancelBulkUpdate()
        Toast.makeText(this, R.string.bulk_update_stopped, Toast.LENGTH_SHORT).show()
    }

    /**
     * Backend 12: a permission allowed on the Settings page must reload the
     * library on return. Only acts when the grant arrives, never on a plain
     * resume.
     */
    private fun reloadLibraryIfPermissionArrived() {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            this,
            permissionManager.mediaPermission(),
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted && !mediaPermissionWasGranted) {
            mediaPermissionWasGranted = true
            viewModel.loadSongs()
        } else if (granted) {
            mediaPermissionWasGranted = true
        }
    }

    companion object {
        /** Sent by the Janitor background worker's notification; asks for the
         *  Janitor screen and, after confirmation, an automatic scan. */
        const val EXTRA_AUTO_START_JANITOR = "auto_start_janitor"
    }
}
