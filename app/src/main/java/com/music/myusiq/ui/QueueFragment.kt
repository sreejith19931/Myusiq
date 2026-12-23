package com.music.myusiq.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import com.music.myusiq.utils.AppLog as Log
import android.view.View
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import com.music.myusiq.domain.models.Song
import com.music.myusiq.utils.*
import com.music.myusiq.ui.*
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.ui.adapters.TrackAdapter
import com.music.myusiq.ui.adapters.TrackUiModel
import com.music.myusiq.R

class QueueFragment : Fragment(R.layout.fragment_queue) {
    private val viewModel: PlaybackViewModel by activityViewModels()
    private lateinit var rvQueue: RecyclerView
    private lateinit var tvEmptyQueue: TextView
    private lateinit var llEmptyQueueContainer: View
    private var pendingRemovalIndex = RecyclerView.NO_POSITION
    private var pendingRemovalSongId: String? = null
    private var undoSnackbar: Snackbar? = null
    private var isViewDestroyed = false
    private lateinit var queueAdapter: TrackAdapter
    private lateinit var tvHeaderSubtitle: TextView
    private var lastProgressShown = -1f
    private var favoriteTrackIds: Set<String> = emptySet()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        isViewDestroyed = false
        rvQueue = view.findViewById(R.id.rvQueue)
        tvEmptyQueue = view.findViewById(R.id.tvEmptyQueue)
        llEmptyQueueContainer = view.findViewById(R.id.llEmptyQueueContainer)
        // The button exists in both layouts now. The safe call keeps an older
        // or reworked layout from crashing the tab on rotate.
        view.findViewById<View?>(R.id.btnQueueEmptyAction)?.setOnClickListener {
            viewModel.navigateToTab(R.id.dest_tracks)
        }
        rvQueue.layoutManager = SafeLinearLayoutManager(requireContext())
        
        val header = view.findViewById<View?>(R.id.queueHeader)
        header?.findViewById<TextView>(R.id.tvHeaderTitle)?.text = getString(R.string.nav_queue)
        val subtitle = header?.findViewById<TextView>(R.id.tvHeaderSubtitle)
        tvHeaderSubtitle = if (subtitle != null) {
            subtitle
        } else {
            // Fallback or handle missing subtitle in some layouts
            TextView(requireContext()) 
        }

