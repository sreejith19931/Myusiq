package com.music.myusiq.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.animation.AnticipateInterpolator
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.color.DynamicColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.music.myusiq.databinding.ActivitySetupBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.music.myusiq.R
import com.music.myusiq.utils.*

class SetupActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySetupBinding
    private val themeSettingsManager by lazy { ThemeSettingsManager(applicationContext) }

    private val setupRestoreLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { startSetupRestore(it) }
    }

    private var setupRestoreDialog: androidx.appcompat.app.AlertDialog? = null
    @Volatile private var setupRestoreCancelled = false
    private var hasPermission = false
    private var selectedFolders = listOf<Uri>()
    private var chosenThemeMode = "system"
    private var chosenPalette = "system_colors"
    private var currentFoldersFragment: SetupFoldersFragment? = null

    fun registerFoldersFragment(fragment: SetupFoldersFragment?) {
        currentFoldersFragment = fragment
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()

        val sharedPreferences = com.music.myusiq.utils.MyusiqPrefs.get(this)
        if (savedInstanceState != null) {
            hasPermission = savedInstanceState.getBoolean("hasPermission")
            selectedFolders = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                savedInstanceState.getParcelableArrayList("selectedFolders", Uri::class.java) ?: listOf()
            } else {
                @Suppress("DEPRECATION")
                savedInstanceState.getParcelableArrayList("selectedFolders") ?: listOf()
            }
            chosenThemeMode = savedInstanceState.getString("chosenThemeMode", "system") ?: "system"
            chosenPalette = savedInstanceState.getString("chosenPalette", "system_colors") ?: "system_colors"
        } else {
            chosenThemeMode = com.music.myusiq.utils.MyusiqPrefs.cachedThemeMode(this)
            chosenPalette = com.music.myusiq.utils.MyusiqPrefs.cachedColorStyle(this)
        }

        val cachedFont = com.music.myusiq.utils.MyusiqPrefs.cachedUseCustomFont(this)

        themeSettingsManager.applyThemeMode(chosenThemeMode)
        themeSettingsManager.applyColorStyle(this, chosenPalette)
        themeSettingsManager.applyTypography(this, cachedFont)

        super.onCreate(savedInstanceState)

        // The setup flow uses the same colours as the rest of the app: the
        // phone's Material colours for System colours, or the chosen palette.
        // Without this the default Material purple showed on every setup page.
        if (chosenPalette == "system_colors") {
            runCatching { DynamicColors.applyToActivityIfAvailable(this) }
        }
        // Keep the typography overlay after AppCompat resolves the night mode
        // and Dynamic Colors are applied.
        themeSettingsManager.applyTypography(this, cachedFont)
        val windowBackground = ThemeUtils.getThemeColor(this, android.R.attr.colorBackground)
        window?.setBackgroundDrawable(ColorDrawable(windowBackground))
        val barIconsAreDark = PlayerButtonColors.relativeLuminance(windowBackground) > 0.5
        window?.let { window ->
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = barIconsAreDark
            controller.isAppearanceLightNavigationBars = barIconsAreDark
        }

        val prefs = getSharedPreferences("app_setup_prefs", MODE_PRIVATE)
        if (prefs.getBoolean("is_setup_complete", false)) {
            launchMainActivityAndFinish()
            return
        }

        // Custom exit animation for the splash screen
        splashScreen.setOnExitAnimationListener { splashScreenView ->
            try {
                val iconView = splashScreenView.iconView
                iconView.animate()
                    .scaleX(2f)
                    .scaleY(2f)
                    .alpha(0f)
                    .setDuration(500L)
                    .setInterpolator(AnticipateInterpolator())
                    .withEndAction {
                        splashScreenView.remove()
                    }
                    .start()
            } catch (_: Exception) {
                splashScreenView.remove()
            }
        }
        
        binding = ActivitySetupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        hasPermission = checkPermissionGranted()

        setupViewPager()
        setupNavigation()

        val savedPage = savedInstanceState?.getInt("currentPage", 0) ?: 0
        if (savedPage > 0) {
            binding.viewPagerSetup.setCurrentItem(savedPage, false)
        }
    }

    /** Fresh install: offer to bring back a previous backup before setup continues. */
    private fun maybeOfferBackupRestore() {
        if (com.music.myusiq.utils.MyusiqPrefs.isRestoreOfferShown(this)) return
        com.music.myusiq.utils.MyusiqPrefs.setRestoreOfferShown(this)
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.first_run_restore_title)
            .setMessage(R.string.first_run_restore_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.restore_data) { _, _ ->
                setupRestoreLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
            }
            .show()
    }


    /** Launches the file picker for restoring a backup during setup. */
    fun launchSetupRestorePicker() {
        setupRestoreLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
    }

    private fun checkPermissionGranted(): Boolean {
        val mediaGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return mediaGranted && notifGranted
    }

    private fun setupViewPager() {
        val adapter = SetupPagerAdapter(this)
        binding.viewPagerSetup.adapter = adapter
        binding.viewPagerSetup.isUserInputEnabled = false // Disable manual swipe, use controls

        binding.viewPagerSetup.setPageTransformer { page, position ->
            when {
                position < -1 -> { page.alpha = 0f }
                position <= 0 -> {
                    page.alpha = 1f
                    page.translationX = 0f
                    page.scaleX = 1f
                    page.scaleY = 1f
                }
                position <= 1 -> {
                    page.alpha = 1 - position
                    page.translationX = page.width * -position * 0.25f
                    val scaleFactor = 0.85f + (1 - position) * 0.15f
                    page.scaleX = scaleFactor
                    page.scaleY = scaleFactor
                }
                else -> { page.alpha = 0f }
            }
        }

        binding.viewPagerSetup.registerOnPageChangeCallback(object :
            ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updateNavigationButtons(position)
                updateProgressBar(position)
            }
        })
    }

    override fun onResume() {
        super.onResume()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("hasPermission", hasPermission)
        outState.putParcelableArrayList("selectedFolders", ArrayList(selectedFolders))
        outState.putString("chosenThemeMode", chosenThemeMode)
        outState.putString("chosenPalette", chosenPalette)
        if (::binding.isInitialized) {
            outState.putInt("currentPage", binding.viewPagerSetup.currentItem)
        }
    }

    private fun updateProgressBar(position: Int) {
        val bars = listOf(
            binding.progressStep1,
            binding.progressStep2,
            binding.progressStep3,
            binding.progressStep4,
            binding.progressStep5
        )

        val activeColor = ThemeUtils.getThemeColor(this, androidx.appcompat.R.attr.colorPrimary)
        val inactiveColor = ThemeUtils.getThemeColor(this, com.google.android.material.R.attr.colorSurfaceVariant)

        bars.forEachIndexed { index, view ->
            if (index <= position) {
                view?.backgroundTintList = ColorStateList.valueOf(activeColor)
            } else {
                view?.backgroundTintList = ColorStateList.valueOf(inactiveColor)
            }
        }
    }

    fun navigateToNextPage() {
        when (binding.viewPagerSetup.currentItem) {
            0 -> {
                binding.viewPagerSetup.currentItem = 1
            }
            1 -> {
                binding.viewPagerSetup.currentItem = 2
            }
            2 -> {
                if (hasPermission) {
                    binding.viewPagerSetup.currentItem = 3
                } else {
                    Toast.makeText(this, R.string.authorize_permissions_toast, Toast.LENGTH_SHORT).show()
                }
            }
            3 -> {
                val folders = currentFoldersFragment
                when {
                    folders == null || !folders.isScanReady() -> {
                        Toast.makeText(this, R.string.setup_scanning_audio, Toast.LENGTH_SHORT).show()
                    }
                    folders.hasSelectedFolders() -> {
                        // Commit the folder selection before moving on.
                        folders.syncFolderSelectionToPrefs()
                        binding.viewPagerSetup.currentItem = 4
                    }
                    else -> {
                        Toast.makeText(this, R.string.select_folder_to_continue, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            4 -> {
                finishSetup()
            }
        }
    }

    private fun setupNavigation() {
        binding.btnNext.setOnClickListener {
            navigateToNextPage()
        }

        binding.btnBack.setOnClickListener {
            val currentItem = binding.viewPagerSetup.currentItem
            if (currentItem > 0) {
                binding.viewPagerSetup.currentItem = currentItem - 1
            }
        }
    }

    private fun updateNavigationButtons(position: Int) {
        if (position == 0 || position == 1) {
            binding.layoutNavigation.visibility = View.GONE
            binding.divider.visibility = View.GONE
        } else {
            binding.layoutNavigation.visibility = View.VISIBLE
            binding.divider.visibility = View.VISIBLE
            binding.btnBack.visibility = View.VISIBLE
            binding.btnNext.text = if (position == 3) getString(R.string.launch_application) else getString(R.string.next_step)
        }
    }

    fun onPermissionChanged(granted: Boolean) {
        hasPermission = granted
    }

    fun onFoldersChanged(folders: List<Uri>) {
        selectedFolders = folders
    }

    fun getSelectedFolders(): List<Uri> = selectedFolders
    fun getChosenPalette(): String = chosenPalette
    fun getChosenThemeMode(): String = chosenThemeMode

    fun onThemeChanged(theme: String) {
        if (chosenThemeMode == theme) return
        chosenThemeMode = theme
        com.music.myusiq.utils.MyusiqPrefs.setCachedThemeMode(this, theme)
        lifecycleScope.launch {
            themeSettingsManager.saveThemeMode(theme)
            themeSettingsManager.applyThemeMode(theme)
        }
    }

    /** Fresh-install restore with its own file progress bar and password prompt. */
    private fun startSetupRestore(uri: Uri, password: String? = null) {
        // Single-flight: a second tap or a recreated activity must not start a
        // concurrent restore against the same database. The guard is
        // process-wide so a rotation while the old job is winding down still
        // blocks a new restore.
        if (setupRestoreInFlight) return
        if (!setupRestoreGuard.compareAndSet(false, true)) return
        setupRestoreCancelled = false
        val fileName = uri.lastPathSegment ?: "myusiq_backup.json"
        val content = layoutInflater.inflate(R.layout.dialog_transfer_progress, null)
        content.findViewById<android.widget.TextView>(R.id.tvTransferMessage).text = getString(R.string.restore_in_progress)
        val mainBar = content.findViewById<android.widget.ProgressBar>(R.id.progressTransfer)
        val filesBox = content.findViewById<android.widget.LinearLayout>(R.id.layoutFileProgress)
        val label = android.widget.TextView(this).apply { text = fileName }
        val fileBar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        filesBox.addView(label)
        filesBox.addView(fileBar)
        val dialog = MaterialAlertDialogBuilder(this)
            .setView(content)
            .setCancelable(false)
            .setNegativeButton(R.string.cancel) { _, _ ->
                setupRestoreCancelled = true
            }
            .show()
        setupRestoreDialog = dialog
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    try {
                        contentResolver.openInputStream(uri)?.use { stream ->
                            BackupManager.restoreBackup(
                                this@SetupActivity,
                                stream,
                                password = password,
                                mode = BackupManager.RestoreMode.REPLACE,
                                onProgress = { fraction ->
                                    val percent = (fraction * 100f).toInt().coerceIn(0, 100)
                                    runOnUiThread {
                                        if (!isDestroyed && !isFinishing && !setupRestoreCancelled) {
                                            mainBar.progress = percent
                                            fileBar.progress = percent
                                        }
                                    }
                                },
                                shouldContinue = { !setupRestoreCancelled && !isDestroyed && !isFinishing },
                            )
                        } ?: BackupManager.RestoreResult.NotABackup
                    } catch (e: Exception) {
                        BackupManager.RestoreResult.Failed(e.message ?: e.javaClass.simpleName)
                    }
                }
                if (!isFinishing && !isDestroyed && !setupRestoreCancelled) {
                    dialog.dismiss()
                    setupRestoreDialog = null
                    if (result is BackupManager.RestoreResult.PasswordRequired) {
                        askSetupRestorePassword(uri)
                        return@launch
                    }
                    if (result is BackupManager.RestoreResult.Success) {
                        // Setup keeps the restored theme, palette and typography
                        // instead of the values read before the restore.
                        chosenThemeMode = com.music.myusiq.utils.MyusiqPrefs.cachedThemeMode(this@SetupActivity, chosenThemeMode)
                        chosenPalette = com.music.myusiq.utils.MyusiqPrefs.cachedColorStyle(this@SetupActivity, chosenPalette)
                        val restoredFont = com.music.myusiq.utils.MyusiqPrefs.cachedUseCustomFont(this@SetupActivity)
                        themeSettingsManager.applyThemeMode(chosenThemeMode)
                        themeSettingsManager.applyColorStyle(this@SetupActivity, chosenPalette)
                        if (chosenPalette == "system_colors") {
                            runCatching { DynamicColors.applyToActivityIfAvailable(this@SetupActivity) }
                        }
                        themeSettingsManager.applyTypography(this@SetupActivity, restoredFont)
                    }
                    Toast.makeText(this@SetupActivity, BackupMessages.of(this@SetupActivity, result), Toast.LENGTH_LONG).show()
                } else {
                    dialog.dismiss()
                    if (setupRestoreDialog === dialog) setupRestoreDialog = null
                }
            } finally {
                setupRestoreGuard.set(false)
            }
        }
    }

    private companion object {
        /**
         * Only one setup restore may run in the process at a time. The guard is
         * process-wide so a recreated activity cannot start a second restore
         * while the old job is still winding down.
         */
        val setupRestoreGuard = java.util.concurrent.atomic.AtomicBoolean(false)
    }

    private val setupRestoreInFlight: Boolean get() = setupRestoreGuard.get()

    private fun askSetupRestorePassword(uri: Uri) {
        val density = resources.displayMetrics.density
        val input = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            hint = getString(R.string.backup_password_hint)
        }
        val wrap = android.widget.FrameLayout(this).apply {
            val pad = (24 * density).toInt()
            setPadding(pad, (8 * density).toInt(), pad, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.backup_password_restore_title)
            .setMessage(R.string.backup_password_restore_message)
            .setView(wrap)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.restore_data) { _, _ ->
                startSetupRestore(uri, input.text?.toString().orEmpty())
            }
            .show()
    }

    override fun onDestroy() {
        // Stop the IO job before the activity goes away: the restore checks
        // shouldContinue between steps and rolls back, so nothing keeps writing
        // the database after this activity is destroyed.
        setupRestoreCancelled = true
        setupRestoreDialog?.dismiss()
        setupRestoreDialog = null
        super.onDestroy()
    }

    fun onPaletteChanged(palette: String) {
        if (chosenPalette == palette) return
        chosenPalette = palette
        com.music.myusiq.utils.MyusiqPrefs.setCachedColorStyle(this, palette)
        lifecycleScope.launch {
            runCatching { themeSettingsManager.saveColorStyle(palette) }
            if (!isFinishing && !isDestroyed) recreate()
        }
    }

    private fun finishSetup() {
        binding.btnNext.isEnabled = false
        val cachedFont = com.music.myusiq.utils.MyusiqPrefs.cachedUseCustomFont(this@SetupActivity)
        lifecycleScope.launch {
            try {
                themeSettingsManager.saveThemeMode(chosenThemeMode)
                themeSettingsManager.saveColorStyle(chosenPalette)
                themeSettingsManager.saveUseCustomFont(cachedFont)
                themeSettingsManager.applyThemeMode(chosenThemeMode)
            } catch (_: Exception) {
                // Ignore
            }
            
            val folderPreferences = FolderPreferences(applicationContext)
            currentFoldersFragment?.syncFolderSelectionToPrefs()
            selectedFolders.forEach { uri ->
                folderPreferences.addAllowedFolderUri(uri.toString())
            }
            // The library is scanned right after setup; drop the cache so the
            // folders chosen here are visible at once.
            com.music.myusiq.data.platform.AndroidMusicScanner.invalidateCache()

            com.music.myusiq.utils.MyusiqPrefs.setCachedThemeMode(this@SetupActivity, chosenThemeMode)
            com.music.myusiq.utils.MyusiqPrefs.setCachedColorStyle(this@SetupActivity, chosenPalette)
            com.music.myusiq.utils.MyusiqPrefs.setCachedUseCustomFont(this@SetupActivity, cachedFont)
            
            getSharedPreferences("app_setup_prefs", MODE_PRIVATE).edit().apply {
                putBoolean("is_setup_complete", true)
                putString("use_theme_mode_string", chosenThemeMode)
                apply()
            }

            launchMainActivityAndFinish()
        }
    }

    private fun launchMainActivityAndFinish() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private class SetupPagerAdapter(activity: AppCompatActivity) : FragmentStateAdapter(activity) {
        override fun getItemCount(): Int = 5
        override fun createFragment(position: Int): Fragment {
            return when (position) {
                0 -> SetupWelcomeFragment()
                1 -> SetupRestoreFragment()
                2 -> SetupPermissionFragment()
                3 -> SetupFoldersFragment()
                else -> SetupPersonalizeFragment()
            }
        }
    }
}
