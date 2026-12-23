package com.music.myusiq.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import kotlin.time.Duration.Companion.milliseconds
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.Playlist
import com.music.myusiq.R
import com.music.myusiq.ui.adapters.TrackAdapter
import com.music.myusiq.ui.adapters.TrackUiModel
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.ui.viewmodels.PendingTrackEdit
import com.music.myusiq.ui.components.TrackInfoBottomSheet
import com.music.myusiq.utils.*
import com.music.myusiq.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

class TracksFragment : Fragment(), BackPressHandler {
    private val viewModel: PlaybackViewModel by activityViewModels()
    private var trackAdapter: TrackAdapter? = null
    private var rvTracks: RecyclerView? = null
    private var etSearch: TextInputEditText? = null
    private var layoutEmptyState: View? = null
    private var btnEmptyAction: View? = null
    private var swipeRefresh: SwipeRefreshLayout? = null
    private var tvHeaderTitle: TextView? = null
    private var tvHeaderSubtitle: TextView? = null
    private var btnSort: MaterialButton? = null
    private var ivSortDirection: ImageView? = null
    private var btnBatchEdit: MaterialButton? = null
    private var fabShuffleAll: ExtendedFloatingActionButton? = null
    private var fabGoToTop: View? = null
    private var layoutShimmer: View? = null
    private var btnBack: View? = null
    private var isSelectionMode = false
    /** Cached once per view: a file listing on every empty update would stall. */
    private var recoveryCopyCount: Int? = null
    private var activeAlphabetMap: Map<Char, Int> = emptyMap()
    private val selectedSongs = MutableStateFlow<Set<Long>>(emptySet())

    private var lastSortOrder: PlaybackViewModel.TrackSortOrder? = null
    private var lastSortDirection: PlaybackViewModel.SortDirection? = null
    private var currentTrackList: List<Song> = emptyList()

    // Grouped view state: the chosen sections, the jump chips and the pinned title.
    private var grouping: TrackGrouping = TrackGrouping.NONE
    private var chipRow: LinearLayout? = null
    private var chipRowScroll: View? = null
    private var tvStickyGroup: TextView? = null
    private var tvStickyCount: TextView? = null
    private var groupBar: View? = null
    private var groupChips: List<TextView> = emptyList()
    private var groupAnchors: IntArray = IntArray(0)
    private var groupHeaders: List<String> = emptyList()
    private var groupCounts: List<String> = emptyList()
    private var latestUiModels: List<TrackUiModel> = emptyList()
    private var lastGroupSignature: String = ""

    private companion object {
        const val UI_PREFS = "ui_prefs"
        const val KEY_GROUPING = "tracks_grouping"
        const val KEY_GROUPING_DIRECTION = "tracks_grouping_direction"
        const val STATE_SELECTION = "tracks_selection_state"
    }

    override fun onBackPressed(): Boolean {
        if (isSelectionMode || selectedSongs.value.isNotEmpty()) {
            isSelectionMode = false
            selectedSongs.value = emptySet()
            btnBatchEdit?.visibility = View.GONE
            return true
        }
        if (!etSearch?.text.isNullOrEmpty() || viewModel.lastSearchQuery.isNotBlank()) {
            etSearch?.setText("")
            etSearch?.clearFocus()
            viewModel.applyFilterAndSearch("")
            return true
        }
        return false
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_tracks, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        rvTracks = view.findViewById(R.id.rvTracks)
        etSearch = view.findViewById(R.id.etSearch)
        layoutEmptyState = view.findViewById(R.id.layoutEmptyState)
        btnEmptyAction = view.findViewById(R.id.btnEmptyAction)
        
        swipeRefresh = view.findViewById(R.id.swipeRefreshTracks)
        val header = view.findViewById<View>(R.id.tracksHeader)
        tvHeaderTitle = header.findViewById(R.id.tvHeaderTitle)
        tvHeaderSubtitle = header.findViewById(R.id.tvHeaderSubtitle)
        btnBack = header.findViewById(R.id.btnBack)
        
        val folderPath = arguments?.getString("folder_path")
        val folderName = arguments?.getString("folder_name")
        
        if (folderPath != null) {
            tvHeaderTitle?.text = folderName ?: getString(R.string.folder_chip)
            btnBack?.visibility = View.VISIBLE
            btnBack?.setOnClickListener { parentFragmentManager.popBackStack() }
        } else {
            tvHeaderTitle?.text = getString(R.string.nav_tracks)
            btnBack?.visibility = View.GONE
        }
        
        btnSort = view.findViewById(R.id.btnSort)
        ivSortDirection = view.findViewById(R.id.ivSortDirection)
        btnBatchEdit = view.findViewById(R.id.btnBatchEdit)
        fabShuffleAll = view.findViewById(R.id.fabShuffleAll)
        fabGoToTop = view.findViewById(R.id.fabGoToTop)
        layoutShimmer = view.findViewById(R.id.layoutShimmer)
        chipRow = view.findViewById(R.id.chipRowGroup)
        chipRowScroll = view.findViewById(R.id.chipRowScroll)
        tvStickyGroup = view.findViewById(R.id.tvStickyGroupHeader)
        tvStickyCount = view.findViewById(R.id.tvStickyGroupCount)
        groupBar = view.findViewById(R.id.groupBarHost)

        // Restore the grouped choice before the first list is submitted.
        val savedGrouping = requireContext()
            .getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_GROUPING, null)
        val prefs = requireContext().getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
        grouping = savedGrouping
            // A saved "YEAR_NEWEST" or "YEAR_OLDEST" from the first build still works.
            ?.let { runCatching { TrackGrouping.valueOf(it) }.getOrNull() }
            ?: when (savedGrouping) {
                "YEAR_NEWEST", "YEAR_OLDEST" -> TrackGrouping.YEAR
                else -> TrackGrouping.NONE
            }
        if (grouping.isGrouped) {
            prefs.getString(KEY_GROUPING_DIRECTION, null)
                ?.let { runCatching { PlaybackViewModel.SortDirection.valueOf(it) }.getOrNull() }
                ?.let { viewModel.currentSortDirection = it }
        }

