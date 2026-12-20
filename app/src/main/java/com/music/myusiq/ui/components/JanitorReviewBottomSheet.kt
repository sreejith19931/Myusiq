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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.music.myusiq.R
import com.music.myusiq.domain.models.JanitorUpdateItem
import com.music.myusiq.domain.usecase.JanitorDryRun
import com.music.myusiq.domain.usecase.MetadataEditMerger
import com.music.myusiq.domain.usecase.MetadataFixPlanner
import com.music.myusiq.domain.usecase.MetadataSource
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.ArtworkUtils
import com.music.myusiq.utils.GenreNormalizer
import com.music.myusiq.utils.YearParser
import com.music.myusiq.utils.CloudMetadata
import com.music.myusiq.utils.OfflineGate
import com.music.myusiq.utils.applyAppTypographyToChildren
import com.music.myusiq.utils.CloudMetadataResolver
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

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

        // Persists "this track was reviewed" to the public .myusiq_backup
        // record: selected items under their NEW (fixed) metadata, unselected
        // items under their CURRENT metadata.
        fun markAllReviewed() {
            if (candidateItems.isEmpty()) return
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val fingerprints = candidateItems.map { item ->
                        if (item.isSelected) {
                            com.music.myusiq.utils.JanitorProcessedCache.fingerprintOf(
                                item.song.path,
                                item.proposedEdit.title,
                                item.proposedEdit.artist,
                                item.proposedEdit.album
                            )
                        } else {
                            com.music.myusiq.utils.JanitorProcessedCache.fingerprint(item.song)
                        }
                    }
                    com.music.myusiq.utils.JanitorProcessedCache.markProcessedFingerprints(requireContext(), fingerprints)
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
                while (!viewModel.isBulkUpdating.value && viewModel.pendingWriteIntent.value == null && !isCancelledByUser) {
                    kotlinx.coroutines.delay(50.milliseconds)
                }
                while ((viewModel.isBulkUpdating.value || viewModel.pendingWriteIntent.value != null) && !isCancelledByUser) {
                    kotlinx.coroutines.delay(100.milliseconds)
                }
                progressJob.cancel()
                permissionJob.cancel()

                if (!isCancelledByUser) {
                    markAllReviewed()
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
                } else {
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
            btnBulkSearch.isEnabled = false
            btnRetryFailed.isEnabled = false
            btnBulkSearch.text = getString(R.string.janitor_sheet_searching)
            showShapeLoading(JanitorLoadingType.BARS, getString(R.string.i18n_janitor_searching_online))
            lifecycleScope.launch(Dispatchers.IO) {
                var foundCount = 0
                val failed = mutableListOf<JanitorUpdateItem>()
                val ctx = requireContext().applicationContext
                for (item in itemsToSearch) {
                    try {
                        val query = "${item.proposedEdit.artist} ${item.proposedEdit.title}".trim().ifBlank { File(item.song.path).nameWithoutExtension }
                        val results = CloudMetadataResolver.searchMultiple(query, item.song.title, item.song.artist)
                        if (results.isNotEmpty()) {
                            val top = CloudMetadataResolver.enrich(results.first(), item.song.title, item.song.artist)
                            val uri = top.artworkUrl?.let { viewModel.downloadImageToCache(ctx, it) }
                            val updated = MetadataEditMerger.applyOnline(item.proposedEdit, top, uri)
                            item.proposedEdit = updated
                            item.fixPlan = MetadataFixPlanner.planForEdit(item.song, updated, item.hasArtwork)
                            item.genreGuessed = item.fixPlan?.genre?.source == MetadataSource.ONLINE
                            item.isSelected = true
                            foundCount++
                        } else {
                            failed.add(item)
                        }
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        failed.add(item)
                    }
                }
                withContext(Dispatchers.Main) {
                    if (isAdded) {
                        failedOnlineItems = failed
                        layoutProgress.isVisible = false
                        btnBulkSearch.isEnabled = true
                        btnBulkSearch.text = getString(R.string.janitor_search_all_online)
                        reviewAdapter?.notifyItemRangeChanged(0, reviewAdapter?.itemCount ?: 0)
                        updateApplyButtonText()
                        updateRetryButton()
                        btnRetryFailed.isEnabled = true
                        Toast.makeText(requireContext(), getString(R.string.i18n_janitor_found_online_matches, foundCount), Toast.LENGTH_SHORT).show()
                    }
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
                                    reviewAdapter = JanitorReviewAdapter(emptyList()) { updateApplyButtonText() }
                                    rvReview.layoutManager = LinearLayoutManager(requireContext())
                                    rvReview.adapter = reviewAdapter
                                }

                                fun updateFilteredList() {
                                    val filtered = when (chipGroupFilter.checkedChipId) {
                                        // A real flag from the scan (or the cache):
                                        // currentArtworkUri is null on every row.
                                        R.id.chipFilterMissingArt -> candidateItems.filter { !it.hasArtwork }
                                        R.id.chipFilterUnknownArtist -> candidateItems.filter { it.song.artist.isBlank() || it.song.artist.equals("<unknown>", true) || it.song.artist.equals("unknown artist", true) }
                                        R.id.chipFilterMessy -> candidateItems.filter { it.song.title.contains("_") || it.song.title.endsWith(".mp3", true) }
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

    private enum class JanitorLoadingType { PULSE, BARS, WRITING, CIRCULAR }

    companion object {
        const val TAG = "JanitorReviewBottomSheet"
        fun newInstance() = JanitorReviewBottomSheet()
    }
}

class JanitorReviewAdapter(
    items: List<JanitorUpdateItem>,
    private val onItemSelectionChanged: () -> Unit
) : RecyclerView.Adapter<JanitorReviewAdapter.ViewHolder>() {

    private var items: List<JanitorUpdateItem> = items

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

        val currentArtUri = item.currentArtworkUri ?: if (item.hasArtwork) {
            ArtworkUtils.getArtworkFile(context, item.song.id, item.song.path, item.song.album)
                ?.takeIf { it.exists() && it.length() > 0 }
                ?.let { android.net.Uri.fromFile(it) }
        } else {
            null
        }
        if (currentArtUri != null) {
            Glide.with(context).load(currentArtUri).placeholder(R.drawable.ic_music_note_2).error(R.drawable.ic_music_note_2).into(holder.ivCurrentArt)
        } else {
            Glide.with(context).load(R.drawable.ic_music_note_2).into(holder.ivCurrentArt)
        }

        // Found Info
        holder.tvFoundTitle.text = item.proposedEdit.title
        holder.tvFoundArtist.text = item.proposedEdit.artist
        holder.tvFoundAlbum.text = item.proposedEdit.album
        val matchLabel = if (item.proposedEdit.matchConfidence > 0) {
            context.getString(R.string.cloud_match_percent, item.proposedEdit.matchConfidence)
        } else {
            context.getString(R.string.janitor_no_online_match)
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
                val activity = context as? FragmentActivity
                if (activity != null) {
                    activity.lifecycleScope.launch {
                        val vm = ViewModelProvider(activity)[PlaybackViewModel::class.java]
                        val enriched = CloudMetadataResolver.enrich(candidate, item.song.title, item.song.artist)
                        val uri = enriched.artworkUrl?.let { vm.downloadImageToCache(context, it) }
                        val updated = MetadataEditMerger.applyOnline(item.proposedEdit, enriched, uri)
                        item.proposedEdit = updated
                        item.fixPlan = MetadataFixPlanner.planForEdit(item.song, updated, item.hasArtwork)
                        item.genreGuessed = item.fixPlan?.genre?.source == MetadataSource.ONLINE
                        item.isSelected = true
                        notifyItemChanged(position)
                        onItemSelectionChanged()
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

        val etTitle = createInput("Title", item.proposedEdit.title)
        val etArtist = createInput("Artist", item.proposedEdit.artist)
        val etAlbum = createInput("Album", item.proposedEdit.album)
        val etYear = createInput("Year", item.proposedEdit.year)
        val etGenre = createInput("Genre", item.proposedEdit.genre)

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
                        val activity = context as? FragmentActivity
                        if (activity != null) {
                            activity.lifecycleScope.launch {
                                val vm = ViewModelProvider(activity)[PlaybackViewModel::class.java]
                                val uri = vm.downloadImageToCache(context, url)
                                if (uri != null) {
                                    item.proposedEdit = item.proposedEdit.copy(artworkUri = uri)
                                    notifyItemChanged(position)
                                }
                            }
                        }
                    }
                }
            }
        }
        layout.addView(btnSearchOnline)

        MaterialAlertDialogBuilder(context)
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
                items[position].proposedEdit = updatedEdit
                items[position].fixPlan = MetadataFixPlanner.planForEdit(item.song, updatedEdit, item.hasArtwork)
                items[position].genreGuessed = items[position].fixPlan?.genre?.source == MetadataSource.ONLINE
                items[position].isSelected = true
                notifyItemChanged(position)
                onItemSelectionChanged()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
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

        val initialQuery = "${item.proposedEdit.artist} ${item.proposedEdit.title}".trim().ifBlank { File(item.song.path).nameWithoutExtension }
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
                matchConfidence = match.confidenceScore.toDouble()
            )
        }

        if (preloadedCandidates.isNotEmpty()) {
            rvResults.adapter = CandidateResultsAdapter(preloadedCandidates) { selectedCandidate ->
                onSelected(selectedCandidate)
                dialog?.dismiss()
            }
        }

        fun doSearch() {
            val q = etQuery.text?.toString()?.trim().orEmpty()
            if (q.isBlank()) return
            progress.isVisible = true
            rvResults.isVisible = false

            (context as? androidx.lifecycle.LifecycleOwner)?.lifecycleScope?.launch(Dispatchers.IO) {
                val results = CloudMetadataResolver.searchMultiple(q, item.song.title, item.song.artist)
                withContext(Dispatchers.Main) {
                    progress.isVisible = false
                    rvResults.isVisible = true
                    if (results.isNotEmpty()) {
                        rvResults.adapter = CandidateResultsAdapter(results) { selectedCandidate ->
                            onSelected(selectedCandidate)
                            dialog?.dismiss()
                        }
                    } else {
                        Toast.makeText(context, R.string.i18n_janitor_no_online_matches, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        btnSearch.setOnClickListener { doSearch() }

        dialog =         MaterialAlertDialogBuilder(context)
            .setView(dialogView)
            .setNegativeButton(R.string.cancel, null)
            .create()

        dialog.show()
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
