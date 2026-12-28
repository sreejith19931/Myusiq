package com.music.myusiq.ui.components

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.music.myusiq.R
import com.music.myusiq.domain.models.JanitorUpdateItem
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.usecase.JanitorDryRun
import com.music.myusiq.domain.usecase.MetadataEditMerger
import com.music.myusiq.domain.usecase.MetadataFixPlanner
import com.music.myusiq.domain.usecase.MetadataSource
import com.music.myusiq.domain.usecase.RemotePreviewWaveformLoader
import com.music.myusiq.domain.usecase.WaveformMatch
import com.music.myusiq.domain.usecase.WaveformVerdict
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.ArtworkUtils
import com.music.myusiq.utils.GenreNormalizer
import com.music.myusiq.utils.YearParser
import com.music.myusiq.utils.CloudMetadata
import com.music.myusiq.utils.OfflineGate
import com.music.myusiq.utils.applyAppTypographyToChildren
import com.music.myusiq.utils.CloudMetadataResolver
import com.music.myusiq.utils.YouTubeTitleCleaner
import com.music.myusiq.utils.findActivity
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** One row of a bulk online search; captured before IO so the sheet can detach safely. */
private data class BulkSearchTarget(
    val songId: String,
    val song: Song,
    val query: String,
    val cleanTitle: String,
    val cleanArtist: String,
)

/** A bulk-search result, flagged with whether its preview audio was verified. */
private data class BulkSearchHit(
    val meta: CloudMetadata,
    val artUri: android.net.Uri?,
    val waveformVerified: Boolean,
)

class JanitorReviewBottomSheet : ThemedBottomSheetDialogFragment() {