        setupRecyclerView()
        setupObservers()
        setupSearch()

        // A rotation keeps the batch selection and its action bar.
        com.music.myusiq.utils.SelectionSnapshot
            .decode(savedInstanceState?.getString(STATE_SELECTION))
            ?.takeIf { it.selectionMode }
            ?.let { saved ->
                isSelectionMode = true
                selectedSongs.value = saved.ids
                btnBatchEdit?.visibility = View.VISIBLE
            }

        swipeRefresh?.setOnRefreshListener { viewModel.forceScanMediaLibrary() }
        btnEmptyAction?.setOnClickListener { viewModel.forceScanMediaLibrary() }
        fabShuffleAll?.setOnClickListener {
            if (currentTrackList.isNotEmpty()) {
                viewModel.shuffleAllTracks(currentTrackList)
            }
        }
        
        fabGoToTop?.setOnClickListener {
            rvTracks?.smoothScrollToPosition(0)
        }
        
        btnBatchEdit?.setOnClickListener { toggleSelectionMode() }

        // Sorting dialog logic. The arrow shows the direction after it closes.
        btnSort?.setOnClickListener { showSortPopup() }
        ivSortDirection?.setOnClickListener { showSortPopup() }
        updateSortArrow()

        context?.let { ctx ->
            PageGuideManager.showGuideIfNeeded(
                ctx,
                pageKey = "tracks",
                pageTitle = ctx.getString(R.string.i18n_guide_tracks_title),
                headerIconRes = R.drawable.ic_tracks,
                features = listOf(
                    GuideFeatureItem(R.drawable.ic_fast_forward, ctx.getString(R.string.i18n_guide_tracks_f1_title), ctx.getString(R.string.i18n_guide_tracks_f1_body)),
                    GuideFeatureItem(R.drawable.ic_edit, ctx.getString(R.string.i18n_guide_tracks_f2_title), ctx.getString(R.string.i18n_guide_tracks_f2_body)),
                    GuideFeatureItem(R.drawable.ic_shuffle, ctx.getString(R.string.i18n_guide_tracks_f3_title), ctx.getString(R.string.i18n_guide_tracks_f3_body))
                )
            )
        }
    }

    private fun toggleSelectionMode() {
        if (isSelectionMode) {
            showBatchActionsDialog()
            return
        }
        isSelectionMode = true
        btnBatchEdit?.visibility = View.VISIBLE
    }

    private fun showBatchActionsDialog() {
        val options = arrayOf(
            getString(R.string.tracks_option_edit_metadata),
            getString(R.string.add_to_playlist),
            getString(R.string.tracks_option_delete_device),
            getString(R.string.tracks_clear_selection),
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.tracks_batch_actions, selectedSongs.value.size))
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showBatchEditDialog()
                    1 -> showBatchAddToPlaylistDialog()
                    2 -> showBatchDeleteDialog()
                    3 -> {
                        isSelectionMode = false
                        selectedSongs.value = emptySet()
                        btnBatchEdit?.visibility = View.GONE
                    }
                }
            }
            .show()
    }

    private fun showBatchEditDialog() {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_batch_edit, null)
        val etArtist = dialogView.findViewById<TextInputEditText>(R.id.etBatchArtist)
        val etAlbum = dialogView.findViewById<TextInputEditText>(R.id.etBatchAlbum)
        val etGenre = dialogView.findViewById<TextInputEditText>(R.id.etBatchGenre)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.tracks_batch_edit, selectedSongs.value.size))
            .setView(dialogView)
            .setPositiveButton(R.string.save) { _, _ ->
                val artist = etArtist.text?.toString().orEmpty()
                val album = etAlbum.text?.toString().orEmpty()
                val genre = etGenre.text?.toString().orEmpty()

                val updates = viewModel.songsLibrary.value.asSequence()
                    .filter { selectedSongs.value.contains(it.id) }
                    .map { song ->
                        PendingTrackEdit(
                            songId = song.id,
                            title = song.title,
                            artist = artist.ifBlank { song.artist },
                            album = album.ifBlank { song.album },
                            genre = genre.ifBlank { song.genre },
                            path = song.path
                        )
                    }
                    .toList()
                viewModel.requestBulkMetadataUpdate(requireContext(), updates)
                toggleSelectionMode()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showBatchAddToPlaylistDialog() {
        // Writes finish after this fragment may be gone; keep a safe app context
        // for the result toast and only touch views while still attached.
        val appContext = context?.applicationContext ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val playlists = viewModel.allPlaylists.first()
            if (view == null || !isAdded) return@launch
            val dialogContext = context ?: return@launch
            val names = playlists.map { it.name }.toTypedArray()
            MaterialAlertDialogBuilder(dialogContext)
                .setTitle(R.string.add_to_playlist)
                .setItems(names) { _, which ->
                    // The message waits for the writes and reports the real count.
                    val playlistId = playlists[which].id
                    val playlistLabel = playlists[which].name
                    val ids = selectedSongs.value.toList()
                    var done = 0
                    ids.forEachIndexed { index, id ->
                        viewModel.addTrackToPlaylist(id.toString(), playlistId) { added ->
                            if (added) done++
                            if (index == ids.lastIndex) {
                                val message = if (done > 0) {
                                    appContext.getString(
                                        R.string.tracks_added_to_playlist,
                                        done,
                                        playlistLabel,
                                    )
                                } else {
                                    appContext.getString(R.string.add_to_playlist_failed)
                                }
                                Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    if (view != null && isAdded) toggleSelectionMode()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun showBatchDeleteDialog() {
        val count = selectedSongs.value.size
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.tracks_delete_title)
            .setMessage(getString(R.string.tracks_delete_message, count))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                val songsToDelete = viewModel.songsLibrary.value.filter { selectedSongs.value.contains(it.id) }
                viewModel.deleteTracksFromStorage(requireContext(), songsToDelete)
                isSelectionMode = false
                selectedSongs.value = emptySet()
                btnBatchEdit?.visibility = View.GONE
            }
            .show()
    }

    private fun setupRecyclerView() {
        trackAdapter = TrackAdapter(
            onTrackClicked = { song, imageView, position -> 
                if (isSelectionMode) {
                    toggleSongSelection(song.id)
                } else {
                    // Close keyboard if open when selecting a track to play
                    try {
                        val imm = requireContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                        etSearch?.windowToken?.let { token ->
                            imm.hideSoftInputFromWindow(token, 0)
                        }
                        etSearch?.clearFocus()
                    } catch (_: Exception) {}

                    // A grouped list has header rows, so the adapter position
                    // cannot be the song index. Find the song itself instead.
                    val list = currentTrackList
                    val index = list.indexOfFirst { it.id == song.id }
                    if (index in list.indices) {
                        (activity as? MainActivity)?.playFromView(list, index, imageView)
                    }
                }
            },
            onTrackLongClicked = { song ->
                if (!isSelectionMode) {
                    isSelectionMode = true
                    btnBatchEdit?.visibility = View.VISIBLE
                    btnBatchEdit?.setIconResource(R.drawable.ic_edit)
                }
                toggleSongSelection(song.id)
            },
            onOptionSelected = { song, id -> 
                when (id) {
                    R.id.action_play_next -> viewModel.insertIntoQueueNext(song)
                    R.id.action_add_to_queue -> viewModel.appendToQueue(song)
                    R.id.action_start_radio -> viewModel.playMoreLikeThis(song)
                    R.id.action_add_to_playlist -> showAddToPlaylistDialog(song)
                    R.id.action_make_ringtone -> viewModel.setAsRingtone(requireContext(), song)
                    R.id.action_edit_tags -> showTrackInfo(song, startEdit = true)
                    R.id.action_track_info -> showTrackInfo(song, startEdit = false)
                    R.id.action_trim_audio -> navigateToTrimmer(song)
                    R.id.action_delete -> viewModel.deleteTrackFromStorage(requireContext(), song)
                }
            },
            menuCustomizer = { _, menu ->
                menu.findItem(R.id.action_remove_from_playlist)?.isVisible = false
            }
        )

        rvTracks?.apply {
            adapter = trackAdapter
            layoutManager = LinearLayoutManager(requireContext())
            layoutAnimation = AnimationUtils.loadLayoutAnimation(context, R.anim.layout_animation_fall_down)
            
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    super.onScrolled(recyclerView, dx, dy)
                    val firstVisible = (layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition() ?: 0
                    if (firstVisible > 0) {
                        if (fabShuffleAll?.visibility == View.VISIBLE) fabShuffleAll?.hide()
                        if (fabGoToTop?.visibility != View.VISIBLE) fabGoToTop?.visibility = View.VISIBLE
                    } else {
                        if (fabShuffleAll?.visibility != View.VISIBLE) fabShuffleAll?.show()
                        if (fabGoToTop?.visibility == View.VISIBLE) fabGoToTop?.visibility = View.GONE
                    }

                    updateStickyHeader(firstRowBelowBar(firstVisible))

                    // The A-Z bar points at flat positions, so a grouped list
                    // shows the group chips instead and hides the bar.
                    val currentList = if (grouping.isGrouped) null else trackAdapter?.currentList
                    if (currentList != null && firstVisible in currentList.indices) {
                        val currentSong = currentList[firstVisible].song
                        val initial = currentSong.title.trim().firstOrNull() ?: '#'
                        
                        val indexBar = view?.findViewById<com.music.myusiq.ui.components.AlphabetIndexBar>(R.id.alphabetIndexBar)
                        if (indexBar != null) {
                            val targetChar = if (initial.isLetter()) initial.uppercaseChar() else '#'
                            val charIndex = indexBar.alphabet.indexOf(targetChar)
                            if (charIndex != -1) {
                                val firstView = (layoutManager as? LinearLayoutManager)?.findViewByPosition(firstVisible)
                                val itemOffsetFraction = if (firstView != null && firstView.height > 0) {
                                    (-firstView.top.toFloat() / firstView.height.toFloat()).coerceIn(0f, 1f)
                                } else 0f

                                val activeEntries = indexBar.alphabet.mapNotNull { ch -> activeAlphabetMap[ch]?.let { pos -> ch to pos } }
                                val currentEntryIdx = activeEntries.indexOfFirst { it.first == targetChar }

                                val sectionFraction = if (currentEntryIdx != -1 && currentEntryIdx < activeEntries.size - 1) {
                                    val startPos = activeEntries[currentEntryIdx].second
                                    val nextPos = activeEntries[currentEntryIdx + 1].second
                                    if (nextPos > startPos) {
                                        ((firstVisible.toFloat() + itemOffsetFraction - startPos.toFloat()) / (nextPos - startPos).toFloat()).coerceIn(0f, 1f)
                                    } else itemOffsetFraction * 0.3f
                                } else itemOffsetFraction * 0.3f
                                
                                val floatIndex = charIndex + sectionFraction
                                indexBar.setSelectedFloatIndex(floatIndex)
                            }
                        }
                    }
                }
            })
        }

        val alphabetIndexBar = view?.findViewById<com.music.myusiq.ui.components.AlphabetIndexBar>(R.id.alphabetIndexBar)
        val cardAlphabetBubble = view?.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardAlphabetBubble)
        val tvAlphabetBubbleText = view?.findViewById<TextView>(R.id.tvAlphabetBubbleText)

        if (alphabetIndexBar != null && cardAlphabetBubble != null && tvAlphabetBubbleText != null) {
            alphabetIndexBar.attachBubbleViews(cardAlphabetBubble, tvAlphabetBubbleText)
            alphabetIndexBar.onLetterSelectedListener = { pos, _ ->
                (rvTracks?.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(pos, 0)
            }
        }
    }

    /**
     * Groups the loaded (already searched) list, then hands one flat row list
     * to the adapter. This runs once per list or grouping change, never per
     * bind, and the bucketing happens off the main thread.
     */
    private suspend fun renderList(uiModels: List<TrackUiModel>) {
        latestUiModels = uiModels
        val mode = grouping
        val songs = uiModels.map { it.song }
        // The sort arrow decides the direction of the sections and of the
        // tracks inside each one; the unknown section always stays last.
        val descending = viewModel.currentSortDirection == PlaybackViewModel.SortDirection.DESCENDING
        val groups = if (mode.isGrouped && songs.isNotEmpty()) {
            withContext(Dispatchers.Default) { LibraryGrouping.group(songs, mode, descending) }
        } else {
            emptyList()
        }

        val rows: List<TrackUiModel>
        val anchors = ArrayList<Int>(groups.size)
        val headers = ArrayList<String>(groups.size)
        val counts = ArrayList<String>(groups.size)
        if (groups.isEmpty()) {
            rows = uiModels
        } else {
            val byId = HashMap<Long, TrackUiModel>(songs.size)
            for (model in uiModels) byId[model.song.id] = model
            val out = ArrayList<TrackUiModel>(songs.size + groups.size)
            for (group in groups) {
                val label = if (group.isUnknown) unknownLabel(mode) else group.label
                val header = resources.getQuantityString(
                    R.plurals.track_group_header, group.count, label, group.count
                )
                anchors.add(out.size)
                headers.add(label)
                counts.add(
                    resources.getQuantityString(R.plurals.track_group_count, group.count, group.count)
                )
                out.add(TrackUiModel(song = group.songs.first(), sectionHeader = header))
                for (song in group.songs) byId[song.id]?.let { out.add(it) }
            }
            rows = out
        }

        groupAnchors = anchors.toIntArray()
        groupHeaders = headers
        groupCounts = counts

        val currentOrder = viewModel.currentSortOrder
        val currentDir = viewModel.currentSortDirection
        val hasSortChanged = lastSortOrder != currentOrder || lastSortDirection != currentDir
        trackAdapter?.submitList(rows) {
            if (hasSortChanged && lastSortOrder != null) {
                rvTracks?.scrollToPosition(0)
            }
        }
        lastSortOrder = currentOrder
        lastSortDirection = currentDir

        updateActiveAlphabetIndexes(songs)
        buildGroupChips(groups, anchors)
        updateSortArrow()
        val first = (rvTracks?.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition() ?: 0
        updateStickyHeader(first)
    }

    private fun unknownLabel(mode: TrackGrouping): String = getString(
        when (mode) {
            TrackGrouping.ARTIST -> R.string.track_group_unknown_artist
            TrackGrouping.ALBUM -> R.string.track_group_unknown_album
            else -> R.string.track_group_unknown
        }
    )

    /** One chip per section, rebuilt only when the sections themselves change. */
    private fun buildGroupChips(groups: List<TrackGroup>, anchors: List<Int>) {
        val row = chipRow ?: return
        val scroll = chipRowScroll ?: return
        if (groups.isEmpty()) {
            row.removeAllViews()
            groupChips = emptyList()
            lastGroupSignature = ""
            scroll.visibility = View.GONE
            groupBar?.visibility = View.GONE
            return
        }

        val mode = grouping
        val signature = buildString {
            for (i in groups.indices) {
                append(groups[i].label).append('#').append(groups[i].count)
                    .append('@').append(anchors[i]).append('|')
            }
        }
        scroll.visibility = View.VISIBLE
        groupBar?.visibility = View.VISIBLE
        if (signature == lastGroupSignature) return
        lastGroupSignature = signature
        row.removeAllViews()
        val chips = ArrayList<TextView>(groups.size)

        val density = resources.displayMetrics.density
        val textColor = ThemeUtils.getThemeColor(
            requireContext(), com.google.android.material.R.attr.colorOnSecondaryContainer
        )
        val chipColor = ThemeUtils.getThemeColor(
            requireContext(), com.google.android.material.R.attr.colorSecondaryContainer
        )
        for (i in groups.indices) {
            val label = if (groups[i].isUnknown) unknownLabel(mode) else groups[i].label
            val chip = TextView(requireContext()).apply {
                text = label
                contentDescription = label
                textSize = GroupChip.TEXT_SP
                maxLines = 1
                gravity = Gravity.CENTER
                // A real 48 dp touch target instead of the old 30 dp strip.
                minHeight = (GroupChip.MIN_HEIGHT_DP * density).toInt()
                setTextColor(textColor)
                setPadding(
                    (16 * density).toInt(), 0,
                    (16 * density).toInt(), 0
                )
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 16f * density
                    setColor(chipColor)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val list = rvTracks ?: return@setOnClickListener
                    (list.layoutManager as? LinearLayoutManager)
                        ?.scrollToPositionWithOffset(
                            anchors[i],
                            GroupScroll.chipScrollOffset(list.paddingTop),
                        )
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (6 * density).toInt() }
            }
            row.addView(chip)
            chips.add(chip)
        }
        groupChips = chips
    }

    /**
     * The first row that sits fully below the list's top padding. A row that is
     * only half visible in the padding belongs to the section above, so the bar
     * must not fall back to it after a chip tap.
     */
    private fun firstRowBelowBar(fallback: Int): Int {
        val list = rvTracks ?: return fallback
        val manager = list.layoutManager as? LinearLayoutManager ?: return fallback
        for (index in 0 until manager.childCount) {
            val child = manager.getChildAt(index) ?: continue
            if (child.top >= list.paddingTop) return manager.getPosition(child)
        }
        return fallback
    }

    /**
     * Keeps the single bar on the section that owns the first visible row.
     * The bar sits above the list, so the list scrolls under it and never
     * over it.
     */
    private fun updateStickyHeader(firstVisible: Int) {
        val bar = tvStickyGroup ?: return
        if (!grouping.isGrouped || groupAnchors.isEmpty() || groupHeaders.isEmpty()) {
            bar.visibility = View.GONE
            tvStickyCount?.visibility = View.GONE
            groupBar?.visibility = View.GONE
            return
        }
        val index = GroupScroll.activeSection(groupAnchors, firstVisible)
        if (index == GroupScroll.NO_SECTION) {
            bar.visibility = View.GONE
            tvStickyCount?.visibility = View.GONE
            groupBar?.visibility = View.VISIBLE
            return
        }
        groupBar?.visibility = View.VISIBLE
        bar.text = groupHeaders.getOrNull(index).orEmpty()
        bar.visibility = View.VISIBLE
        tvStickyCount?.text = groupCounts.getOrNull(index).orEmpty()
        tvStickyCount?.visibility = View.VISIBLE
        highlightChip(index)
    }

    /** Marks the chip of the current section and keeps it in view. */
    private fun highlightChip(index: Int) {
        if (groupChips.isEmpty()) return
        val density = resources.displayMetrics.density
        val activeBackground = ThemeUtils.getThemeColor(
            requireContext(), androidx.appcompat.R.attr.colorPrimary
        )
        val activeText = ThemeUtils.getThemeColor(
            requireContext(), com.google.android.material.R.attr.colorOnPrimary
        )
        val idleBackground = ThemeUtils.getThemeColor(
            requireContext(), com.google.android.material.R.attr.colorSecondaryContainer
        )
        val idleText = ThemeUtils.getThemeColor(
            requireContext(), com.google.android.material.R.attr.colorOnSecondaryContainer
        )
        groupChips.forEachIndexed { chipIndex, chip ->
            val active = chipIndex == index
            chip.isSelected = active
            chip.setTextColor(if (active) activeText else idleText)
            (chip.background as? GradientDrawable)?.setColor(if (active) activeBackground else idleBackground)
            if (active) {
                (chipRowScroll as? android.widget.HorizontalScrollView)?.smoothScrollTo(
                    (chip.left - (24 * density).toInt()).coerceAtLeast(0),
                    0,
                )
            }
        }
    }

    private fun setGrouping(mode: TrackGrouping) {
        if (grouping == mode) {
            // Same choice, new direction: rebuild the sections at once.
            viewLifecycleOwner.lifecycleScope.launch { renderList(latestUiModels) }
            return
        }
        grouping = mode
        requireContext().getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_GROUPING, mode.name).apply()
        viewLifecycleOwner.lifecycleScope.launch { renderList(latestUiModels) }
    }

    /** The arrow flips the sections, so it is saved with the grouping choice. */
    private fun onDirectionChanged(direction: PlaybackViewModel.SortDirection) {
        requireContext().getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_GROUPING_DIRECTION, direction.name).apply()
        if (!grouping.isGrouped) return
        viewLifecycleOwner.lifecycleScope.launch { renderList(latestUiModels) }
    }

    private fun updateActiveAlphabetIndexes(songs: List<Song>) {
        val indexBar = view?.findViewById<com.music.myusiq.ui.components.AlphabetIndexBar>(R.id.alphabetIndexBar)
        if (grouping.isGrouped) {
            indexBar?.visibility = View.GONE
            return
        }
        indexBar?.visibility = View.VISIBLE
        val map = mutableMapOf<Char, Int>()
        for (i in songs.indices) {
            val title = songs[i].title.trim()
            val initial = if (title.isNotEmpty() && title.first().isLetter()) {
                title.first().uppercaseChar()
            } else {
                '#'
            }
            if (!map.containsKey(initial)) {
                map[initial] = i
            }
        }
        activeAlphabetMap = map
        view?.findViewById<com.music.myusiq.ui.components.AlphabetIndexBar>(R.id.alphabetIndexBar)?.updateActivePositions(map)
    }

    private fun navigateToTrimmer(song: Song) {
        val fragment = AudioTrimmerFragment().apply {
            arguments = Bundle().apply {
                putLong("songId", song.id)
            }
        }
        parentFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.slide_in_right, R.anim.slide_out_left, R.anim.slide_in_left, R.anim.slide_out_right)
            .add(R.id.navHostFragment, fragment)
            .hide(this)
            .addToBackStack(null)
            .commit()
    }

    private fun toggleSongSelection(id: Long) {
        val current = selectedSongs.value.toMutableSet()
        if (current.contains(id)) current.remove(id)
        else current.add(id)
        selectedSongs.value = current
        
        if (current.isEmpty()) {
            isSelectionMode = false
            btnBatchEdit?.visibility = View.GONE
        } else {
            btnBatchEdit?.visibility = View.VISIBLE
        }
    }

    private fun showTrackInfo(song: Song, startEdit: Boolean = false) {
        TrackInfoBottomSheet.newInstance(song.id, startEdit).show(childFragmentManager, "track_info")
    }

    private fun showAddToPlaylistDialog(song: Song) {
        // Shared with Album details (fix list item UI 25).
        PlaylistPicker.show(this, viewModel, song)
    }

    override fun onResume() {
        super.onResume()
        if (etSearch?.text.isNullOrEmpty()) {
            viewModel.applyFilterAndSearch("")
        }
    }

    // The six-flow combine passes a type-erased Array<Any?>; every cast is a
    // checked `as?` against the known flow types, so keep the suppression in
    // one place instead of leaving warnings on the individual lines.
    @Suppress("UNCHECKED_CAST")
    private fun setupObservers() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(
                        viewModel.displayedSongs,
                        viewModel.currentPlayingSong,
                        viewModel.isPlaying,
                        viewModel.favoriteTrackIds,
                        viewModel.artworkRefreshSignatures,
                        selectedSongs
                    ) { args: Array<Any?> ->
                        withContext(Dispatchers.Default) {
                            val allSongs = args[0] as? List<Song> ?: emptyList()
                            val currentSong = args[1] as? Song
                            val isPlaying = args[2] as? Boolean ?: false
                            val favorites = args[3] as? Set<String> ?: emptySet()
                            val signatures = args[4] as? Map<String, Long> ?: emptyMap()
                            val selected = args[5] as? Set<Long> ?: emptySet()
                            val position = viewModel.currentPositionThrottled.value

                            val folderPath = arguments?.getString("folder_path")
                            val songs = if (folderPath != null) {
                                allSongs.filter { PathMatch.isUnder(it.path.lowercase(), folderPath.lowercase()) }
                            } else {
                                allSongs
                            }

                            songs.map { song ->
                                val normPath = PlatformUtils.normalizePath(song.path)
                                val isActive = song.id == currentSong?.id
                                TrackUiModel(
                                    song = song,
                                    isFavorite = favorites.contains(song.id.toString()),
                                    isActive = isActive,
                                    isPlaying = isActive && isPlaying,
                                    isSelected = selected.contains(song.id),
                                    progress = if (isActive && (song.duration > 0)) position.toFloat() / song.duration.toFloat() else 0f,
                                    artworkSignature = signatures[normPath] ?: signatures[song.id.toString()] ?: 0L
                                )
                            }
                        }
                    }.collectLatest { uiModels ->
                        currentTrackList = uiModels.map { it.song }
                        renderList(uiModels)

                        // Counters are translatable plurals (fix list item UI 11).
                        val selectedCount = selectedSongs.value.size
                        val query = viewModel.lastSearchQuery.trim()
                        tvHeaderSubtitle?.text = when {
                            isSelectionMode -> resources.getQuantityString(
                                R.plurals.tracks_selected_count, selectedCount, selectedCount
                            )
                            query.isNotEmpty() -> resources.getQuantityString(
                                R.plurals.search_match_count, uiModels.size, uiModels.size
                            )
                            else -> resources.getQuantityString(
                                R.plurals.tracks_count, uiModels.size, uiModels.size
                            )
                        }

                        updateEmptyState(uiModels.isEmpty(), query)
                    }
                }

                launch {
                    viewModel.currentPositionThrottled.collectLatest { position ->
                        val adapter = trackAdapter ?: return@collectLatest
                        val currentSong = viewModel.currentPlayingSong.value ?: return@collectLatest
                        if (currentSong.duration <= 0) return@collectLatest
                        val list = adapter.currentList
                        // Header rows carry a song too, so skip them here.
                        val index = list.indexOfFirst { it.song.id == currentSong.id && it.sectionHeader == null }
                        if (index in list.indices) {
                            val progress = position.toFloat() / currentSong.duration.toFloat()
                            adapter.notifyItemChanged(index, progress)
                        }
                    }
                }

                launch { viewModel.isLibraryLoading.collectLatest { isLoading -> 
                    swipeRefresh?.isRefreshing = isLoading
                    layoutShimmer?.visibility = if (isLoading) View.VISIBLE else View.GONE
                    rvTracks?.visibility = if (isLoading) View.GONE else View.VISIBLE
                    btnBatchEdit?.visibility = if (isLoading || !isSelectionMode) View.GONE else View.VISIBLE
                } }

            }
        }
    }


    /**
     * Two empty states: a real empty library (rescan) and a search with no
     * match (clear the query). Fix list item UI 7.
     */
    private fun updateEmptyState(isEmpty: Boolean, query: String) {
        val container = layoutEmptyState ?: return
        if (!isEmpty || viewModel.isLibraryLoading.value) {
            container.visibility = View.GONE
            return
        }
        container.visibility = View.VISIBLE
        val searching = query.isNotEmpty()
        view?.findViewById<TextView>(R.id.tvEmptyTitle)?.text = if (searching) {
            getString(R.string.no_tracks_match_query, query)
        } else {
            getString(R.string.no_songs_found)
        }
        // A search that finds nothing shows a search icon and a Clear button,
        // so the way back to the full list is on the same screen.
        view?.findViewById<ImageView>(R.id.ivEmptyIcon)?.setImageResource(
            if (searching) R.drawable.ic_search else R.drawable.ic_music_note_2
        )
        (btnEmptyAction as? MaterialButton)?.apply {
            text = getString(if (searching) R.string.clear_search else R.string.refresh)
            setIconResource(if (searching) R.drawable.ic_close else R.drawable.ic_refresh)
            setOnClickListener {
                if (searching) {
                    etSearch?.setText("")
                    viewModel.applyFilterAndSearch("")
                } else {
                    viewModel.forceScanMediaLibrary()
                }
            }
        }

        // The recovery copy is offered only on a real empty library with a copy.
        val recoveryCopies = if (searching) 0 else recoveryCopyCount()
        val showRecovery = com.music.myusiq.utils.RecoveryPrompt.shouldShow(
            isEmpty = true,
            searching = searching,
            copies = recoveryCopies,
        )
        view?.findViewById<TextView>(R.id.tvEmptyRecoveryHint)?.visibility =
            if (showRecovery) View.VISIBLE else View.GONE
        view?.findViewById<MaterialButton>(R.id.btnEmptyRecoverData)?.apply {
            visibility = if (showRecovery) View.VISIBLE else View.GONE
            setOnClickListener { openRecoveryScreen() }
        }
    }

    private fun setupSearch() {
        etSearch?.hint = getString(R.string.search)
        etSearch?.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                etSearch?.hint = null
            } else {
                if (etSearch?.text.isNullOrEmpty()) {
                    etSearch?.hint = getString(R.string.search)
                }
            }
        }
        
        etSearch?.setOnClickListener {
            etSearch?.hint = null
        }

        etSearch?.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                viewModel.applyFilterAndSearch(s.toString())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        etSearch?.setOnEditorActionListener { v, _, _ ->
            val query = v.text.toString()
            if (query.isNotBlank()) {
                viewModel.saveSearchQuery(query)
                // Hide keyboard on search action
                val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(v.windowToken, 0)
            }
            false
        }
    }

    /**
     * Keeps the current sort direction on the toolbar. Without it the order was
     * only visible inside the popup, which closes after every choice.
     */
    private fun updateSortArrow() {
        val arrow = ivSortDirection ?: return
        val descending = viewModel.currentSortDirection == PlaybackViewModel.SortDirection.DESCENDING
        arrow.setImageResource(if (descending) R.drawable.ic_arrow_downward else R.drawable.ic_arrow_upward)
        arrow.contentDescription = getString(
            if (descending) R.string.sort_direction_descending else R.string.sort_direction_ascending
        )
    }

    private fun showSortPopup() {
        val btnSort = btnSort ?: return
        val popupView = LayoutInflater.from(requireContext()).inflate(R.layout.layout_sort_popup, btnSort.parent as? ViewGroup, false)
        val width = (180 * resources.displayMetrics.density).toInt()
        val popupWindow = PopupWindow(
            popupView,
            width,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
            elevation = 10f
            overlapAnchor = false
        }

        var order = viewModel.trackSortOrder.value
        var direction = viewModel.trackSortDirection.value

        val btnAsc = popupView.findViewById<ImageView>(R.id.btnGlobalAsc)
        val btnDesc = popupView.findViewById<ImageView>(R.id.btnGlobalDesc)

        val btnSortName = popupView.findViewById<TextView>(R.id.btnSortName)
        val btnSortDate = popupView.findViewById<TextView>(R.id.btnSortDate)
        val btnSortSize = popupView.findViewById<TextView>(R.id.btnSortSize)
        val btnSortPopular = popupView.findViewById<TextView>(R.id.btnSortPopular)
        val btnSortArtist = popupView.findViewById<TextView>(R.id.btnSortArtist)
        val btnSortAlbum = popupView.findViewById<TextView>(R.id.btnSortAlbum)
        val btnSortRecentlyPlayed = popupView.findViewById<TextView>(R.id.btnSortRecentlyPlayed)
        val btnSortYearNewest = popupView.findViewById<TextView>(R.id.btnSortYearNewest)
        val btnSortYearOldest = popupView.findViewById<TextView>(R.id.btnSortYearOldest)
        val btnSortGenre = popupView.findViewById<TextView>(R.id.btnSortGenre)

        fun updateUI() {
            styleDirectionButton(btnAsc, direction == PlaybackViewModel.SortDirection.ASCENDING)
            styleDirectionButton(btnDesc, direction == PlaybackViewModel.SortDirection.DESCENDING)

            // One row is checked at a time: a grouped choice checks its own row,
            // a flat choice checks the order row.
            val flat = grouping == TrackGrouping.NONE
            fun rowFor(mode: TrackGrouping, flatOrder: PlaybackViewModel.TrackSortOrder) =
                if (flat) order == flatOrder else grouping == mode

            styleSortOptionItem(btnSortName, flat && order == PlaybackViewModel.TrackSortOrder.ALPHABETICAL)
            styleSortOptionItem(btnSortDate, flat && order == PlaybackViewModel.TrackSortOrder.LAST_ADDED)
            styleSortOptionItem(btnSortSize, flat && order == PlaybackViewModel.TrackSortOrder.SIZE)
            styleSortOptionItem(btnSortPopular, flat && order == PlaybackViewModel.TrackSortOrder.MOST_POPULAR)
            styleSortOptionItem(btnSortRecentlyPlayed, flat && order == PlaybackViewModel.TrackSortOrder.RECENTLY_PLAYED)
            styleSortOptionItem(btnSortArtist, rowFor(TrackGrouping.ARTIST, PlaybackViewModel.TrackSortOrder.ARTIST))
            styleSortOptionItem(btnSortAlbum, rowFor(TrackGrouping.ALBUM, PlaybackViewModel.TrackSortOrder.ALBUM))
            // One year row: the arrow buttons decide newest or oldest first.
            styleSortOptionItem(btnSortYearNewest, rowFor(TrackGrouping.YEAR, PlaybackViewModel.TrackSortOrder.YEAR_NEWEST))
            btnSortYearOldest.visibility = View.GONE
            styleSortOptionItem(btnSortGenre, rowFor(TrackGrouping.GENRE, PlaybackViewModel.TrackSortOrder.GENRE))
        }

        updateUI()

        btnAsc.setOnClickListener {
            direction = PlaybackViewModel.SortDirection.ASCENDING
            if (grouping == TrackGrouping.YEAR) order = PlaybackViewModel.TrackSortOrder.YEAR_OLDEST
            updateUI()
            viewModel.sortTracks(order, direction)
            onDirectionChanged(direction)
        }

        btnDesc.setOnClickListener {
            direction = PlaybackViewModel.SortDirection.DESCENDING
            if (grouping == TrackGrouping.YEAR) order = PlaybackViewModel.TrackSortOrder.YEAR_NEWEST
            updateUI()
            viewModel.sortTracks(order, direction)
            onDirectionChanged(direction)
        }

        btnSortName.setOnClickListener {
            order = PlaybackViewModel.TrackSortOrder.ALPHABETICAL
            setGrouping(TrackGrouping.NONE)
            viewModel.sortTracks(order, direction)
            popupWindow.dismiss()
        }
        btnSortDate.setOnClickListener {
            order = PlaybackViewModel.TrackSortOrder.LAST_ADDED
            setGrouping(TrackGrouping.NONE)
            viewModel.sortTracks(order, direction)
            popupWindow.dismiss()
        }
        btnSortSize.setOnClickListener {
            order = PlaybackViewModel.TrackSortOrder.SIZE
            setGrouping(TrackGrouping.NONE)
            viewModel.sortTracks(order, direction)
            popupWindow.dismiss()
        }
        btnSortPopular.setOnClickListener {
            order = PlaybackViewModel.TrackSortOrder.MOST_POPULAR
            setGrouping(TrackGrouping.NONE)
            viewModel.sortTracks(order, direction)
            popupWindow.dismiss()
        }
        btnSortRecentlyPlayed.setOnClickListener {
            order = PlaybackViewModel.TrackSortOrder.RECENTLY_PLAYED
            setGrouping(TrackGrouping.NONE)
            viewModel.sortTracks(order, direction)
            popupWindow.dismiss()
        }
        btnSortArtist.setOnClickListener {
            order = PlaybackViewModel.TrackSortOrder.ARTIST
            setGrouping(TrackGrouping.ARTIST)
            viewModel.sortTracks(order, direction)
            popupWindow.dismiss()
        }
        btnSortAlbum.setOnClickListener {
            order = PlaybackViewModel.TrackSortOrder.ALBUM
            setGrouping(TrackGrouping.ALBUM)
            viewModel.sortTracks(order, direction)
            popupWindow.dismiss()
        }
        // The year pairs carry their own direction: newest first and oldest
        // first are two separate choices, so the arrow buttons do not fight them.
        btnSortYearNewest.setOnClickListener {
            // Year starts with the newest first; the arrow flips it to oldest.
            direction = PlaybackViewModel.SortDirection.DESCENDING
            order = PlaybackViewModel.TrackSortOrder.YEAR_NEWEST
            setGrouping(TrackGrouping.YEAR)
            viewModel.sortTracks(order, direction)
            onDirectionChanged(direction)
            popupWindow.dismiss()
        }
        btnSortYearOldest.setOnClickListener {
            // Kept for older layouts; the row is hidden, the arrow sets this.
            direction = PlaybackViewModel.SortDirection.ASCENDING
            order = PlaybackViewModel.TrackSortOrder.YEAR_OLDEST
            setGrouping(TrackGrouping.YEAR)
            viewModel.sortTracks(order, direction)
            onDirectionChanged(direction)
            popupWindow.dismiss()
        }
        btnSortGenre.setOnClickListener {
            order = PlaybackViewModel.TrackSortOrder.GENRE
            setGrouping(TrackGrouping.GENRE)
            viewModel.sortTracks(order, direction)
            popupWindow.dismiss()
        }

        popupWindow.showAsDropDown(btnSort, 0, 10, Gravity.END)
    }

    private fun styleSortOptionItem(textView: TextView, isSelected: Boolean) {
        val context = textView.context
        if (isSelected) {
            val primaryColor = ThemeUtils.getThemeColor(context, android.R.attr.colorPrimary)
            val secondaryContainer = ThemeUtils.getThemeColor(context, com.google.android.material.R.attr.colorSecondaryContainer)

            textView.setTextColor(primaryColor)
            textView.setTypeface(null, Typeface.BOLD)

            val checkDrawable = ContextCompat.getDrawable(context, R.drawable.ic_check)?.mutate()
            checkDrawable?.setTint(primaryColor)
            textView.setCompoundDrawablesWithIntrinsicBounds(null, null, checkDrawable, null)

            val shape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * context.resources.displayMetrics.density
                setColor(secondaryContainer)
            }
            textView.background = shape
        } else {
            val onSurfaceColor = ThemeUtils.getThemeColor(context, com.google.android.material.R.attr.colorOnSurface)
            textView.setTextColor(onSurfaceColor)
            textView.setTypeface(null, Typeface.NORMAL)
            textView.setCompoundDrawablesWithIntrinsicBounds(null, null, null, null)
            textView.background = null
        }
    }

    private fun styleDirectionButton(button: ImageView, isActive: Boolean) {
        val context = button.context
        if (isActive) {
            val primaryContainer = ThemeUtils.getThemeColor(context, com.google.android.material.R.attr.colorPrimaryContainer)
            val onPrimaryContainer = ThemeUtils.getThemeColor(context, com.google.android.material.R.attr.colorOnPrimaryContainer)
            button.alpha = 1.0f
            button.backgroundTintList = ColorStateList.valueOf(primaryContainer)
            button.imageTintList = ColorStateList.valueOf(onPrimaryContainer)
        } else {
            val onSurface = ThemeUtils.getThemeColor(context, com.google.android.material.R.attr.colorOnSurface)
            button.alpha = 0.4f
            button.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            button.imageTintList = ColorStateList.valueOf(onSurface)
        }
    }

    /** Opens the Backup & Maintenance screen, where the recovery copies live. */
    private fun openRecoveryScreen() {
        val fragment = MaintenanceSettingsFragment()
        parentFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.slide_in_right, R.anim.slide_out_left, R.anim.slide_in_left, R.anim.slide_out_right)
            .add(R.id.navHostFragment, fragment)
            .hide(this)
            .addToBackStack(null)
            .commit()
    }

    /** The number of database copies kept for recovery, read once per view. */
    private fun recoveryCopyCount(): Int {
        recoveryCopyCount?.let { return it }
        val count = runCatching {
            com.music.myusiq.DatabaseProvider.recoveryCopies(requireContext()).size
        }.getOrDefault(0)
        recoveryCopyCount = count
        return count
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // The multi-select state is not in the view model, so a rotation would
        // clear the action bar and the ticks without this.
        outState.putString(
            STATE_SELECTION,
            com.music.myusiq.utils.SelectionSnapshot(isSelectionMode, selectedSongs.value).encode(),
        )
    }

    override fun onDestroyView() {
        recoveryCopyCount = null
        rvTracks = null
        etSearch = null
        layoutEmptyState = null
        btnEmptyAction = null
        swipeRefresh = null
        tvHeaderTitle = null
        tvHeaderSubtitle = null
        btnSort = null
        ivSortDirection = null
        btnBatchEdit = null
        fabShuffleAll = null
        fabGoToTop = null
        layoutShimmer = null
        chipRow = null
        chipRowScroll = null
        tvStickyGroup = null
        tvStickyCount = null
        groupAnchors = IntArray(0)
        groupHeaders = emptyList()
        lastGroupSignature = ""
        trackAdapter = null
        super.onDestroyView()
    }
}
