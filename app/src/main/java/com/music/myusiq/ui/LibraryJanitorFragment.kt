package com.music.myusiq.ui

import android.annotation.SuppressLint
import android.content.ContentUris
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import com.music.myusiq.domain.models.Song
import com.music.myusiq.ui.janitor.JanitorScope
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.ui.components.JanitorReviewBottomSheet
import com.music.myusiq.utils.*
import com.music.myusiq.R

class LibraryJanitorFragment : Fragment(R.layout.fragment_library_janitor) {
    private val viewModel: PlaybackViewModel by activityViewModels()

    private lateinit var tvDuplicateStatus: TextView
    private lateinit var btnCleanDuplicates: MaterialButton
    private lateinit var cardAutoFix: View
    private lateinit var tvAutoFixStatus: TextView
    private lateinit var progressScan: com.google.android.material.progressindicator.LinearProgressIndicator
    private lateinit var btnAutoFixAll: MaterialButton
    private lateinit var btnRescanAllTracks: MaterialButton
    private lateinit var cardUndoFix: View
    private lateinit var btnUndoLastFix: MaterialButton
    private lateinit var tvScopeStatus: TextView
    private lateinit var btnChooseScope: MaterialButton
    private lateinit var tvJanitorOffline: TextView

    /** The folders the next pass is limited to. Empty means every folder. */
    private var scopeFolders: Set<String> = emptySet()

    private var duplicateGroups: List<List<Song>> = emptyList()
    private var duplicateSizes: Map<Long, Long> = emptyMap()
    private var activeScanJob: kotlinx.coroutines.Job? = null
    private var autoFixJob: kotlinx.coroutines.Job? = null