        queueAdapter = TrackAdapter(
            isQueueMode = true,
            onTrackClicked = { selectedSong, imageView, _ ->
                val completeQueue = viewModel.currentQueue.value
                val clickedIndex = completeQueue.indexOfFirst { it.id == selectedSong.id }
                if (clickedIndex != -1) {
                    (activity as? MainActivity)?.playFromView(completeQueue, clickedIndex, imageView, shouldExpand = false)
                }
            },
            // The row menu's Remove goes through the same queue path as a swipe.
            onQueueRemove = { song ->
                val index = viewModel.currentQueue.value.indexOfFirst { it.id == song.id }
                if (index != -1) {
                    clearPendingRemoval()
                    viewModel.deleteTrackFromQueue(index)
                    updateQueueDisplay()
                }
            },
            // Trim Audio is reachable from the queue as well as the track lists.
            onOptionSelected = { song, id ->
                if (id == R.id.action_trim_audio) navigateToTrimmer(song)
            }
        )


        
        rvQueue.adapter = queueAdapter
        (rvQueue.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.currentSongIndex.collect { updateQueueDisplay() } }
                launch { viewModel.currentQueue.collect { updateQueueDisplay() } }
                launch { viewModel.isPlaying.collect { updateQueueDisplay() } }
                launch { viewModel.artworkRefreshSignatures.collect { updateQueueDisplay() } }
                // A position tick changes one row only. Rebuilding the whole
                // list here made the queue flicker and scroll while a song
                // played.
                launch { viewModel.currentPosition.collect { updateQueueProgressOnly() } }
                launch { 
                    viewModel.favoriteTrackIds.collect { ids ->
                        favoriteTrackIds = ids
                        updateQueueDisplay()
                    }
                }
            }
        }
        
        setupQueueTouchActions()
    }

    private fun navigateToTrimmer(song: com.music.myusiq.domain.models.Song) {
        val fragment = AudioTrimmerFragment().apply {
            arguments = android.os.Bundle().apply {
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

    override fun onResume() {
        super.onResume()
        updateQueueDisplay()
    }

    override fun onDestroyView() {
        // M28: the snackbar and its callbacks outlive the view. Mark the view
        // gone first, clear any pending removal, then dismiss.
        isViewDestroyed = true
        clearPendingRemoval()
        undoSnackbar?.dismiss()
        undoSnackbar = null
        if (::rvQueue.isInitialized) {
            rvQueue.adapter = null
        }
        if (::queueAdapter.isInitialized) {
            queueAdapter.onOrderChangedListener = null
        }
        super.onDestroyView()
    }

    @SuppressLint("SetTextI18n")
    private var queueWasEmpty = true

    private fun updateQueueDisplay() {
        if (!isAdded || isViewDestroyed || view == null ||
            !::rvQueue.isInitialized || !::queueAdapter.isInitialized
        ) return
        val completeQueue = viewModel.currentQueue.value
        val currentIndex = viewModel.currentSongIndex.value
        val isPlaying = viewModel.isPlaying.value
        val signatures = viewModel.artworkRefreshSignatures.value
        val position = viewModel.currentPosition.value

        if (completeQueue.isEmpty()) {
            rvQueue.viewVisibility(isVisible = false)
            // The empty state lives inside a container that used to stay gone,
            // so an empty queue showed a blank page.
            llEmptyQueueContainer.viewVisibility(isVisible = true)
            tvEmptyQueue.viewVisibility(isVisible = true)
            tvHeaderSubtitle.text = getString(R.string.queue_empty)
            queueWasEmpty = true
            clearPendingRemoval()
        } else {
            // Re-resolve the hidden row by song id if the queue changed under
            // the Undo snackbar.
            if (pendingRemovalIndex != RecyclerView.NO_POSITION) {
                val found = completeQueue.indexOfFirst { it.id.toString() == pendingRemovalSongId }
                if (found == -1) clearPendingRemoval() else pendingRemovalIndex = found
            }
            // Play the fall-in stagger only when the queue transitions from empty
            // to populated (first bind on opening the screen).
            if (queueWasEmpty) {
                rvQueue.scheduleLayoutAnimation()
                // Open on the current track (with the previous row peeking above),
                // not at the top of the played history
                if (currentIndex > 0) {
                    rvQueue.post {
                        (rvQueue.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)
                            ?.scrollToPositionWithOffset(currentIndex - 1, 0)
                    }
                }
            }
            queueWasEmpty = false
            rvQueue.viewVisibility(isVisible = true)
            llEmptyQueueContainer.viewVisibility(isVisible = false)
            tvEmptyQueue.viewVisibility(isVisible = false)
            if (currentIndex == -1) {
                tvHeaderSubtitle.text = resources.getQuantityString(
                    R.plurals.queue_tracks_count,
                    completeQueue.size,
                    completeQueue.size,
                )
            } else {
                tvHeaderSubtitle.text = getString(
                    R.string.queue_header_track_of,
                    currentIndex + 1,
                    completeQueue.size,
                )
            }
            
            val uiModels = completeQueue.mapIndexedNotNull { index, song ->
                // A swiped row stays hidden until the Undo window ends, so the
                // list still matches the model while the snackbar is up.
                if (index == pendingRemovalIndex) return@mapIndexedNotNull null
                val normPath = PlatformUtils.normalizePath(song.path)
                val isActive = index == currentIndex
                TrackUiModel(
                    song = song,
                    isFavorite = favoriteTrackIds.contains(song.id.toString()),
                    isActive = isActive,
                    isPast = index < currentIndex,
                    isPlaying = (isActive && isPlaying),
                    progress = if (isActive && (song.duration > 0)) position.toFloat() / song.duration.toFloat() else 0f,
                    artworkSignature = signatures[normPath] ?: signatures[song.id.toString()] ?: 0L
                )
            }
            
            queueAdapter.submitList(uiModels)
            // A full submit sends the real progress values, so the cheap path
            // starts again from the current position.
            lastProgressShown = -1f
        }
    }


    /**
     * Rebinds the current row with the new progress and nothing else. The row
     * payload is a Float, which the adapter turns into one guideline move.
     */
    /** Maps the hidden-row adapter list back to the full queue positions. */
    private fun adapterToQueuePosition(adapterPosition: Int): Int =
        if (pendingRemovalIndex != RecyclerView.NO_POSITION && adapterPosition >= pendingRemovalIndex) {
            adapterPosition + 1
        } else {
            adapterPosition
        }

    /** Maps a full queue position to its visible adapter row, or null if hidden. */
    private fun queueToAdapterPosition(queueIndex: Int): Int? = when {
        queueIndex < 0 -> null
        pendingRemovalIndex == RecyclerView.NO_POSITION -> queueIndex
        queueIndex == pendingRemovalIndex -> null
        queueIndex > pendingRemovalIndex -> queueIndex - 1
        else -> queueIndex
    }

    private fun clearPendingRemoval() {
        pendingRemovalIndex = RecyclerView.NO_POSITION
        pendingRemovalSongId = null
    }

    private fun resolvePendingRemovalIndex(): Int {
        val queue = viewModel.currentQueue.value
        val id = pendingRemovalSongId
        if (id != null) {
            val found = queue.indexOfFirst { it.id.toString() == id }
            if (found != -1) return found
        }
        return if (pendingRemovalIndex in queue.indices) pendingRemovalIndex else RecyclerView.NO_POSITION
    }

    private fun updateQueueProgressOnly() {
        if (!isAdded || !::queueAdapter.isInitialized) return
        val models = queueAdapter.currentList
        if (models.isEmpty()) return
        val adapterIndex = queueToAdapterPosition(viewModel.currentSongIndex.value) ?: return
        if (adapterIndex !in models.indices) {
            updateQueueDisplay()
            return
        }
        val duration = models[adapterIndex].song.duration
        val progress = if (duration > 0) {
            (viewModel.currentPosition.value.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        // Only a visible move is worth a rebind (half a percent of the track).
        if (lastProgressShown >= 0f && kotlin.math.abs(progress - lastProgressShown) < 0.005f) return
        lastProgressShown = progress
        queueAdapter.notifyItemChanged(adapterIndex, progress)
    }

    private fun setupQueueTouchActions() {
        // One swipe direction only: a two-way swipe deleted on any accidental
        // horizontal gesture.
        val swipeAndDragHandler = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            ItemTouchHelper.LEFT,
        ) {
            private var dragFromPosition = RecyclerView.NO_POSITION
            private var dragToPosition = RecyclerView.NO_POSITION

            override fun isLongPressDragEnabled(): Boolean =
                pendingRemovalIndex == RecyclerView.NO_POSITION

            override fun onMove(
                rv: RecyclerView,
                vh: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                if (pendingRemovalIndex != RecyclerView.NO_POSITION) return false
                val fromAdapter = vh.bindingAdapterPosition
                val toAdapter = target.bindingAdapterPosition
                if (fromAdapter == RecyclerView.NO_POSITION || toAdapter == RecyclerView.NO_POSITION) return false
                val fromPos = adapterToQueuePosition(fromAdapter)
                val toPos = adapterToQueuePosition(toAdapter)
                val queueSize = viewModel.currentQueue.value.size
                if (fromPos !in 0 until queueSize || toPos !in 0 until queueSize) return false

                if (dragFromPosition == RecyclerView.NO_POSITION) {
                    dragFromPosition = fromPos
                }
                dragToPosition = toPos
                viewModel.moveTrackInQueue(fromPos, toPos)
                return true
            }


            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val adapterPosition = viewHolder.bindingAdapterPosition
                val currentList = queueAdapter.currentList
                if (adapterPosition == RecyclerView.NO_POSITION || adapterPosition !in currentList.indices) {
                    updateQueueDisplay()
                    return
                }
                val completeQueue = viewModel.currentQueue.value
                val queuePosition = adapterToQueuePosition(adapterPosition)
                if (queuePosition !in completeQueue.indices) {
                    updateQueueDisplay()
                    return
                }
                if (pendingRemovalIndex != RecyclerView.NO_POSITION) {
                    // Finish the earlier removal before a new one can start, so
                    // only one row is ever in the undo window.
                    val previous = resolvePendingRemovalIndex()
                    clearPendingRemoval()
                    if (previous != RecyclerView.NO_POSITION) viewModel.deleteTrackFromQueue(previous)
                    updateQueueDisplay()
                    return
                }
                // The row is hidden now, but the queue is only changed when the
                // undo window ends. Keep the song id so a queue change cannot
                // make the positional index delete a different track.
                pendingRemovalIndex = queuePosition
                pendingRemovalSongId = completeQueue[queuePosition].id.toString()
                updateQueueDisplay()
                val snackbar = Snackbar.make(
                    requireView(),
                    getString(R.string.queue_removed),
                    Snackbar.LENGTH_LONG,
                )
                undoSnackbar?.dismiss()
                undoSnackbar = snackbar
                snackbar.setAction(R.string.queue_undo) {
                    if (!isViewDestroyed) {
                        clearPendingRemoval()
                        updateQueueDisplay()
                    }
                }
                snackbar.addCallback(object : Snackbar.Callback() {
                    override fun onDismissed(transientBottomBar: Snackbar?, event: Int) {
                        if (undoSnackbar === transientBottomBar) undoSnackbar = null
                        if (isViewDestroyed || !isAdded) return
                        if (event == DISMISS_EVENT_ACTION) return
                        val index = resolvePendingRemovalIndex()
                        clearPendingRemoval()
                        if (index != RecyclerView.NO_POSITION) {
                            viewModel.deleteTrackFromQueue(index)
                        }
                        updateQueueDisplay()
                    }
                })
                snackbar.show()
            }

            override fun clearView(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ) {
                super.clearView(recyclerView, viewHolder)
                val finalFrom = dragFromPosition
                val finalTo = dragToPosition
                dragFromPosition = RecyclerView.NO_POSITION
                dragToPosition = RecyclerView.NO_POSITION

                if (finalFrom != RecyclerView.NO_POSITION && finalTo != RecyclerView.NO_POSITION && finalFrom != finalTo) {
                    viewModel.reorderQueueTracks(finalFrom, finalTo)
                }
            }

        }
        val itemTouchHelper = ItemTouchHelper(swipeAndDragHandler)
        itemTouchHelper.attachToRecyclerView(rvQueue)
    }

    private fun View.viewVisibility(isVisible: Boolean) {
        this.visibility = if (isVisible) View.VISIBLE else View.GONE
    }

    private class SafeLinearLayoutManager(context: Context) : LinearLayoutManager(context) {
        override fun onLayoutChildren(recycler: RecyclerView.Recycler?, state: RecyclerView.State?) {
            try {
                super.onLayoutChildren(recycler, state)
            } catch (e: IndexOutOfBoundsException) {
                Log.e("SafeLayoutManager", "IndexOutOfBoundsException in RecyclerView layout", e)
            }
        }
    }
}