    private val viewModel: PlaybackViewModel by activityViewModels()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.dialog_janitor_review, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val tvTitle = view.findViewById<TextView>(R.id.tvJanitorDialogTitle)
        val tvSub = view.findViewById<TextView>(R.id.tvJanitorDialogSub)
        val layoutProgress = view.findViewById<View>(R.id.layoutJanitorProgress)
        val tvProgressMsg = view.findViewById<TextView>(R.id.tvJanitorProgressMessage)
        val pulseLoadingView = view.findViewById<PulseLoadingView>(R.id.pulseLoadingView)
        val animatedLoadingBars = view.findViewById<AnimatedLoadingBars>(R.id.animatedLoadingBars)
        val writingLoadingView = view.findViewById<WritingLoadingView>(R.id.writingLoadingView)
        val progressJanitorCircular = view.findViewById<com.google.android.material.progressindicator.CircularProgressIndicator>(R.id.progressJanitorCircular)
        val progressJanitor = view.findViewById<com.google.android.material.progressindicator.LinearProgressIndicator>(R.id.progressJanitor)
        val layoutSelectAll = view.findViewById<View>(R.id.layoutSelectAllContainer)
        val frameContainer = view.findViewById<View>(R.id.frameReviewContainer)
        val btnBulkSearch = view.findViewById<MaterialButton>(R.id.btnBulkSearchOnline)
        val cbSelectAll = view.findViewById<MaterialCheckBox>(R.id.cbSelectAll)
        val rvReview = view.findViewById<RecyclerView>(R.id.rvJanitorReview)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancelReview)
        val btnApply = view.findViewById<MaterialButton>(R.id.btnApplySelected)
        val tvOfflineBadge = view.findViewById<TextView>(R.id.tvJanitorOfflineBadge)
        val btnRetryFailed = view.findViewById<MaterialButton>(R.id.btnRetryOnlineFailed)

        fun showShapeLoading(type: JanitorLoadingType, message: String) {
            layoutProgress.isVisible = true
            pulseLoadingView?.isVisible = type == JanitorLoadingType.PULSE
            animatedLoadingBars?.isVisible = type == JanitorLoadingType.BARS
            writingLoadingView?.isVisible = type == JanitorLoadingType.WRITING
            progressJanitorCircular?.isVisible = type == JanitorLoadingType.CIRCULAR
            progressJanitor?.isVisible = false
            tvProgressMsg?.text = message
        }

        fun showLinearLoading(current: Int, total: Int, message: String) {
            layoutProgress.isVisible = true
            pulseLoadingView?.isVisible = false
            animatedLoadingBars?.isVisible = false
            writingLoadingView?.isVisible = false
            progressJanitorCircular?.isVisible = false
            progressJanitor?.isVisible = true
            progressJanitor?.max = total
            progressJanitor?.progress = current
            tvProgressMsg?.text = message
        }

        tvTitle.text = getString(R.string.janitor_sheet_scanning_title)
        tvSub.text = getString(R.string.janitor_sheet_scanning_sub)
        showShapeLoading(JanitorLoadingType.PULSE, getString(R.string.i18n_janitor_preparing_library_scan))

        layoutSelectAll.isVisible = false
        frameContainer.isVisible = false
        btnBulkSearch.isVisible = false
        btnApply.isVisible = false
        btnCancel.isVisible = true
        btnCancel.text = getString(R.string.cancel)

        tvOfflineBadge.isVisible = !OfflineGate.networkAllowed()
        btnRetryFailed.isVisible = false

        var candidateItems: List<JanitorUpdateItem> = emptyList()
        var reviewAdapter: JanitorReviewAdapter? = null
        var refreshFilteredList: (() -> Unit)? = null
        var onlineSearchJob: Job? = null
        var onlineSearchGeneration = 0

        // Persists "this track was reviewed" to the app record: rows whose
        // write actually reached disk use the real post-write path/metadata and
        // file stats; everything else uses the current metadata on file.
        fun markAllReviewed() {
            if (candidateItems.isEmpty()) return
            val appCtx = requireContext().applicationContext
            val itemsSnapshot = candidateItems.toList()
            val fixedEdits = viewModel.bulkFixedEdits.value
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val fingerprints = itemsSnapshot.map { item ->
                        val applied = if (item.isSelected) fixedEdits[item.song.id] else null
                        if (applied != null) {
                            com.music.myusiq.utils.JanitorProcessedCache.fingerprintOfFile(
                                applied.path.ifBlank { item.song.path },
                                applied.title,
                                applied.artist,
                                applied.album,
                                applied.year,
                                applied.genre,
                            )
                        } else {
                            com.music.myusiq.utils.JanitorProcessedCache.fingerprint(item.song)
                        }
                    }
                    com.music.myusiq.utils.JanitorProcessedCache.markProcessedFingerprints(appCtx, fingerprints)
                } catch (_: Exception) {}
            }
        }

        fun updateApplyButtonText() {
            val selectedCount = candidateItems.count { it.isSelected }
            btnApply.text = getString(R.string.janitor_apply_selected_count, selectedCount)
            btnApply.isEnabled = selectedCount > 0
        }

        fun syncSelectAllCheckbox(cb: MaterialCheckBox) {
            cb.setOnCheckedChangeListener(null)
            cb.isChecked = candidateItems.all { it.isSelected }
            cb.setOnCheckedChangeListener { _, isChecked ->
                candidateItems.forEach { it.isSelected = isChecked }
                reviewAdapter?.notifyItemRangeChanged(0, reviewAdapter?.itemCount ?: 0)
                updateApplyButtonText()
            }
        }

        btnCancel.setOnClickListener {
            // Stop at once and keep what is already fixed. A cancelled review
            // must not fingerprint the rows the user never decided on, and it
            // must not record them as dismissed: both hid those proposals for
            // good. Split is left as it was, so nothing is half-written.
            viewModel.cancelJanitorScan()
            viewModel.cancelBulkUpdate()
            viewModel.clearJanitorScanState()
            android.widget.Toast.makeText(
                requireContext(),
                R.string.janitor_scan_stopped,
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            dismiss()
        }

        fun startApply() {
            val selectedEdits = candidateItems.filter { it.isSelected }.map { it.proposedEdit }
            if (selectedEdits.isEmpty()) {
                dismiss()
                return
            }
            tvTitle.text = getString(R.string.janitor_sheet_applying_title)
            tvSub.text = getString(R.string.janitor_sheet_applying_sub)
            showShapeLoading(JanitorLoadingType.WRITING, getString(R.string.i18n_janitor_preparing_updates))

            layoutSelectAll.isVisible = false
            frameContainer.isVisible = false
            btnBulkSearch.isVisible = false
            btnApply.isVisible = false
            btnCancel.isEnabled = true
            btnCancel.text = getString(R.string.stop)

            var isCancelledByUser = false

            btnCancel.setOnClickListener {
                isCancelledByUser = true
                viewModel.cancelBulkUpdate()
                viewModel.clearPendingWriteIntent()
                Toast.makeText(requireContext(), R.string.i18n_janitor_stopped_partial, Toast.LENGTH_LONG).show()
                viewModel.clearJanitorScanState()
                dismiss()
            }

            viewModel.requestBulkMetadataUpdate(requireContext(), selectedEdits)

            val progressJob = viewLifecycleOwner.lifecycleScope.launch {
                viewModel.bulkUpdateProgress.collectLatest { (current, total) ->
                    if (total > 0 && current <= total && !isCancelledByUser) {
                        val title = viewModel.bulkUpdateCurrentTitle.value
                        if (current == 0) {
                            showShapeLoading(JanitorLoadingType.WRITING, getString(R.string.i18n_janitor_requesting_write_permissions))
                        } else {
                            showLinearLoading(current, total, getString(R.string.i18n_janitor_updating_progress, current, total, title))
                        }
                    }
                }
            }

            val permissionJob = viewLifecycleOwner.lifecycleScope.launch {
                viewModel.pendingWriteIntent.collectLatest { intent ->
                    if (intent != null && !isCancelledByUser) {
                        tvTitle.text = getString(R.string.janitor_sheet_permission_title)
                        tvSub.text = getString(R.string.janitor_sheet_permission_sub)
                        showShapeLoading(JanitorLoadingType.WRITING, getString(R.string.i18n_janitor_awaiting_write_permission))
                    } else if (!isCancelledByUser && viewModel.isBulkUpdating.value) {
                        tvTitle.text = getString(R.string.janitor_sheet_applying_title)
                        tvSub.text = getString(R.string.janitor_sheet_applying_sub)
                    }
                }
            }

            viewLifecycleOwner.lifecycleScope.launch {
                // A finished run is marked by a report plus no pending write
                // intent. Waiting on both avoids missing a very fast finish and
                // hangs when the write prompt is declined.
                val finished = withTimeoutOrNull(15.minutes) {
                    while (!isCancelledByUser) {
                        val report = viewModel.bulkFixReport.value
                        val idle = !viewModel.isBulkUpdating.value && viewModel.pendingWriteIntent.value == null
                        if (report != null && idle) return@withTimeoutOrNull true
                        delay(50.milliseconds)
                    }
                    false
                }
                progressJob.cancel()
                permissionJob.cancel()

                if (isCancelledByUser) {
                    viewModel.clearJanitorScanState()
                    dismiss()
                    return@launch
                }
                if (finished != true) {
                    // Timed out waiting for the run: stop it and leave the rows
                    // unreviewed so nothing gets hidden by mistake.
                    isCancelledByUser = true
                    viewModel.cancelBulkUpdate()
                    viewModel.clearPendingWriteIntent()
                    tvTitle.text = getString(R.string.janitor_sheet_applied_title)
                    tvSub.text = getString(R.string.i18n_janitor_stopped_partial)
                    layoutProgress.isVisible = false
                    btnCancel.isEnabled = true
                    btnCancel.text = getString(R.string.done)
                    btnCancel.setOnClickListener {
                        viewModel.clearJanitorScanState()
                        dismiss()
                    }
                    return@launch
                }
                markAllReviewed()
                // The rows were applied or reviewed: stale cached proposals
                // must not reopen later.
                viewModel.persistJanitorResults(emptyList())
                val report = viewModel.bulkFixReport.value
                tvTitle.text = getString(R.string.janitor_sheet_applied_title)
                tvSub.text = if (report != null) {
                    getString(
                        if (report.stopped) R.string.janitor_fix_stopped else R.string.janitor_fix_report,
                        report.fixed,
                        report.skipped,
                        report.failed,
                    )
                } else {
                    getString(R.string.janitor_sheet_applied_sub, selectedEdits.size)
                }
                layoutProgress.isVisible = false
                btnCancel.text = getString(R.string.done)
                btnCancel.setOnClickListener {
                    viewModel.clearJanitorScanState()
                    dismiss()
                }
            }
        }

        btnApply.setOnClickListener {
            val selectedCount = candidateItems.count { it.isSelected }
            if (selectedCount == 0) return@setOnClickListener
            // Dry run: list what the fix will change and write nothing until
            // the user confirms.
            val plan = JanitorDryRun.summarize(candidateItems)
            val shownTracks = if (plan.tracks == 0) selectedCount else plan.tracks
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.janitor_dry_run_title)
                .setMessage(
                    getString(
                        R.string.janitor_dry_run_summary,
                        shownTracks, plan.titles, plan.artists, plan.albums,
                        plan.years, plan.genres, plan.covers,
                    ),
                )
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.janitor_dry_run_apply) { _, _ -> startApply() }
                .show()
        }

        var failedOnlineItems: List<JanitorUpdateItem> = emptyList()
        fun updateRetryButton() {
            btnRetryFailed.isVisible = failedOnlineItems.isNotEmpty() && OfflineGate.networkAllowed()
        }

        fun runOnlineSearch(itemsToSearch: List<JanitorUpdateItem>) {
            if (itemsToSearch.isEmpty()) return
            if (!OfflineGate.networkAllowed()) {
                failedOnlineItems = itemsToSearch
                updateRetryButton()
                Toast.makeText(requireContext(), R.string.janitor_offline_badge, Toast.LENGTH_SHORT).show()
                return
            }
            // Capture ids and context before IO: the sheet may be detached or
            // rows dismissed while the search runs, and results are applied to
            // the current rows by id on the main thread.
            val ctx = requireContext().applicationContext
            val targets = itemsToSearch.map { item ->
                val split = YouTubeTitleCleaner.cleanAndSplit(item.song.title)
                val cleanTitle = split.second.ifBlank {
                    YouTubeTitleCleaner.cleanTitle(item.song.title)
                }.ifBlank { File(item.song.path).nameWithoutExtension }
                val cleanArtist = if (!YouTubeTitleCleaner.isGenericArtistName(item.song.artist)) {
                    YouTubeTitleCleaner.cleanArtist(item.song.artist)
                } else if (split.first != "Unknown Artist" &&
                    !YouTubeTitleCleaner.isGenericArtistName(split.first)
                ) {
                    split.first
                } else ""
                val cleanAlbum = YouTubeTitleCleaner.cleanAlbum(item.song.album)
                    .takeIf { !YouTubeTitleCleaner.isGenericAlbumName(it) }.orEmpty()
                val baseQuery = "${item.proposedEdit.artist} ${item.proposedEdit.title}".trim()
                    .ifBlank { File(item.song.path).nameWithoutExtension }
                // An audio-mismatch row's title/artist are the wrong tags the
                // scan already distrusted; search by its album context instead.
                val query = if (item.audioMismatch && cleanAlbum.isNotBlank()) cleanAlbum else baseQuery
                BulkSearchTarget(
                    songId = item.songId,
                    song = item.song,
                    query = query,
                    cleanTitle = cleanTitle,
                    cleanArtist = cleanArtist,
                )
            }
            val generation = ++onlineSearchGeneration
            onlineSearchJob?.cancel()
            btnBulkSearch.isEnabled = false
            btnRetryFailed.isEnabled = false
            btnBulkSearch.text = getString(R.string.janitor_sheet_searching)
            showShapeLoading(JanitorLoadingType.BARS, getString(R.string.i18n_janitor_searching_online))
            onlineSearchJob = viewLifecycleOwner.lifecycleScope.launch {
                val (found, failedIds) = withContext(Dispatchers.IO) {
                    val foundMap = mutableMapOf<String, BulkSearchHit>()
                    val failedSet = mutableSetOf<String>()
                    val matcher = com.music.myusiq.domain.usecase.MatchSearchUseCase()
                    for (target in targets) {
                        val songId = target.songId
                        val song = target.song
                        try {
                            // resolveWaveform reuses its decoded-waveform cache,
                            // so repeated scans/searches do not re-decode the file.
                            val waveform = com.music.myusiq.domain.usecase.AudioFingerprintingUseCase()
                                .resolveWaveform(song, ctx)
                            // Same audio-identity process as the scan: keyword
                            // results plus album/artist catalog recall, verified
                            // with spectral chroma against the local file.
                            val results = matcher.searchByIdentity(
                                ctx,
                                song,
                                target.query,
                                waveform,
                            )
                            if (results.isEmpty()) {
                                failedSet.add(songId)
                                continue
                            }
                            val top = results.first()
                            if (top.foundTitle.isNullOrBlank()) {
                                failedSet.add(songId)
                                continue
                            }
                            // An unverified keyword hit still needs a matching
                            // length; audio-verified hits already passed the
                            // tighter identity duration gate.
                            val candidateMs = top.durationMs
                            if (!top.audioVerified && song.duration > 0 &&
                                candidateMs != null && candidateMs > 0L &&
                                !com.music.myusiq.domain.usecase.MatchSearchUseCase.durationMatches(
                                    song.duration.toLong(), candidateMs
                                )
                            ) {
                                failedSet.add(songId)
                                continue
                            }
                            // A bulk hit is only auto-selected when chroma
                            // positively confirms the recording; keyword-only
                            // matches stay visible but unchecked for review.
                            val waveformVerified = top.audioVerified
                            val uri = top.artworkUrl?.let { viewModel.downloadImageToCache(ctx, it) }
                            foundMap[songId] = BulkSearchHit(top, uri, waveformVerified)
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            failedSet.add(songId)
                        }
                    }
                    foundMap to failedSet
                }
                withContext(Dispatchers.Main) {
                    if (generation != onlineSearchGeneration) return@withContext
                    if (!isAdded || view == null) return@withContext
                    var foundCount = 0
                    val failed = mutableListOf<JanitorUpdateItem>()
                    val targetIds = targets.map { it.songId }.toSet()
                    for (item in candidateItems) {
                        if (item.songId !in targetIds) continue
                        val hit = found[item.songId]
                        if (hit == null) {
                            if (item.songId in failedIds) failed.add(item)
                            continue
                        }
                        val updated = MetadataEditMerger.applyOnline(item.proposedEdit, hit.meta, hit.artUri)
                        item.proposedEdit = updated
                        item.fixPlan = MetadataFixPlanner.planForEdit(item.song, updated, item.hasArtwork)
                        item.genreGuessed = item.fixPlan?.genre?.source == MetadataSource.ONLINE
                        // Keep the mismatch badge until audio actually confirms
                        // the replacement; clear it only on a verified hit.
                        item.audioMismatch = item.audioMismatch && !hit.waveformVerified
                        item.audioIdentified = false
                        if (hit.waveformVerified) {
                            item.isSelected = true
                        } else {
                            item.isSelected = false
                        }
                        foundCount++
                    }
                    failedOnlineItems = failed
                    layoutProgress.isVisible = false
                    btnBulkSearch.isEnabled = true
                    btnBulkSearch.text = getString(R.string.janitor_search_all_online)
                    refreshFilteredList?.invoke()
                        ?: reviewAdapter?.notifyItemRangeChanged(0, reviewAdapter?.itemCount ?: 0)
                    updateApplyButtonText()
                    updateRetryButton()
                    btnRetryFailed.isEnabled = true
                    viewModel.persistJanitorResults(candidateItems)
                    Toast.makeText(ctx, getString(R.string.i18n_janitor_found_online_matches, foundCount), Toast.LENGTH_SHORT).show()
                }
            }
        }

        btnBulkSearch.setOnClickListener {
            val unmatched = candidateItems.filter { it.proposedEdit.matchConfidence == 0 || it.proposedEdit.artworkUri == null }
            if (unmatched.isEmpty()) {
                Toast.makeText(requireContext(), R.string.i18n_janitor_all_assigned, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            runOnlineSearch(unmatched)
        }

        btnRetryFailed.setOnClickListener { runOnlineSearch(failedOnlineItems) }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.janitorScanState.collectLatest { state ->
                    when (state) {
                        is com.music.myusiq.domain.usecase.ScanState.Progress -> {
                            showLinearLoading(state.percentage, 100, state.message)
                        }
                        is com.music.myusiq.domain.usecase.ScanState.ScanCompleted -> {
                            candidateItems = state.results

                            if (candidateItems.isNotEmpty()) {
                                tvTitle.text = getString(R.string.janitor_review_title)
                                val matchedCount = candidateItems.count { it.proposedEdit.matchConfidence > 0 }
                                val unmatchedCount = candidateItems.size - matchedCount
                                tvSub.text = when {
                                    matchedCount > 0 && unmatchedCount > 0 -> getString(R.string.janitor_found_mixed, matchedCount, unmatchedCount)
                                    matchedCount > 0 -> getString(R.string.janitor_found_auto, matchedCount)
                                    else -> getString(R.string.janitor_found_needing_fix, candidateItems.size)
                                }

                                layoutProgress.isVisible = false
                                view.findViewById<View>(R.id.scrollFilterChips).isVisible = true
                                layoutSelectAll.isVisible = true
                                frameContainer.isVisible = true
                                btnBulkSearch.isVisible = OfflineGate.networkAllowed()
                                btnApply.isVisible = true
                                failedOnlineItems = emptyList()
                                updateRetryButton()

                                val chipGroupFilter = view.findViewById<com.google.android.material.chip.ChipGroup>(R.id.chipGroupJanitorFilter)
                                chipGroupFilter.applyAppTypographyToChildren()
                                val tvNoMatches = view.findViewById<TextView>(R.id.tvNoMatches)

                                if (reviewAdapter == null) {
                                    val appCtx = requireContext().applicationContext
                                    reviewAdapter = JanitorReviewAdapter(
                                        items = emptyList(),
                                        onItemSelectionChanged = { updateApplyButtonText() },
                                        onItemDismissed = { dismissed ->
                                            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                                                try {
                                                    com.music.myusiq.utils.JanitorResultsCache.recordDismissed(
                                                        appCtx, listOf(dismissed)
                                                    )
                                                } catch (_: Exception) {}
                                            }
                                            candidateItems = candidateItems.filterNot { it.songId == dismissed.songId }
                                            viewModel.persistJanitorResults(candidateItems)
                                            if (candidateItems.isEmpty()) {
                                                tvTitle.text = getString(R.string.janitor_sheet_no_updates_title)
                                                tvSub.text = getString(R.string.janitor_sheet_no_updates_sub)
                                                view.findViewById<View>(R.id.scrollFilterChips).isVisible = false
                                                layoutSelectAll.isVisible = false
                                                frameContainer.isVisible = false
                                                btnBulkSearch.isVisible = false
                                                btnApply.isVisible = false
                                                layoutProgress.isVisible = false
                                                updateApplyButtonText()
                                            } else {
                                                refreshFilteredList?.invoke()
                                            }
                                        },
                                        onItemChanged = {
                                            viewModel.persistJanitorResults(candidateItems)
                                            refreshFilteredList?.invoke()
                                        },
                                    )
                                    rvReview.layoutManager = LinearLayoutManager(requireContext())
                                    rvReview.adapter = reviewAdapter
                                }

                                fun updateFilteredList() {
                                    val filtered = when (chipGroupFilter.checkedChipId) {
                                        // A real flag from the scan (or the cache):
                                        // currentArtworkUri is null on every row.
                                        R.id.chipFilterMissingArt -> candidateItems.filter { !it.hasArtwork }
                                        R.id.chipFilterUnknownArtist -> candidateItems.filter { it.song.artist.isBlank() || it.song.artist.equals("<unknown>", true) || it.song.artist.equals("unknown artist", true) }
                                        R.id.chipFilterMessy -> candidateItems.filter {
                                            com.music.myusiq.domain.usecase.JanitorTrackPolicy.isMessyOrUnknownTrack(it.song)
                                        }
                                        else -> candidateItems
                                    }
                                    reviewAdapter?.submit(filtered)
                                    tvNoMatches.text = if (chipGroupFilter.checkedChipId == R.id.chipFilterMissingArt ||
                                        chipGroupFilter.checkedChipId == R.id.chipFilterUnknownArtist ||
                                        chipGroupFilter.checkedChipId == R.id.chipFilterMessy) {
                                        getString(R.string.janitor_no_tracks_match_filter)
                                    } else {
                                        getString(R.string.janitor_no_updates)
                                    }
                                    tvNoMatches.isVisible = filtered.isEmpty()
                                    updateApplyButtonText()
                                    syncSelectAllCheckbox(cbSelectAll)
                                }

                                refreshFilteredList = { updateFilteredList() }

                                chipGroupFilter.setOnCheckedStateChangeListener { _, _ ->
                                    updateFilteredList()
                                }

                                updateFilteredList()

                                syncSelectAllCheckbox(cbSelectAll)
                            } else {
                                tvTitle.text = getString(R.string.janitor_sheet_no_updates_title)
                                tvSub.text = getString(R.string.janitor_sheet_no_updates_sub)
                                layoutProgress.isVisible = false
                            }
                        }
                        null -> {}
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val dialog = dialog as? BottomSheetDialog
        dialog?.behavior?.state = BottomSheetBehavior.STATE_EXPANDED
        dialog?.behavior?.skipCollapsed = true
        val sheet = dialog?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        sheet?.layoutParams?.height = ViewGroup.LayoutParams.MATCH_PARENT
    }

    override fun onDismiss(dialog: android.content.DialogInterface) {
        super.onDismiss(dialog)
        try {
            // The Janitor page refreshes its counts and undo card when the
            // review closes, even if nothing was written (e.g. declined).
            parentFragmentManager.setFragmentResult(RESULT_REFRESH, Bundle.EMPTY)
        } catch (_: Exception) {}
    }

    private enum class JanitorLoadingType { PULSE, BARS, WRITING, CIRCULAR }

    companion object {
        const val TAG = "JanitorReviewBottomSheet"
        const val RESULT_REFRESH = "janitor_review_closed"
        fun newInstance() = JanitorReviewBottomSheet()
    }
}

class JanitorReviewAdapter(
    items: List<JanitorUpdateItem>,
    private val onItemSelectionChanged: () -> Unit,
    private val onItemDismissed: (JanitorUpdateItem) -> Unit = {},
    private val onItemChanged: (JanitorUpdateItem) -> Unit = {},
) : RecyclerView.Adapter<JanitorReviewAdapter.ViewHolder>() {

    private var items: List<JanitorUpdateItem> = items

    /** Dialog currently shown by this adapter (edit / manual search). */
    private var activeDialog: AlertDialog? = null
    private var manualSearchJob: Job? = null

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        // The sheet was dismissed or its view destroyed: close any dialog the
        // adapter opened so it cannot leak a window or update dead views.
        try {
            manualSearchJob?.cancel()
            manualSearchJob = null
            activeDialog?.dismiss()
        } catch (_: Exception) {
        }
        activeDialog = null
    }

    /** Swap the backing list with animated add/remove diffs (filter chip changes). */
    fun submit(newItems: List<JanitorUpdateItem>) {
        val old = items
        items = newItems
        DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = old.size
            override fun getNewListSize() = newItems.size
            override fun areItemsTheSame(oldPos: Int, newPos: Int) = old[oldPos].songId == newItems[newPos].songId
            // Items are shared mutable objects; identical references mean the visible
            // row content is unchanged, so no rebind is needed.
            override fun areContentsTheSame(oldPos: Int, newPos: Int) = old[oldPos] === newItems[newPos]
        }).dispatchUpdatesTo(this)
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val cbSelectTrack: MaterialCheckBox = view.findViewById(R.id.cbSelectTrack)
        val tvTrackPath: TextView = view.findViewById(R.id.tvTrackPath)
        val btnSearchOnlineTrack: android.widget.ImageButton? = view.findViewById(R.id.btnSearchOnlineTrack)
        val btnEditProposed: android.widget.ImageButton = view.findViewById(R.id.btnEditProposed)
        val btnDismissTrack: android.widget.ImageButton? = view.findViewById(R.id.btnDismissTrack)
        val ivCurrentArt: ImageView = view.findViewById(R.id.ivCurrentArt)
        val tvCurrentTitle: TextView = view.findViewById(R.id.tvCurrentTitle)
        val tvCurrentArtist: TextView = view.findViewById(R.id.tvCurrentArtist)
        val tvCurrentAlbum: TextView = view.findViewById(R.id.tvCurrentAlbum)
        val tvCurrentYearGenre: TextView = view.findViewById(R.id.tvCurrentYearGenre)
        val layoutFoundSection: View? = view.findViewById(R.id.layoutFoundSection)
        val ivFoundArt: ImageView = view.findViewById(R.id.ivFoundArt)
        val tvFoundTitle: TextView = view.findViewById(R.id.tvFoundTitle)
        val tvFoundArtist: TextView = view.findViewById(R.id.tvFoundArtist)
        val tvFoundAlbum: TextView = view.findViewById(R.id.tvFoundAlbum)
        val tvFoundYearGenre: TextView = view.findViewById(R.id.tvFoundYearGenre)
        val tvFixSummary: TextView = view.findViewById(R.id.tvFixSummary)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_janitor_update_review, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        val context = holder.itemView.context

        holder.cbSelectTrack.setOnCheckedChangeListener(null)
        holder.cbSelectTrack.isChecked = item.isSelected
        holder.cbSelectTrack.setOnCheckedChangeListener { _, isChecked ->
            item.isSelected = isChecked
            onItemSelectionChanged()
        }

        holder.tvTrackPath.text = File(item.song.path).name

        // Current Info
        holder.tvCurrentTitle.text = item.song.title
        holder.tvCurrentArtist.text = item.song.artist
        holder.tvCurrentAlbum.text = item.song.album
        // Show the year the track already has, next to its genre.
        val currentYrGenre = listOfNotNull(
            item.song.year?.trim()?.takeIf { it.isNotBlank() },
            com.music.myusiq.utils.GenreNormalizer.normalize(item.song.genre)
        ).joinToString(" • ")
        holder.tvCurrentYearGenre.text = currentYrGenre.ifBlank { "—" }

        val currentArtFile = if (item.currentArtworkUri == null && item.hasArtwork) {
            ArtworkUtils.getQuickArtworkFile(
                context, item.song.id, item.song.path, item.song.album, item.song.albumArtist
            )?.takeIf { it.exists() && it.length() > 0 }
        } else null
        val currentArtUri = item.currentArtworkUri ?: currentArtFile?.let { android.net.Uri.fromFile(it) }
        val currentSignature = com.bumptech.glide.signature.ObjectKey(
            ArtworkUtils.artworkSignature(currentArtFile, item.song.path, item.song.id)
        )
        if (currentArtUri != null) {
            Glide.with(context).load(currentArtUri).signature(currentSignature).placeholder(R.drawable.ic_music_note_2).error(R.drawable.ic_music_note_2).into(holder.ivCurrentArt)
        } else {
            Glide.with(context).load(R.drawable.ic_music_note_2).into(holder.ivCurrentArt)
        }

        // Found Info
        holder.tvFoundTitle.text = item.proposedEdit.title
        holder.tvFoundArtist.text = item.proposedEdit.artist
        holder.tvFoundAlbum.text = item.proposedEdit.album
        val matchLabel = when {
            item.audioIdentified -> context.getString(R.string.janitor_audio_identified_label)
            item.audioMismatch -> context.getString(R.string.janitor_audio_mismatch_label)
            item.proposedEdit.matchConfidence > 0 ->
                context.getString(R.string.cloud_match_percent, item.proposedEdit.matchConfidence)
            else -> context.getString(R.string.janitor_no_online_match)
        }
        // A genre that came from the online match only is marked, so the user
        // knows to check it before applying.
        val guessedLabel = if (item.genreGuessed) context.getString(R.string.janitor_genre_guessed) else ""
        val foundYrGenre = listOf(item.proposedEdit.year, item.proposedEdit.genre, guessedLabel, matchLabel)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
        holder.tvFoundYearGenre.text = foundYrGenre.ifBlank { "—" }

        // One line for the whole pass: what changed and what is still missing.
        val plan = item.fixPlan
        holder.tvFixSummary.text = when {
            plan == null -> ""
            item.audioMismatch && plan.changed.isEmpty() && plan.missing.isEmpty() ->
                context.getString(R.string.janitor_audio_mismatch_summary)
            plan.changed.isEmpty() && plan.missing.isEmpty() ->
                context.getString(R.string.janitor_fix_summary_none)
            else -> listOfNotNull(
                plan.changed.takeIf { it.isNotEmpty() }?.let {
                    context.getString(R.string.janitor_fix_summary_changed, fieldNames(context, it))
                },
                plan.missing.takeIf { it.isNotEmpty() }?.let {
                    context.getString(R.string.janitor_fix_summary_missing, fieldNames(context, it))
                },
            ).joinToString(" · ")
        }

        if (item.proposedEdit.artworkUri != null) {
            Glide.with(context).load(item.proposedEdit.artworkUri).placeholder(R.drawable.ic_music_note_2).error(R.drawable.ic_music_note_2).into(holder.ivFoundArt)
        } else {
            Glide.with(context).load(R.drawable.ic_music_note_2).into(holder.ivFoundArt)
        }

        fun triggerOnlineSearch() {
            if (!OfflineGate.networkAllowed()) {
                Toast.makeText(context, R.string.janitor_offline_badge, Toast.LENGTH_SHORT).show()
                return
            }
            showManualSearchDialog(context, item, position) { candidate ->
                val activity = context.findActivity() as? FragmentActivity
                if (activity != null) {
                    val appContext = activity.applicationContext
                    val song = item.song
                    val baseEdit = item.proposedEdit
                    activity.lifecycleScope.launch {
                        try {
                            val vm = ViewModelProvider(activity)[PlaybackViewModel::class.java]
                            val (enriched, uri) = withContext(Dispatchers.IO) {
                                val e = CloudMetadataResolver.enrich(candidate, song.title, song.artist)
                                val u = e.artworkUrl?.let { vm.downloadImageToCache(appContext, it) }
                                e to u
                            }
                            if (activity.isFinishing || activity.isDestroyed) return@launch
                            if (items.none { it.songId == item.songId }) return@launch
                            val updated = MetadataEditMerger.applyOnline(baseEdit, enriched, uri)
                            item.proposedEdit = updated
                            item.fixPlan = MetadataFixPlanner.planForEdit(song, updated, item.hasArtwork)
                            item.genreGuessed = item.fixPlan?.genre?.source == MetadataSource.ONLINE
                            item.audioMismatch = false
                            item.audioIdentified = false
                            item.isSelected = true
                            notifyItemChanged(position)
                            onItemSelectionChanged()
                            onItemChanged(item)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            withContext(Dispatchers.Main) {
                                Toast.makeText(
                                    appContext,
                                    R.string.update_pending_scan,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    }
                }
            }
        }

        // Offline only: hide the per-track online search icon and stop the
        // found section from opening the online search dialog.
        val onlineAllowed = OfflineGate.networkAllowed()
        holder.btnSearchOnlineTrack?.isVisible = onlineAllowed
        holder.layoutFoundSection?.isClickable = onlineAllowed
        holder.layoutFoundSection?.isEnabled = onlineAllowed
        if (onlineAllowed) {
            holder.btnSearchOnlineTrack?.setOnClickListener { triggerOnlineSearch() }
            holder.layoutFoundSection?.setOnClickListener { triggerOnlineSearch() }
        } else {
            holder.btnSearchOnlineTrack?.setOnClickListener(null)
            holder.layoutFoundSection?.setOnClickListener(null)
        }
        holder.btnEditProposed.setOnClickListener {
            showInlineEditDialog(context, item, position)
        }
        holder.btnDismissTrack?.setOnClickListener {
            if (items.none { it.songId == item.songId }) return@setOnClickListener
            onItemDismissed(item)
        }
    }

    private fun showInlineEditDialog(context: android.content.Context, item: JanitorUpdateItem, position: Int) {
        val density = context.resources.displayMetrics.density
        val padding = (20 * density).toInt()

        val layout = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(padding, (10 * density).toInt(), padding, (10 * density).toInt())
        }

        fun createInput(label: String, initialValue: String): com.google.android.material.textfield.TextInputEditText {
            val til = com.google.android.material.textfield.TextInputLayout(context)
            til.hint = label
            val tiet = com.google.android.material.textfield.TextInputEditText(context).apply {
                setText(initialValue)
                maxLines = 1
            }
            til.addView(tiet)
            layout.addView(til)
            return tiet
        }

        val etTitle = createInput(context.getString(R.string.field_title), item.proposedEdit.title)
        val etArtist = createInput(context.getString(R.string.field_artist), item.proposedEdit.artist)
        val etAlbum = createInput(context.getString(R.string.field_album), item.proposedEdit.album)
        val etYear = createInput(context.getString(R.string.field_year), item.proposedEdit.year)
        val etGenre = createInput(context.getString(R.string.field_genre), item.proposedEdit.genre)

        val btnSearchOnline = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.search_online)
            setIconResource(R.drawable.ic_search)
            isVisible = OfflineGate.networkAllowed()
            setOnClickListener {
                if (!OfflineGate.networkAllowed()) return@setOnClickListener
                showManualSearchDialog(context, item, position) { candidate ->
                    etTitle.setText(candidate.foundTitle?.takeIf { it.isNotBlank() } ?: item.proposedEdit.title)
                    etArtist.setText(candidate.foundArtist?.takeIf { it.isNotBlank() } ?: item.proposedEdit.artist)
                    etAlbum.setText(candidate.album?.takeIf { it.isNotBlank() && !ArtworkUtils.isGenericAlbum(it) } ?: item.proposedEdit.album)
                    etYear.setText(YearParser.parse(candidate.year)?.toString() ?: item.proposedEdit.year)
                    etGenre.setText(GenreNormalizer.normalize(candidate.genre) ?: item.proposedEdit.genre)

                    candidate.artworkUrl?.let { url ->
                        val activity = context.findActivity() as? FragmentActivity
                        if (activity != null) {
                            val appContext = activity.applicationContext
                            activity.lifecycleScope.launch {
                                try {
                                    val vm = ViewModelProvider(activity)[PlaybackViewModel::class.java]
                                    val uri = withContext(Dispatchers.IO) {
                                        vm.downloadImageToCache(appContext, url)
                                    }
                                    if (activity.isFinishing || activity.isDestroyed) return@launch
                                    if (items.none { it.songId == item.songId }) return@launch
                                    if (uri != null) {
                                        item.proposedEdit = item.proposedEdit.copy(artworkUri = uri)
                                        item.fixPlan = MetadataFixPlanner.planForEdit(
                                            item.song, item.proposedEdit, item.hasArtwork
                                        )
                                        item.genreGuessed = item.fixPlan?.genre?.source == MetadataSource.ONLINE
                                        notifyItemChanged(position)
                                        onItemChanged(item)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                }
                            }
                        }
                    }
                }
            }
        }
        layout.addView(btnSearchOnline)

        val editDialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.i18n_janitor_edit_fix_title)
            .setView(layout)
            .setPositiveButton(R.string.save) { _, _ ->
                val updatedEdit = item.proposedEdit.copy(
                    title = etTitle.text?.toString()?.trim().orEmpty().ifBlank { item.song.title },
                    artist = etArtist.text?.toString()?.trim().orEmpty().ifBlank { item.song.artist },
                    album = etAlbum.text?.toString()?.trim().orEmpty().ifBlank { item.song.album },
                    year = etYear.text?.toString()?.trim().orEmpty(),
                    genre = etGenre.text?.toString()?.trim().orEmpty()
                )
                val target = items.firstOrNull { it.songId == item.songId } ?: return@setPositiveButton
                target.proposedEdit = updatedEdit
                target.fixPlan = MetadataFixPlanner.planForEdit(item.song, updatedEdit, item.hasArtwork)
                target.genreGuessed = target.fixPlan?.genre?.source == MetadataSource.ONLINE
                target.audioMismatch = false
                target.audioIdentified = false
                target.isSelected = true
                val currentPosition = items.indexOfFirst { it.songId == item.songId }
                if (currentPosition >= 0) notifyItemChanged(currentPosition)
                onItemSelectionChanged()
                onItemChanged(target)
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
        editDialog.setOnDismissListener { if (activeDialog === editDialog) activeDialog = null }
        activeDialog?.dismiss()
        activeDialog = editDialog
        editDialog.show()
    }

    private fun showManualSearchDialog(
        context: android.content.Context,
        item: JanitorUpdateItem,
        position: Int,
        onSelected: (CloudMetadata) -> Unit
    ) {
        if (!OfflineGate.networkAllowed()) {
            Toast.makeText(context, R.string.janitor_offline_badge, Toast.LENGTH_SHORT).show()
            return
        }
        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_manual_cloud_search, null)
        val etQuery = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etManualSearchQuery)
        val btnSearch = dialogView.findViewById<MaterialButton>(R.id.btnRunManualSearch)
        val progress = dialogView.findViewById<android.widget.ProgressBar>(R.id.progressManualSearch)
        val rvResults = dialogView.findViewById<RecyclerView>(R.id.rvManualSearchResults)

        val split = YouTubeTitleCleaner.cleanAndSplit(item.song.title)
        val cleanTitle = split.second.ifBlank {
            YouTubeTitleCleaner.cleanTitle(item.song.title)
        }.ifBlank { File(item.song.path).nameWithoutExtension }
        val cleanArtist = if (!YouTubeTitleCleaner.isGenericArtistName(item.song.artist)) {
            YouTubeTitleCleaner.cleanArtist(item.song.artist)
        } else if (split.first != "Unknown Artist" &&
            !YouTubeTitleCleaner.isGenericArtistName(split.first)
        ) {
            split.first
        } else ""
        val cleanAlbum = YouTubeTitleCleaner.cleanAlbum(item.song.album)
            .takeIf { !YouTubeTitleCleaner.isGenericAlbumName(it) }.orEmpty()
        val baseQuery = "${item.proposedEdit.artist} ${item.proposedEdit.title}".trim()
            .ifBlank { File(item.song.path).nameWithoutExtension }
        val initialQuery = if (item.audioMismatch && cleanAlbum.isNotBlank()) cleanAlbum else baseQuery
        etQuery.setText(initialQuery)

        rvResults.layoutManager = LinearLayoutManager(context)

        var dialog: AlertDialog? = null

        val preloadedCandidates = item.suggestedMatches.map { match ->
            CloudMetadata(
                album = match.suggestedAlbum,
                year = match.suggestedYear,
                genre = match.suggestedGenre,
                artworkUrl = match.suggestedArtUri,
                foundArtist = match.suggestedArtist,
                foundTitle = match.suggestedTitle,
                matchConfidence = match.confidenceScore.toDouble(),
                durationMs = match.durationMs,
                previewUrl = match.previewUrl,
                audioVerified = match.audioReplacement,
            )
        }

        if (preloadedCandidates.isNotEmpty()) {
            rvResults.adapter = CandidateResultsAdapter(preloadedCandidates) { selectedCandidate ->
                onSelected(selectedCandidate)
                dialog?.dismiss()
            }
        }

        val appContext = context.applicationContext
        fun doSearch() {
            val q = etQuery.text?.toString()?.trim().orEmpty()
            if (q.isBlank()) return
            val shownDialog = dialog
            if (shownDialog == null || !shownDialog.isShowing) return
            if (!OfflineGate.networkAllowed()) {
                Toast.makeText(appContext, R.string.janitor_offline_badge, Toast.LENGTH_SHORT).show()
                return
            }
            progress.isVisible = true
            rvResults.isVisible = false
            manualSearchJob?.cancel()
            manualSearchJob = (context.findActivity() as? androidx.lifecycle.LifecycleOwner)
                ?.lifecycleScope?.launch(Dispatchers.IO) {
                    try {
                        val waveform = com.music.myusiq.domain.usecase.AudioFingerprintingUseCase()
                            .resolveWaveform(item.song, appContext)
                        // Same audio-identity process as the scan: keyword
                        // results plus album/artist catalog recall, verified
                        // with spectral chroma against the local file.
                        val results = com.music.myusiq.domain.usecase.MatchSearchUseCase()
                            .searchByIdentity(appContext, item.song, q, waveform)
                        withContext(Dispatchers.Main) {
                            val shown = dialog
                            if (shown == null || !shown.isShowing) return@withContext
                            progress.isVisible = false
                            rvResults.isVisible = true
                            if (results.isNotEmpty()) {
                                rvResults.adapter = CandidateResultsAdapter(results) { selectedCandidate ->
                                    onSelected(selectedCandidate)
                                    dialog?.dismiss()
                                }
                            } else {
                                Toast.makeText(appContext, R.string.i18n_janitor_no_online_matches, Toast.LENGTH_SHORT).show()
                            }
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        withContext(Dispatchers.Main) {
                            val shown = dialog
                            if (shown != null && shown.isShowing) {
                                progress.isVisible = false
                                rvResults.isVisible = true
                                Toast.makeText(appContext, R.string.i18n_janitor_no_online_matches, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
        }

        btnSearch.setOnClickListener { doSearch() }

        val searchDialog = MaterialAlertDialogBuilder(context)
            .setView(dialogView)
            .setNegativeButton(R.string.cancel, null)
            .create()
        searchDialog.setOnDismissListener {
            manualSearchJob?.cancel()
            manualSearchJob = null
            if (activeDialog === searchDialog) activeDialog = null
        }
        dialog = searchDialog
        activeDialog?.dismiss()
        activeDialog = searchDialog
        searchDialog.show()
        doSearch()
    }

    /** Field names for the review summary, in the app language. */
    private fun fieldNames(
        context: android.content.Context,
        fields: List<com.music.myusiq.domain.usecase.MetadataField>,
    ): String = fields.joinToString(", ") { field ->
        context.getString(
            when (field) {
                com.music.myusiq.domain.usecase.MetadataField.TITLE -> R.string.field_title
                com.music.myusiq.domain.usecase.MetadataField.ARTIST -> R.string.field_artist
                com.music.myusiq.domain.usecase.MetadataField.ALBUM -> R.string.field_album
                com.music.myusiq.domain.usecase.MetadataField.YEAR -> R.string.field_year
                com.music.myusiq.domain.usecase.MetadataField.GENRE -> R.string.field_genre
                com.music.myusiq.domain.usecase.MetadataField.ARTWORK -> R.string.field_artwork
            }
        )
    }

    override fun getItemCount(): Int = items.size
}
