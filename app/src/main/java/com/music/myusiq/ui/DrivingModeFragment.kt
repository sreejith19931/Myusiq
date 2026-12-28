package com.music.myusiq.ui

import android.content.ContentUris
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.net.toUri
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import com.google.android.material.button.MaterialButton
import com.google.android.material.floatingactionbutton.FloatingActionButton
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.ArtworkUtils
import com.music.myusiq.R
import java.io.File

class DrivingModeFragment : Fragment(R.layout.fragment_driving_mode) {
    private val viewModel: PlaybackViewModel by activityViewModels()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // A driving screen must not turn off while the track plays.
        view.keepScreenOn = true

        val ivArt = view.findViewById<ImageView>(R.id.ivDrivingArt)
        val tvTitle = view.findViewById<TextView>(R.id.tvDrivingTitle)
        val tvArtist = view.findViewById<TextView>(R.id.tvDrivingArtist)
        val btnPrev = view.findViewById<MaterialButton>(R.id.btnDrivingPrev)
        val btnPlayPause = view.findViewById<FloatingActionButton>(R.id.btnDrivingPlayPause)
        val btnNext = view.findViewById<MaterialButton>(R.id.btnDrivingNext)
        val btnExit = view.findViewById<MaterialButton>(R.id.btnExitDriving)
        val tvElapsed = view.findViewById<TextView>(R.id.tvDrivingTimeElapsed)
        val tvTotal = view.findViewById<TextView>(R.id.tvDrivingTimeTotal)
        val progress = view.findViewById<android.widget.ProgressBar>(R.id.progressDriving)
        val btnOpenLibrary = view.findViewById<MaterialButton>(R.id.btnDrivingOpenLibrary)

        // Huge tap zones over the artwork: left = previous, right = next
        view.findViewById<View>(R.id.viewTapPrev).setOnClickListener { viewModel.playPreviousSong() }
        view.findViewById<View>(R.id.viewTapNext).setOnClickListener { viewModel.playNextSong() }

        btnPlayPause.setOnClickListener { viewModel.togglePlayPause() }
        btnPrev.setOnClickListener { viewModel.playPreviousSong() }
        btnNext.setOnClickListener { viewModel.playNextSong() }
        btnExit.setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        // UI 16: a way out of the empty screen.
        btnOpenLibrary.setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
            viewModel.navigateToTab(R.id.dest_tracks)
        }

        // Capture the application context before the lifecycle-started collector:
        // the fragment can detach while the collector is still resuming.
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.currentPlayingSong.collectLatest { song ->
                        btnOpenLibrary.visibility = if (song == null) View.VISIBLE else View.GONE
                        if (song == null) {
                            tvTitle.text = getString(R.string.driving_nothing_playing)
                            tvArtist.text = ""
                            ivArt.setImageResource(R.drawable.ic_music_note_2)
                        } else {
                            tvTitle.text = song.title
                            tvArtist.text = song.artist
                            val cachedArt = ArtworkUtils.getQuickArtworkFile(
                                appContext, song.id, song.path, song.album, song.albumArtist,
                            )
                            val albumArtUri = if (song.albumId > 0L) {
                                ContentUris.withAppendedId(
                                    "content://media/external/audio/albumart".toUri(),
                                    song.albumId,
                                )
                            } else null
                            val trackUri = ContentUris.withAppendedId(
                                android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                song.id,
                            )
                            val artworkModel: Any? = cachedArt
                                ?: song.path.takeIf { it.startsWith("content://") }?.let { Uri.parse(it) }
                                ?: albumArtUri
                                ?: song.path.takeIf { it.isNotBlank() }?.let { File(it) }
                                ?: trackUri
                            val artSignature = ArtworkUtils.artworkSignature(
                                cachedArt,
                                viewModel.artworkRefreshSignatures.value[
                                    com.music.myusiq.utils.PlatformUtils.normalizePath(song.path)
                                ] ?: viewModel.artworkRefreshSignatures.value[song.id.toString()]
                                    ?: ArtworkUtils.refreshStampFor(song.path, song.id),
                            )
                            Glide.with(appContext)
                                .asBitmap()
                                .load(artworkModel)
                                .signature(ObjectKey(artSignature))
                                .placeholder(R.drawable.ic_music_note_2)
                                .error(R.drawable.ic_music_note_2)
                                .into(ivArt)
                        }
                    }
                }

                launch {
                    viewModel.isPlaying.collectLatest { isPlaying ->
                        btnPlayPause.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
                    }
                }

                launch {
                    // Glanceable position readout for drivers
                    viewModel.currentPositionThrottled.collectLatest { pos ->
                        val dur = viewModel.currentPlayingSong.value?.duration ?: 0
                        tvElapsed.text = formatTime(pos)
                        tvTotal.text = formatTime(dur)
                        progress.progress = com.music.myusiq.utils.DrivingProgress.fractionOf(pos, dur)
                    }
                }
            }
        }
    }

    private fun formatTime(ms: Int): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }
}
