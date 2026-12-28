package com.music.myusiq.ui

import android.content.ContentUris
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.transition.TransitionInflater
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import com.music.myusiq.R
import com.music.myusiq.domain.models.Song
import com.music.myusiq.ui.adapters.TrackAdapter
import com.music.myusiq.ui.adapters.TrackUiModel
import com.music.myusiq.ui.components.TrackInfoBottomSheet
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.AlbumUtils
import com.music.myusiq.utils.ArtworkUtils
import com.music.myusiq.utils.PlatformUtils
import kotlinx.coroutines.launch
import java.io.File

class AlbumDetailsFragment : Fragment(R.layout.fragment_tracks) {
    private val viewModel: PlaybackViewModel by activityViewModels()
    private lateinit var trackAdapter: TrackAdapter
    private var favoriteTrackIds: Set<String> = emptySet()
    private var currentAlbumSongs: List<Song> = emptyList()
    private var headerSongId: Long? = null
    /** Content-aware signature of the header cover; changes when the file is rewritten. */
    private var headerArtSignature: String = ""

    companion object {
        const val ARG_ALBUM_NAME = "album_name"
        const val ARG_ALBUM_KEY = "album_key"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val transition = TransitionInflater.from(requireContext())
            .inflateTransition(android.R.transition.move)
        sharedElementEnterTransition = transition
        sharedElementReturnTransition = transition
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        postponeEnterTransition()

        // Always end the postponed transition, even with no album argument,
        // so the screen cannot stay blank (fix list item UI 26).
        val albumName = arguments?.getString(ARG_ALBUM_NAME)
        if (albumName.isNullOrBlank()) {
            startPostponedEnterTransition()
            return
        }
        val hasFullKey = arguments?.containsKey(ARG_ALBUM_KEY) == true
        val albumKey = arguments?.getString(ARG_ALBUM_KEY)?.takeIf { it.isNotBlank() }
        val transitionName = arguments?.getString("transition_name")

        val ivHeaderArt = view.findViewById<ImageView?>(R.id.ivHeaderArt)
        ivHeaderArt?.visibility = View.VISIBLE
        view.findViewById<TextView?>(R.id.tvHeaderTitle)?.text = albumName

        // Hide unused elements on details page. Landscape layouts may omit
        // some of them, so every lookup stays null-safe.
        view.findViewById<View?>(R.id.layoutShimmer)?.visibility = View.GONE
        view.findViewById<View?>(R.id.appBarLayout)?.visibility = View.GONE
        view.findViewById<View?>(R.id.btnSort)?.visibility = View.GONE
        view.findViewById<View?>(R.id.btnBatchEdit)?.visibility = View.GONE
        view.findViewById<View?>(R.id.btnShowAllMood)?.visibility = View.GONE

        // Back affordance (hero overlay) — the layout is shared with the Tracks tab,
        // where this button stays hidden
        view.findViewById<com.google.android.material.button.MaterialButton?>(R.id.btnDetailBack)?.apply {
            visibility = View.VISIBLE
            setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        }

        if (transitionName != null) {
            ivHeaderArt?.transitionName = transitionName
        }

        val rv = view.findViewById<RecyclerView>(R.id.rvTracks)
        trackAdapter = TrackAdapter(
            isQueueMode = false,
            onTrackClicked = { _, imageView, position ->
                val list = trackAdapter.currentList.map { it.song }
                if (position in list.indices) {
                    (activity as? MainActivity)?.playFromView(list, position, imageView)
                }
            },
            onOptionSelected = { song, optionId ->
                when (optionId) {
                    R.id.action_play_next -> viewModel.insertIntoQueueNext(song)
                    R.id.action_add_to_queue -> viewModel.appendToQueue(song)
                    R.id.action_start_radio -> viewModel.playMoreLikeThis(song)
                    R.id.action_add_to_playlist -> showAddToPlaylistDialog(song)
                    R.id.action_make_ringtone -> viewModel.setAsRingtone(requireContext(), song)
                    R.id.action_trim_audio -> navigateToTrimmer(song)
                    R.id.action_delete -> viewModel.deleteTrackFromStorage(requireContext(), song)
                    R.id.action_edit_tags -> showTrackInfo(song, startEdit = true)
                    R.id.action_track_info -> showTrackInfo(song, startEdit = false)
                }
            }
        )
        rv.adapter = trackAdapter
        rv.layoutManager = LinearLayoutManager(requireContext())

        view.findViewById<View?>(R.id.fabShuffleAll)?.setOnClickListener {
            val list = trackAdapter.currentList.map { it.song }
            if (list.isNotEmpty()) {
                viewModel.shuffleAllTracks(list)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.songsLibrary.collect { allSongs ->
                        currentAlbumSongs = allSongs.filter { song ->
                            if (hasFullKey && albumKey != null) {
                                AlbumUtils.getGroupingKey(song.album, song.albumArtist)
                                    .equals(albumKey, ignoreCase = true)
                            } else {
                                AlbumUtils.getGroupingKey(song.album)
                                    .equals(albumName, ignoreCase = true)
                            }
                        }
                        updateAdapterItems()
                        view?.findViewById<TextView?>(R.id.tvHeaderSubtitle)?.text = resources.getQuantityString(
                            R.plurals.number_of_tracks, currentAlbumSongs.size, currentAlbumSongs.size
                        )

                        // Load header art through the shared artwork resolver so
                        // cached, custom and hash-id/SAF artwork all work.
                        refreshHeaderArt()
                    }
                }

                launch {
                    viewModel.favoriteTrackIds.collect { ids ->
                        favoriteTrackIds = ids
                        updateAdapterItems()
                    }
                }

                launch { viewModel.currentPlayingSong.collect { updateAdapterItems() } }
                launch { viewModel.isPlaying.collect { updateAdapterItems() } }
                launch {
                    viewModel.artworkRefreshSignatures.collect {
                        updateAdapterItems()
                        // The cover file is replaced in place after a fix, so
                        // reload the header art even though the song id is unchanged.
                        refreshHeaderArt()
                    }
                }
                launch { viewModel.currentPosition.collect { updateProgressOnly() } }
            }
        }
    }

    /** Loads the album header cover when the song or its artwork file changed. */
    private fun refreshHeaderArt() {
        if (!isAdded) return
        val ivHeaderArt = view?.findViewById<ImageView?>(R.id.ivHeaderArt)
        val firstSong = currentAlbumSongs.firstOrNull()
        if (firstSong == null) {
            ivHeaderArt?.imageTintList = null
            ivHeaderArt?.setImageResource(R.drawable.ic_music_note_2)
            startPostponedEnterTransition()
            return
        }
        val ctx = context?.applicationContext ?: return
        val signatures = viewModel.artworkRefreshSignatures.value
        val normPath = PlatformUtils.normalizePath(firstSong.path)
        val stamp = signatures[normPath] ?: signatures[firstSong.id.toString()]
            ?: ArtworkUtils.refreshStampFor(firstSong.path, firstSong.id)
        viewLifecycleOwner.lifecycleScope.launch {
            // Resolve/extract the cover away from the main thread, then apply
            // only if this album header is still the current request.
            val (artSignature, model) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val cached = ArtworkUtils.getArtworkFile(
                    ctx, firstSong.id, firstSong.path, firstSong.album, firstSong.albumArtist,
                )
                val sig = ArtworkUtils.artworkSignature(cached, stamp)
                val mdl: Any = cached
                    ?: firstSong.path.takeIf { it.startsWith("content://") }?.let { Uri.parse(it) }
                    ?: if (firstSong.albumId > 0L) {
                        ContentUris.withAppendedId(
                            Uri.parse("content://media/external/audio/albumart"),
                            firstSong.albumId,
                        )
                    } else {
                        File(firstSong.path).takeIf { it.exists() }
                            ?: ContentUris.withAppendedId(
                                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                firstSong.id,
                            )
                    }
                sig to mdl
            }
            if (!isAdded) return@launch
            if (firstSong.id != headerSongId || artSignature != headerArtSignature) {
                headerSongId = firstSong.id
                headerArtSignature = artSignature
                if (ivHeaderArt != null) {
                    ivHeaderArt.imageTintList = null
                    Glide.with(this@AlbumDetailsFragment)
                        .asBitmap()
                        .load(model)
                        .signature(ObjectKey(artSignature))
                        .placeholder(R.drawable.ic_music_note_2)
                        .error(R.drawable.ic_music_note_2)
                        .into(ivHeaderArt)
                }
                startPostponedEnterTransition()
            }
        }
    }

    private fun updateProgressOnly() {
        if (!isAdded || !::trackAdapter.isInitialized) return
        val current = viewModel.currentPlayingSong.value ?: return
        if (current.duration <= 0) return
        val models = trackAdapter.currentList
        val index = models.indexOfFirst { it.song.id == current.id }
        if (index == -1) return
        val progress = (viewModel.currentPosition.value.toFloat() / current.duration.toFloat()).coerceIn(0f, 1f)
        trackAdapter.notifyItemChanged(index, progress)
    }

    private fun showTrackInfo(song: Song, startEdit: Boolean = false) {
        TrackInfoBottomSheet.newInstance(song.id, startEdit).show(childFragmentManager, "track_info")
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

    private fun showAddToPlaylistDialog(song: Song) {
        // Shared with the Tracks tab (fix list item UI 25).
        PlaylistPicker.show(this, viewModel, song)
    }

    private fun updateAdapterItems() {
        val currentSong = viewModel.currentPlayingSong.value
        val isPlaying = viewModel.isPlaying.value
        val signatures = viewModel.artworkRefreshSignatures.value
        val position = viewModel.currentPosition.value

        val uiModels = currentAlbumSongs.map { song ->
            val normPath = PlatformUtils.normalizePath(song.path)
            val isActive = song.id == currentSong?.id
            TrackUiModel(
                song = song,
                isFavorite = favoriteTrackIds.contains(song.id.toString()),
                isActive = isActive,
                isPlaying = (isActive && isPlaying),
                progress = if (isActive && song.duration > 0) {
                    (position.toFloat() / song.duration.toFloat()).coerceIn(0f, 1f)
                } else 0f,
                artworkSignature = signatures[normPath] ?: signatures[song.id.toString()] ?: 0L
            )
        }
        trackAdapter.submitList(uiModels)

        // A rescan can leave an album with no tracks (fix list item UI 26).
        view?.findViewById<View?>(R.id.layoutEmptyState)?.visibility =
            if (uiModels.isEmpty()) View.VISIBLE else View.GONE
        view?.findViewById<TextView?>(R.id.tvEmptyTitle)?.setText(R.string.no_tracks_in_album)
        view?.findViewById<View?>(R.id.btnEmptyAction)?.visibility = View.GONE

        // Keep the A–Z rail consistent with the list size (hidden on tiny lists)
        val letters = currentAlbumSongs.mapNotNull { s ->
            val t = s.title.trim(); if (t.isNotEmpty() && t.first().isLetter()) t.first().uppercaseChar() else '#'
        }.toSet()
        view?.findViewById<com.music.myusiq.ui.components.AlphabetIndexBar>(R.id.alphabetIndexBar)
            ?.updateActivePositions(letters.associateWith { 0 })
    }
}