    override fun onDestroyView() {
        activeScanJob?.cancel()
        activeScanJob = null
        autoFixJob?.cancel()
        autoFixJob = null
        super.onDestroyView()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        tvDuplicateStatus = view.findViewById(R.id.tvDuplicateStatus)
        btnCleanDuplicates = view.findViewById(R.id.btnCleanDuplicates)
        cardAutoFix = view.findViewById(R.id.cardAutoFix)
        tvAutoFixStatus = view.findViewById(R.id.tvAutoFixStatus)
        progressScan = view.findViewById(R.id.progressJanitorScan)
        btnAutoFixAll = view.findViewById(R.id.btnAutoFixAll)
        btnRescanAllTracks = view.findViewById(R.id.btnRescanAllTracks)
        cardUndoFix = view.findViewById(R.id.cardUndoFix)
        btnUndoLastFix = view.findViewById(R.id.btnUndoLastFix)
        tvScopeStatus = view.findViewById(R.id.tvScopeStatus)
        btnChooseScope = view.findViewById(R.id.btnChooseScope)
        tvJanitorOffline = view.findViewById(R.id.tvJanitorOffline)
        updateOfflineBadge()

        scopeFolders = JanitorScope.load(requireContext())
        updateScopeStatus()
        btnChooseScope.setOnClickListener { showScopeDialog() }

        setupObservers()
        updateUndoCardVisibility()

        parentFragmentManager.setFragmentResultListener(
            JanitorReviewBottomSheet.RESULT_REFRESH,
            viewLifecycleOwner,
        ) { _, _ -> performScan() }

        btnCleanDuplicates.setOnClickListener { showCleanDuplicatesDialog() }
        btnAutoFixAll.setOnClickListener { startAutoFix() }
        btnRescanAllTracks.setOnClickListener { startRescanAllTracks() }
        cardAutoFix.setOnClickListener { startAutoFix() }
        tvAutoFixStatus.setOnClickListener { startAutoFix() }
        btnUndoLastFix.setOnClickListener { performRevertMetadataFix() }

        context?.let { ctx ->
            PageGuideManager.showGuideIfNeeded(
                ctx,
                pageKey = "janitor",
                pageTitle = ctx.getString(R.string.i18n_guide_janitor_title),
                headerIconRes = R.drawable.ic_edit,
                features = listOf(
                    GuideFeatureItem(R.drawable.ic_edit, ctx.getString(R.string.i18n_guide_janitor_f1_title), ctx.getString(R.string.i18n_guide_janitor_f1_body)),
                    GuideFeatureItem(R.drawable.ic_album, ctx.getString(R.string.i18n_guide_janitor_f2_title), ctx.getString(R.string.i18n_guide_janitor_f2_body)),
                    GuideFeatureItem(R.drawable.ic_tracks, ctx.getString(R.string.i18n_guide_janitor_f3_title), ctx.getString(R.string.i18n_guide_janitor_f3_body))
                )
            )
        }

        if (arguments?.getBoolean("auto_start_scan", false) == true) {
            arguments?.putBoolean("auto_start_scan", false)
            val appContext = context?.applicationContext
            if (appContext != null) {
                view.post {
                    if (view == null || !isAdded) return@post
                    viewLifecycleOwner.lifecycleScope.launch {
                        // A fresh background scan may already be persisted — open it
                        // directly instead of re-scanning the whole library online.
                        val cached = withContext(Dispatchers.IO) {
                            val loaded = JanitorResultsCache.load(appContext) ?: return@withContext null
                            val items = JanitorResultsCache.rebuildItems(
                                appContext, viewModel.songsLibrary.value
                            )
                            items to loaded.scannedIds
                        }
                        if (view == null || !isAdded) return@launch
                        if (cached != null && cached.first.isNotEmpty()) {
                            viewModel.showCachedJanitorResults(cached.first, cached.second)
                            JanitorReviewBottomSheet().show(parentFragmentManager, JanitorReviewBottomSheet.TAG)
                        } else {
                            startAutoFix()
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::tvJanitorOffline.isInitialized) updateOfflineBadge()
    }

    /** The Janitor online steps are off while the Offline only switch is on. */
    private fun updateOfflineBadge() {
        tvJanitorOffline.isVisible = !OfflineGate.networkAllowed()
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun setupObservers() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Debounced: rapid library/artwork emissions re-trigger the
                // whole duplicate scan; wait for things to settle first.
                launch {
                    viewModel.songsLibrary.debounce(600).collectLatest { performScan() }
                }
                launch {
                    viewModel.artworkRefreshSignatures.debounce(600).collectLatest { performScan() }
                }
                launch {
                    viewModel.janitorScanState.collectLatest { state ->
                        when (state) {
                            is com.music.myusiq.domain.usecase.ScanState.Progress -> {
                                tvAutoFixStatus.text = if (state.total > 0 && state.folder.isNotBlank()) {
                                    getString(R.string.janitor_progress_folder, state.folder, state.done, state.total)
                                } else {
                                    state.message
                                }
                                // UI 9: switch from the spinner to a real bar as
                                // soon as the scan reports a percentage.
                                if (state.percentage > 0) {
                                    progressScan.isIndeterminate = false
                                    progressScan.setProgressCompat(state.percentage.coerceIn(0, 100), true)
                                }
                            }
                            is com.music.myusiq.domain.usecase.ScanState.ScanCompleted -> {
                                tvAutoFixStatus.text = getString(R.string.janitor_scan_complete)
                                progressScan.visibility = View.GONE
                                btnAutoFixAll.isEnabled = true
                                performScan()
                            }
                            null -> {}
                            else -> {}
                        }
                    }
                }
                launch {
                    viewModel.isJanitorScanning.collectLatest { isScanning ->
                        btnAutoFixAll.isEnabled = !isScanning
                        btnRescanAllTracks.isEnabled = !isScanning
                        progressScan.visibility = if (isScanning) View.VISIBLE else View.GONE
                        // UI 9: a scan with no numbers yet shows a moving bar
                        // instead of a bar that sits at 0 and looks stuck.
                        if (isScanning) progressScan.isIndeterminate = true
                    }
                }
            }
        }
    }

    private fun needsFixOrArtwork(context: android.content.Context, song: Song): Boolean {
        val isMessy = isMessyOrUnknownTrack(song)
        val artFile = ArtworkUtils.getArtworkFile(context, song.id, song.path, song.album, song.albumArtist)
        val hasMissingArt = artFile == null || !artFile.exists() || artFile.length() == 0L
        return isMessy || hasMissingArt
    }

    /** The tracks the Janitor may touch: the chosen folders, or all of them. */
    private fun scopedSongs(songs: List<Song>): List<Song> = JanitorScope.filter(songs, scopeFolders)

    private fun updateScopeStatus() {
        val summary = JanitorScope.summary(viewModel.songsLibrary.value, scopeFolders)
        tvScopeStatus.text = if (summary.isAll) {
            getString(R.string.janitor_scope_all, summary.trackCount)
        } else {
            getString(R.string.janitor_scope_some, summary.folderCount, summary.trackCount)
        }
    }

    /**
     * Pick the folders for the next pass. The count of tracks in the chosen
     * scope is shown before the pass starts, and the choice is remembered.
     */
    private fun showScopeDialog() {
        if (view == null || !isAdded) return
        val songs = viewModel.songsLibrary.value
        val folders = JanitorScope.folders(songs)
        if (folders.isEmpty()) {
            Toast.makeText(requireContext(), R.string.janitor_no_tracks, Toast.LENGTH_SHORT).show()
            return
        }

        val labels = folders.map { "${it.name} (${it.trackCount})" }.toTypedArray()
        val checked = BooleanArray(folders.size) { folders[it].path in scopeFolders }

        fun chosenNow(): Set<String> =
            folders.filterIndexed { index, _ -> checked[index] }.map { it.path }.toSet()

        // The count sits on the confirm button: a dialog cannot show a message
        // and a tick list at the same time, and the list is the point here.
        fun countText(): String =
            getString(
                R.string.janitor_scope_apply_count,
                JanitorScope.summary(songs, chosenNow()).trackCount,
            )

        lateinit var dialog: androidx.appcompat.app.AlertDialog
        dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.janitor_scope_dialog_title)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
                dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.text = countText()
            }
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.janitor_scope_apply) { _, _ ->
                scopeFolders = chosenNow()
                JanitorScope.save(requireContext(), scopeFolders)
                updateScopeStatus()
                performScan()
            }
            .create()
        dialog.show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.text = countText()
    }

    private fun startRescanAllTracks() {
        if (view == null || !isAdded) return
        val allSongs = scopedSongs(viewModel.songsLibrary.value)
        if (allSongs.isEmpty()) {
            val message = if (scopeFolders.isEmpty()) R.string.janitor_no_tracks else R.string.janitor_scope_none
            Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
            return
        }

        startAcousticAutoId()

        val appContext = requireContext().applicationContext
        com.music.myusiq.utils.MyusiqPrefs.setJanitorInitialScanDone(appContext)

        // A full rescan means review everything again, including tracks the
        // Janitor already marked as processed.
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                com.music.myusiq.utils.JanitorProcessedCache.clear(appContext)
            }
            if (view == null || !isAdded) return@launch
            showUnifiedJanitorDialog(allSongs)
        }
    }

    private fun startAcousticAutoId() {
        val ctx = context?.applicationContext ?: return
        if (!OfflineGate.networkAllowed() ||
            !com.music.myusiq.service.JanitorAutoImprove.isEnabled(ctx)
        ) {
            // Say why the background pass did not start instead of silently
            // skipping it after a manual rescan.
            val message = if (!OfflineGate.networkAllowed()) {
                R.string.janitor_offline_badge
            } else {
                R.string.acoustic_id_disabled
            }
            Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val constraints = androidx.work.Constraints.Builder()
                .setRequiredNetworkType(androidx.work.NetworkType.UNMETERED)
                .setRequiresBatteryNotLow(true)
                .build()
            val workRequest = androidx.work.OneTimeWorkRequestBuilder<com.music.myusiq.service.AudioMatcherWorker>()
                .setConstraints(constraints)
                .build()
            androidx.work.WorkManager.getInstance(ctx).enqueueUniqueWork(
                "acoustic_auto_id",
                androidx.work.ExistingWorkPolicy.KEEP,
                workRequest,
            )
            Toast.makeText(ctx, R.string.acoustic_id_started, Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            // WorkManager unavailable: the interactive pass still runs.
        }
    }

    private fun startAutoFix() {
        if (view == null || !isAdded) return
        if (autoFixJob?.isActive == true) return
        val appContext = context?.applicationContext ?: return
        val allSongs = scopedSongs(viewModel.songsLibrary.value)
        if (allSongs.isEmpty()) {
            val message = if (scopeFolders.isEmpty()) R.string.janitor_no_tracks else R.string.janitor_scope_none
            Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
            return
        }

        // One action for every field: the scan reads the file, the names and
        // the online match, and proposes one merged fix per track. Checking
        // artwork files and metadata always runs fresh off the main thread.
        tvAutoFixStatus.text = getString(R.string.janitor_checking_health)
        btnAutoFixAll.isEnabled = false
        autoFixJob = viewLifecycleOwner.lifecycleScope.launch {
            val candidates = withContext(Dispatchers.IO) {
                allSongs.filter { song ->
                    needsFixOrArtwork(appContext, song) &&
                        !com.music.myusiq.utils.JanitorProcessedCache.isProcessed(appContext, song)
                }
            }
            if (view == null || !isAdded) return@launch
            btnAutoFixAll.isEnabled = !viewModel.isJanitorScanning.value
            if (candidates.isEmpty()) {
                tvAutoFixStatus.text = getString(R.string.janitor_clean_hint)
                Toast.makeText(
                    appContext,
                    R.string.janitor_all_up_to_date,
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }

            // Reopen a persisted scan (from an earlier background pass or a
            // review sheet dismissed by accident) when it covered the tracks
            // still waiting, instead of making the user sit through a re-scan.
            val cached = withContext(Dispatchers.IO) {
                val loaded = JanitorResultsCache.load(appContext) ?: return@withContext null
                val candidateIds = candidates.map { it.id.toString() }.toSet()
                if (loaded.scannedIds.isEmpty() || !candidateIds.all { it in loaded.scannedIds }) {
                    return@withContext null
                }
                val items = JanitorResultsCache.rebuildItems(appContext, viewModel.songsLibrary.value)
                    .filter { it.songId in candidateIds }
                if (items.isEmpty()) null else items to loaded.scannedIds
            }
            if (view == null || !isAdded) return@launch
            if (cached != null) {
                viewModel.showCachedJanitorResults(cached.first, cached.second)
                if (parentFragmentManager.findFragmentByTag(JanitorReviewBottomSheet.TAG) == null) {
                    JanitorReviewBottomSheet().show(parentFragmentManager, JanitorReviewBottomSheet.TAG)
                }
                return@launch
            }

            com.music.myusiq.utils.MyusiqPrefs.setJanitorInitialScanDone(appContext)
            showUnifiedJanitorDialog(candidates)
        }
    }

    private fun showUnifiedJanitorDialog(tracksToScan: List<Song>) {
        if (view == null || !isAdded) return
        val appContext = context?.applicationContext ?: return
        if (parentFragmentManager.findFragmentByTag(JanitorReviewBottomSheet.TAG) != null) return
        viewModel.startJanitorScan(tracksToScan, appContext)
        val bottomSheet = JanitorReviewBottomSheet()
        bottomSheet.show(parentFragmentManager, JanitorReviewBottomSheet.TAG)
    }

    private fun isMessyOrUnknownTrack(song: Song): Boolean =
        com.music.myusiq.domain.usecase.JanitorTrackPolicy.isMessyOrUnknownTrack(song)

    private fun calculateSongQualityScore(song: Song): Long {
        var score = 0L
        val file = File(song.path)
        val ext = file.extension.lowercase()
        val fileSize = file.length().takeIf { it > 0L } ?: song.size

        when (ext) {
            "flac", "alac", "wav" -> score += 10_000_000L
            "m4a", "aac" -> score += 5_000_000L
            "mp3" -> score += 2_000_000L
            else -> score += 1_000_000L
        }

        score += (fileSize / 1024L)
        if (fileSize <= 0L) score -= 1_000_000L

        if (!song.album.equals("<unknown>", ignoreCase = true) && song.album.isNotBlank()) score += 100_000L
        if (!song.artist.equals("<unknown>", ignoreCase = true) && song.artist.isNotBlank()) score += 100_000L
        if (!song.albumArtist.equals("<unknown>", ignoreCase = true) && song.albumArtist.isNotBlank()) score += 50_000L
        if (!song.year.isNullOrBlank() && song.year != "0") score += 25_000L
        if (!song.genre.equals("<unknown>", ignoreCase = true) && song.genre.isNotBlank()) score += 25_000L

        return score
    }

    @SuppressLint("SetTextI18n")
    private fun performScan() {
        if (view == null || !isAdded) return
        activeScanJob?.cancel()
        activeScanJob = null
        val allSongs = viewModel.songsLibrary.value
        if (allSongs.isEmpty()) {
            duplicateGroups = emptyList()
            duplicateSizes = emptyMap()
            btnCleanDuplicates.isEnabled = false
            tvDuplicateStatus.text = getString(R.string.janitor_no_songs)
            tvAutoFixStatus.text = getString(R.string.janitor_no_songs)
            return
        }

        val appContext = context?.applicationContext ?: return
        tvAutoFixStatus.text = getString(R.string.janitor_checking_health)
        tvDuplicateStatus.text = getString(R.string.janitor_checking_health)
        btnCleanDuplicates.isEnabled = false

        activeScanJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.Default) {
            val scopedLibrary = scopedSongs(allSongs)
            // A previous install's processed record survives data clears —
            // treat it as "the initial scan already happened".
            val initialScanDone = withContext(Dispatchers.IO) {
                com.music.myusiq.utils.MyusiqPrefs
                    .isJanitorInitialScanDone(appContext) ||
                    com.music.myusiq.utils.JanitorProcessedCache.hasRecords(appContext)
            }

            // Duplicate cleanup is part of the same pass, so it follows the
            // same folder scope; it used to inspect and delete unscoped tracks.
            // Quality scoring and size lookups touch the disk, so they run on IO.
            val (groups, fileSizes) = withContext(Dispatchers.IO) {
                val found = com.music.myusiq.ui.janitor.JanitorDuplicates.findGroups(scopedLibrary) {
                    calculateSongQualityScore(it)
                }
                // Cache duplicate file sizes once for the cleanup preview dialog
                // instead of calling File.length() on the main thread per row.
                val sizes = found.flatten()
                    .distinctBy { it.id }
                    .associate { it.id to File(it.path).length() }
                found to sizes
            }

            val missingArt = withContext(Dispatchers.IO) {
                scopedLibrary
                    .distinctBy { PlatformUtils.normalizePath(it.path) }
                    .filter { song ->
                        if (com.music.myusiq.utils.JanitorProcessedCache.isProcessed(appContext, song)) {
                            return@filter false
                        }
                        val artFile = ArtworkUtils.getArtworkFile(appContext, song.id, song.path, song.album, song.albumArtist)
                        artFile == null || !artFile.exists() || artFile.length() == 0L
                    }
            }

            val toRepair = scopedLibrary.filter { song ->
                isMessyOrUnknownTrack(song) &&
                    !com.music.myusiq.utils.JanitorProcessedCache.isProcessed(appContext, song)
            }

            val consolidatedCandidates = if (!initialScanDone) {
                scopedLibrary
            } else {
                (missingArt + toRepair).distinctBy { it.id }
            }

            withContext(Dispatchers.Main) {
                if (view == null || !isAdded) return@withContext

                duplicateGroups = groups
                duplicateSizes = fileSizes

                val totalDuplicates = groups.sumOf { it.size - 1 }
                tvDuplicateStatus.text = if (totalDuplicates > 0) getString(R.string.janitor_duplicates_found, totalDuplicates) else getString(R.string.janitor_no_duplicates)
                // "Find duplicates" stays on the page: the user asks for the
                // groups, the page does not decide for them.
                btnCleanDuplicates.isVisible = true
                btnCleanDuplicates.isEnabled = true

                updateScopeStatus()

                val statusMessage = when {
                    !initialScanDone ->
                        getString(R.string.janitor_first_scan, scopedLibrary.size)
                    // Genuinely clean — say so instead of re-using the
                    // "first-time scan" teaser, which promised work that
                    // tapping could not deliver.
                    consolidatedCandidates.isEmpty() ->
                        getString(R.string.janitor_clean_hint)
                    toRepair.isNotEmpty() && missingArt.isNotEmpty() ->
                        getString(R.string.janitor_messy_and_art, toRepair.size, missingArt.size)
                    toRepair.isNotEmpty() ->
                        getString(R.string.janitor_messy_only, toRepair.size)
                    missingArt.isNotEmpty() ->
                        getString(R.string.janitor_art_only, missingArt.size)
                    else ->
                        getString(R.string.janitor_clean_hint)
                }
                tvAutoFixStatus.text = statusMessage
                btnAutoFixAll.isVisible = consolidatedCandidates.isNotEmpty()
                btnAutoFixAll.isEnabled = !viewModel.isJanitorScanning.value
                btnRescanAllTracks.isVisible = allSongs.isNotEmpty()
                updateUndoCardVisibility()
            }
        }
    }

    private fun updateUndoCardVisibility() {
        val ctx = context ?: return
        cardUndoFix.isVisible = MetadataBackupUtils.hasPreEditSnapshots(ctx)
    }

    private fun performRevertMetadataFix() {
        if (view == null || !isAdded) return
        val dialogContext = context ?: return
        val appContext = dialogContext.applicationContext
        MaterialAlertDialogBuilder(dialogContext)
            .setTitle(R.string.janitor_revert_title)
            .setMessage(R.string.janitor_revert_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.janitor_revert_action) { _, _ ->
                Toast.makeText(appContext, R.string.janitor_reverting, Toast.LENGTH_SHORT).show()
                viewModel.revertLastMetadataFix(appContext) revert@{ count ->
                    Toast.makeText(
                        appContext,
                        appContext.getString(R.string.janitor_reverted, count),
                        Toast.LENGTH_LONG,
                    ).show()
                    if (view == null || !isAdded) return@revert
                    updateUndoCardVisibility()
                    performScan()
                }
            }
            .show()
    }

    /**
     * Shows the duplicate groups before anything is removed: one heading per
     * group, the file that will be kept first, then its copies. The user can
     * see the list and cancel, and only then is a copy removed.
     */
    private fun showCleanDuplicatesDialog() {
        if (view == null || !isAdded) return
        val totalToDelete = duplicateGroups.sumOf { it.size - 1 }
        if (duplicateGroups.isEmpty() || totalToDelete == 0) {
            Toast.makeText(requireContext(), R.string.janitor_duplicates_none_short, Toast.LENGTH_SHORT).show()
            return
        }

        val groupsText = duplicateGroups.take(8).mapIndexed { index, group ->
            val header = getString(R.string.janitor_duplicate_group, index + 1, group.first().title)
            val files = group.take(4).mapIndexed { fileIndex, song ->
                val ext = File(song.path).extension.uppercase().ifBlank { getString(R.string.janitor_unknown_format) }
                val sizeBytes = duplicateSizes[song.id] ?: song.size
                val sizeText = android.text.format.Formatter.formatFileSize(requireContext(), sizeBytes)
                val line = getString(R.string.janitor_duplicate_file, song.title, ext, sizeText)
                if (fileIndex == 0) "• $line (${getString(R.string.janitor_duplicate_keep)})" else "• $line"
            }.joinToString("\n")
            "$header\n$files"
        }.joinToString("\n\n")

        val hidden = duplicateGroups.size - 8
        val body = if (hidden > 0) groupsText + "\n" + getString(R.string.janitor_more_duplicates, hidden) else groupsText

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.janitor_duplicates_title)
            .setMessage(getString(R.string.janitor_duplicates_message, totalToDelete, body))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.janitor_cleanup_action) { _, _ -> deleteDuplicates() }
            .show()
    }

    private fun deleteDuplicates() {
        if (view == null || !isAdded) return
        val songsToDelete = duplicateGroups.flatMap { it.drop(1) }
        if (songsToDelete.isEmpty()) return
        val appContext = requireContext().applicationContext

        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    val uris = songsToDelete.map {
                        ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it.id)
                    }.distinct()
                    val intent = MediaStore.createDeleteRequest(appContext.contentResolver, uris)
                    withContext(Dispatchers.Main) {
                        if (view == null || !isAdded) return@withContext
                        // Mood profiles are dropped in processTrackDeletion()
                        // only after the user confirms the system delete dialog.
                        // Cancelling leaves the mood data intact (R23).
                        viewModel.requestDelete(intent, songsToDelete)
                    }
                    return@launch
                } catch (e: Exception) {
                    com.music.myusiq.utils.AppLog.e("LibraryJanitorFragment", "Failed to create delete request for duplicates", e)
                }
            }
            val result = deleteDuplicateFiles(appContext, songsToDelete)
            withContext(Dispatchers.Main) {
                if (view == null || !isAdded) return@withContext
                if (result.deletedIds.isNotEmpty()) {
                    viewModel.invalidateMoodProfilesFor(result.deletedIds)
                }
                val message = if (result.failedNames.isEmpty()) {
                    appContext.getString(R.string.janitor_deleted_files, result.deletedIds.size)
                } else {
                    appContext.getString(
                        R.string.janitor_deleted_files_failed,
                        result.deletedIds.size,
                        result.failedNames.size,
                        result.failedNames.joinToString(", "),
                    )
                }
                Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
                viewModel.forceScanMediaLibrary()
            }
        }
    }

    private data class DuplicateDeleteResult(
        val deletedIds: List<Long>,
        val failedNames: List<String>,
    )

    /**
     * Deletes duplicate files on Android 8-10 (or as a fallback when the
     * system consent flow is not available) and reports every file that stayed.
     * Old builds only showed a count, so a blocked delete looked like success.
     */
    private fun deleteDuplicateFiles(
        appContext: android.content.Context,
        songsToDelete: List<com.music.myusiq.domain.models.Song>,
    ): DuplicateDeleteResult {
        val deletedIds = mutableListOf<Long>()
        val failedNames = mutableListOf<String>()
        val resolver = appContext.contentResolver
        songsToDelete.forEach { song ->
            var deleted = false
            try {
                deleted = File(song.path).delete()
            } catch (_: Exception) {}
            if (!deleted) {
                try {
                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id)
                    deleted = resolver.delete(uri, null, null) > 0
                } catch (_: Exception) {}
            }
            if (!deleted && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                try {
                    val selection = "${MediaStore.Audio.Media.DATA} = ?"
                    deleted = resolver.delete(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        selection,
                        arrayOf(song.path),
                    ) > 0
                } catch (_: Exception) {}
            }
            if (deleted) deletedIds.add(song.id) else failedNames.add(File(song.path).name)
        }
        return DuplicateDeleteResult(deletedIds, failedNames)
    }
}
