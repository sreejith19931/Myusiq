package com.music.myusiq.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.music.myusiq.R
import com.music.myusiq.data.platform.AndroidMusicScanner
import com.music.myusiq.databinding.FragmentSetupFoldersBinding
import com.music.myusiq.domain.models.FolderItem
import com.music.myusiq.ui.adapters.CustomFolderAdapter
import com.music.myusiq.ui.adapters.CustomFolderItem
import com.music.myusiq.ui.adapters.FolderAdapter
import com.music.myusiq.utils.FolderPreferences
import com.music.myusiq.utils.applyAppTypography
import com.music.myusiq.utils.PathMatch
import com.music.myusiq.utils.PlatformUtils
import com.music.myusiq.utils.SetupFolderPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SetupFoldersFragment : Fragment(R.layout.fragment_setup_folders) {
    private var _binding: FragmentSetupFoldersBinding? = null
    private val binding get() = _binding!!

    private val selectedFolders = mutableSetOf<Uri>()
    private lateinit var folderAdapter: FolderAdapter
    private lateinit var customFolderAdapter: CustomFolderAdapter

    private var discoveredFoldersList = listOf<FolderItem>()
    @Volatile private var cachedFolderMap: Map<String, Int>? = null
    private var folderScanJob: Job? = null

    // Scan-all selection snapshot. The default is NOTHING selected: users opt
    // folders in by toggling them on. The blacklist is only written when the
    // setup flow commits (syncFolderSelectionToPrefs), so merely visiting
    // this step never changes the running library.
    private val scanAllSelection = mutableSetOf<String>()
    private var scanSelectionInitialized = false
    private var scanReady = false
    private var scanning = false

    private val openDocumentTreeLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        uri?.let {
            addFolder(it)
            (activity as? SetupActivity)?.onFoldersChanged(selectedFolders.toList())
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentSetupFoldersBinding.bind(view)
        (activity as? SetupActivity)?.registerFoldersFragment(this)
        restoreScanState(savedInstanceState)

        setupRecyclerViews()
        setupModeToggle()
        setupSmartPresets()

        // Restore previously selected or saved folders
        val activityFolders = (activity as? SetupActivity)?.getSelectedFolders() ?: emptyList()
        if (activityFolders.isNotEmpty()) {
            selectedFolders.addAll(activityFolders)
        } else {
            val savedFolderUris = FolderPreferences(requireContext()).getAllowedFolderUris()
            savedFolderUris.forEach { uriStr ->
                try {
                    selectedFolders.add(uriStr.toUri())
                } catch (_: Exception) {}
            }
        }

        binding.btnSelectFolder.setOnClickListener {
            openDocumentTreeLauncher.launch(null)
        }

        if (cachedFolderMap != null && scanReady) {
            refreshFolderInclusions()
        } else if (checkPermissionGranted()) {
            loadDeviceFolders(forceRescan = true)
        } else {
            updateScanningUi()
        }
        updateUI()
    }

    override fun onResume() {
        super.onResume()
        if (checkPermissionGranted() && cachedFolderMap == null && folderScanJob?.isActive != true) {
            loadDeviceFolders(forceRescan = true)
        }
    }

    private fun restoreScanState(state: Bundle?) {
        if (state == null) return
        scanAllSelection.clear()
        scanAllSelection.addAll(state.getStringArrayList(KEY_SELECTION) ?: emptyList())
        scanSelectionInitialized = state.getBoolean(KEY_INITIALIZED, false)
        scanReady = state.getBoolean(KEY_READY, false)
        val paths = state.getStringArrayList(KEY_PATHS)
        val counts = state.getIntegerArrayList(KEY_COUNTS)
        if (paths != null && counts != null && paths.size == counts.size) {
            val restored = LinkedHashMap<String, Int>()
            paths.forEachIndexed { index, path -> restored[path] = counts[index] }
            cachedFolderMap = restored
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(KEY_SELECTION, ArrayList(scanAllSelection))
        outState.putBoolean(KEY_INITIALIZED, scanSelectionInitialized)
        outState.putBoolean(KEY_READY, scanReady)
        cachedFolderMap?.let { map ->
            outState.putStringArrayList(KEY_PATHS, ArrayList(map.keys))
            outState.putIntegerArrayList(KEY_COUNTS, ArrayList(map.values))
        }
    }

    private fun checkPermissionGranted(): Boolean {
        val ctx = context ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun setupRecyclerViews() {
        folderAdapter = FolderAdapter(
            onToggleFolder = { folder, isChecked ->
                if (isChecked) {
                    scanAllSelection.add(folder.absolutePath)
                } else {
                    scanAllSelection.remove(folder.absolutePath)
                }
                refreshFolderInclusions()
            },
            onFolderClicked = { _ -> },
            onPlayFolderRequested = { _ -> }
        )
        binding.rvSetupFolders.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSetupFolders.adapter = folderAdapter

        customFolderAdapter = CustomFolderAdapter(
            onRemoveFolderClicked = { customItem ->
                removeCustomFolder(customItem)
            }
        )
        binding.rvCustomFolders.layoutManager = LinearLayoutManager(requireContext())
        binding.rvCustomFolders.adapter = customFolderAdapter
    }

    private fun setupModeToggle() {
        val prefs = FolderPreferences(requireContext())
        val currentMode = prefs.getScanMode()

        if (currentMode == FolderPreferences.SCAN_MODE_WHITELIST) {
            binding.toggleGroupScanMode.check(R.id.btnModeWhitelist)
        } else {
            binding.toggleGroupScanMode.check(R.id.btnModeScanAll)
        }

        binding.toggleGroupScanMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val newMode = if (checkedId == R.id.btnModeWhitelist) {
                    FolderPreferences.SCAN_MODE_WHITELIST
                } else {
                    FolderPreferences.SCAN_MODE_ALL
                }
                prefs.setScanMode(newMode)
                updateUI()
                refreshFolderInclusions()
            }
        }
    }

    private fun setupSmartPresets() {
        val prefs = FolderPreferences(requireContext())

        binding.chipExcludeVoiceNotes.applyAppTypography()
        binding.chipExcludeMessaging.applyAppTypography()
        binding.chipExcludeRingtones.applyAppTypography()

        binding.chipExcludeVoiceNotes.isChecked = prefs.isExcludeVoiceNotesEnabled()
        binding.chipExcludeMessaging.isChecked = prefs.isExcludeMessagingEnabled()
        binding.chipExcludeRingtones.isChecked = prefs.isExcludeRingtonesEnabled()

        binding.chipExcludeVoiceNotes.setOnCheckedChangeListener { _, isChecked ->
            prefs.setExcludeVoiceNotesEnabled(isChecked)
            refreshFolderInclusions()
        }
        binding.chipExcludeMessaging.setOnCheckedChangeListener { _, isChecked ->
            prefs.setExcludeMessagingEnabled(isChecked)
            refreshFolderInclusions()
        }
        binding.chipExcludeRingtones.setOnCheckedChangeListener { _, isChecked ->
            prefs.setExcludeRingtonesEnabled(isChecked)
            refreshFolderInclusions()
        }
    }

    private fun loadDeviceFolders(forceRescan: Boolean = false) {
        if (!forceRescan && cachedFolderMap != null) {
            refreshFolderInclusions()
            return
        }

        if (!checkPermissionGranted()) {
            cachedFolderMap = null
            scanReady = false
            scanning = false
            updateScanningUi()
            return
        }

        folderScanJob?.cancel()
        scanning = true
        scanReady = false
        updateScanningUi()
        folderScanJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val ctx = context?.applicationContext ?: return@launch
            val scanner = AndroidMusicScanner(ctx)
            // Setup lists folders before any rescan exists, so it walks too.
            val songs = scanner.scanAllSongs(deep = true)

            val folderMap = mutableMapOf<String, Int>()
            songs.forEach { song ->
                val lastSlash = song.path.lastIndexOf('/')
                val parent = if (lastSlash != -1) song.path.substring(0, lastSlash) else ""
                if (parent.isNotEmpty()) {
                    folderMap[parent] = (folderMap[parent] ?: 0) + 1
                }
            }

            val commonDirs = listOf(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PODCASTS),
                java.io.File(Environment.getExternalStorageDirectory(), "Audio"),
            )
            for (dir in commonDirs) {
                if (dir.exists() && dir.isDirectory) {
                    val normPath = PlatformUtils.normalizePath(dir.absolutePath)
                    if (!folderMap.containsKey(normPath)) {
                        folderMap[normPath] = 0
                    }
                }
            }

            withContext(Dispatchers.Main) {
                // Publish on Main only, after the scan is complete.
                cachedFolderMap = folderMap
                scanReady = true
                scanning = false
                if (_binding != null) refreshFolderInclusions()
            }
        }
    }

    private fun updateScanningUi() {
        val b = _binding ?: return
        b.pbLoadingFolders.visibility = if (scanning) View.VISIBLE else View.GONE
        updateLiveSummary()
    }


    private fun refreshFolderInclusions() {
        val folderMap = cachedFolderMap
        if (folderMap == null) {
            if (checkPermissionGranted() && folderScanJob?.isActive != true) {
                loadDeviceFolders(forceRescan = true)
            }
            return
        }
        if (!scanReady) return
        val ctx = context ?: return
        val prefs = FolderPreferences(ctx)

        val scanner = AndroidMusicScanner(ctx)
        val blacklistedPaths = scanner.getBlacklistedFolderPaths()
        val allowedPaths = scanner.getAllowedFolderUris()

        // Initialize the selection snapshot once. Users with any prior folder
        // configuration keep their effective state (included = not excluded).
        // A fresh, untouched install defaults to the public Music folder (or
        // every discovered folder when there is no Music folder), so setup
        // finds tracks instead of blacklisting the whole phone. Do NOT seed the
        // blacklist here: merely visiting this step must not change the library.
        if (!scanSelectionInitialized) {
            scanSelectionInitialized = true
            if (prefs.hasAnyFolderConfiguration()) {
                scanAllSelection.addAll(
                    folderMap.keys.filter { path ->
                        val isAllowed = allowedPaths.isEmpty() ||
                            allowedPaths.any { PathMatch.isUnder(path.lowercase(), it.lowercase()) }
                        val isBlacklisted = blacklistedPaths.any { PathMatch.matchesExclusion(path.lowercase(), it.lowercase()) }
                        isAllowed && !isBlacklisted
                    },
                )
            } else if (scanAllSelection.isEmpty()) {
                val musicRoot = Environment
                    .getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC).absolutePath
                scanAllSelection.addAll(SetupFolderPolicy.defaultSelection(folderMap.keys, musicRoot))
            }
        }

        val items = folderMap.map { (path, count) ->
            FolderItem(path, count, scanAllSelection.any { it.equals(path, ignoreCase = true) })
        }.sortedBy { it.folderName.lowercase() }

        discoveredFoldersList = items

        _binding?.let { b ->
            folderAdapter.submitList(items)
            b.tvScannedFoldersLabel.visibility = if (items.isNotEmpty()) View.VISIBLE else View.GONE
            updateScanningUi()
        }
    }

    private fun addFolder(uri: Uri) {
        try {
            requireContext().contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (e: Exception) {
            com.music.myusiq.utils.AppLog.w("SetupFoldersFragment", "Could not take persistable URI permission for $uri: ${e.message}")
        }
        selectedFolders.add(uri)

        val prefs = FolderPreferences(requireContext())
        prefs.addAllowedFolderUri(uri.toString())
        AndroidMusicScanner.invalidateCache()

        // The whitelist entry is explicit user intent: drop any blacklist
        // entries covering this folder (the folder itself or an ancestor of
        // it - setup's initial "deselect all" seeding would otherwise veto
        // the chosen folder). Descendant entries stay so the user can still
        // exclude subfolders of a whitelisted tree.
        val resolved = AndroidMusicScanner(requireContext()).getAllowedFolderUris()
        if (resolved.isNotEmpty()) {
            val bl = prefs.getBlacklistedFolderPaths().filterNot { blacklistEntry ->
                val entry = blacklistEntry.lowercase()
                resolved.any { allowed ->
                    val path = allowed.lowercase()
                    path == entry || PathMatch.isUnder(path, entry)
                }
            }.toSet()
            prefs.setBlacklistedFolderPaths(bl)
        }

        updateUI()
        loadDeviceFolders(forceRescan = true)
    }

    private fun removeCustomFolder(customItem: CustomFolderItem) {
        val uriStr = customItem.uriString
        val uri = runCatching { uriStr.toUri() }.getOrNull()
        if (uri != null) {
            selectedFolders.remove(uri)
            runCatching {
                requireContext().contentResolver.releasePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }

        val prefs = FolderPreferences(requireContext())
        prefs.removeAllowedFolderUri(uriStr)
        AndroidMusicScanner.invalidateCache()

        (activity as? SetupActivity)?.onFoldersChanged(selectedFolders.toList())

        updateUI()
        refreshFolderInclusions()
    }

    private fun updateUI() {
        val prefs = FolderPreferences(requireContext())
        val isWhitelistMode = prefs.getScanMode() == FolderPreferences.SCAN_MODE_WHITELIST

        if (isWhitelistMode) {
            binding.cardSmartPresets.visibility = View.GONE
            binding.cardDiscoveredFolders.visibility = View.GONE
            binding.cardWhitelistFolders.visibility = View.VISIBLE

            val resolvedFolderUris = AndroidMusicScanner(requireContext()).getAllowedFolderUris()
            val customItems = selectedFolders.map { uri ->
                val folderName = if (DocumentsContract.isTreeUri(uri)) {
                    val documentId = DocumentsContract.getTreeDocumentId(uri)
                    documentId.split(":").lastOrNull() ?: documentId
                } else {
                    uri.lastPathSegment ?: getString(R.string.i18n_custom_folder)
                }
                // Show a human-readable path under the name instead of the raw
                // content:// URI the picker returns.
                val resolvedPath = resolvedFolderUris.firstOrNull { p ->
                    p == folderName.lowercase() || p.endsWith("/${folderName.lowercase()}")
                }
                CustomFolderItem(
                    uriString = uri.toString(),
                    displayName = folderName,
                    displayPath = resolvedPath ?: uri.toString(),
                )
            }

            customFolderAdapter.submitList(customItems)
            binding.tvEmptyWhitelistMessage.visibility = if (customItems.isEmpty()) View.VISIBLE else View.GONE
            binding.rvCustomFolders.visibility = if (customItems.isNotEmpty()) View.VISIBLE else View.GONE
        } else {
            binding.cardSmartPresets.visibility = View.VISIBLE
            binding.cardDiscoveredFolders.visibility = View.VISIBLE
            binding.cardWhitelistFolders.visibility = View.GONE
        }

        updateLiveSummary()
    }

    private fun updateLiveSummary() {
        val prefs = FolderPreferences(requireContext())
        val isWhitelistMode = prefs.getScanMode() == FolderPreferences.SCAN_MODE_WHITELIST

        if (!isWhitelistMode && scanning) {
            binding.tvLiveTrackSummary.text = getString(R.string.setup_scanning_audio)
            return
        }

        if (isWhitelistMode) {
            val count = selectedFolders.size
            if (count == 0) {
                binding.tvLiveTrackSummary.text = getString(R.string.i18n_no_whitelist_dirs)
            } else {
                binding.tvLiveTrackSummary.text = getString(
                    if (count == 1) R.string.i18n_whitelist_active_one else R.string.i18n_whitelist_active_other,
                    count,
                )
            }
        } else {
            val activeFolders = discoveredFoldersList.filter { it.isIncluded }
            val totalTracks = activeFolders.sumOf { it.songCount }
            val folderCount = activeFolders.size

            binding.tvLiveTrackSummary.text = getString(
                if (folderCount == 1) R.string.i18n_tracks_found_one else R.string.i18n_tracks_found_other,
                totalTracks,
                folderCount,
            )
        }
    }

    override fun onDestroyView() {
        folderScanJob?.cancel()
        folderScanJob = null
        super.onDestroyView()
        (activity as? SetupActivity)?.registerFoldersFragment(null)
        _binding = null
    }

    /** True once the folder scan has produced a list the user can act on. */
    fun isScanReady(): Boolean = scanReady

    fun hasSelectedFolders(): Boolean {
        val prefs = FolderPreferences(requireContext())
        val isWhitelistMode = prefs.getScanMode() == FolderPreferences.SCAN_MODE_WHITELIST
        return if (isWhitelistMode) {
            selectedFolders.isNotEmpty() || prefs.getAllowedFolderUris().isNotEmpty()
        } else {
            // Never allow Next before the scan is ready or with an empty
            // selection: an empty selection would blacklist every folder.
            SetupFolderPolicy.canContinue(scanReady, scanAllSelection)
        }
    }

    /**
     * Persist the scan-all selection snapshot to the blacklist. Existing
     * entries that don't cover a folder the user explicitly included are
     * preserved (smart-filter chips, stale paths); every discovered folder
     * left deselected is excluded. An empty selection is never committed as
     * a blacklist: a fresh install falls back to the default Music selection.
     * Called when the setup flow moves past the folder step, never on merely
     * viewing it.
     */
    fun syncFolderSelectionToPrefs() {
        if (!scanSelectionInitialized || !scanReady) return
        val discovered = cachedFolderMap?.keys ?: return
        val prefs = FolderPreferences(requireContext())
        if (scanAllSelection.isEmpty() && !prefs.hasAnyFolderConfiguration()) {
            val musicRoot = Environment
                .getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC).absolutePath
            scanAllSelection.addAll(SetupFolderPolicy.defaultSelection(discovered, musicRoot))
        }
        val kept = SetupFolderPolicy.blacklistForSelection(
            prefs.getBlacklistedFolderPaths(),
            discovered,
            scanAllSelection,
        ) ?: return
        prefs.setBlacklistedFolderPaths(kept)
        prefs.setScanAllCommitted()
    }

    companion object {
        private const val KEY_SELECTION = "setup_scan_selection"
        private const val KEY_INITIALIZED = "setup_scan_selection_initialized"
        private const val KEY_READY = "setup_scan_ready"
        private const val KEY_PATHS = "setup_scan_paths"
        private const val KEY_COUNTS = "setup_scan_counts"
    }
}
