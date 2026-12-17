package com.music.myusiq.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.palette.graphics.Palette
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.google.android.material.button.MaterialButton
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.progressindicator.CircularProgressIndicator
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import android.content.ContentUris
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.DisplayMetrics
import com.music.myusiq.utils.AppLog as Log
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ViewTreeObserver
import android.view.animation.OvershootInterpolator
import androidx.core.net.toUri
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.music.myusiq.domain.models.Song
import com.music.myusiq.service.PlaybackService
import com.music.myusiq.R
import com.music.myusiq.ui.viewmodels.LyricsResponse
import com.music.myusiq.ui.viewmodels.PlayerUiState
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.TransliterationUtil
import com.music.myusiq.service.FftEngineManager
import com.music.myusiq.ui.components.*
import com.music.myusiq.utils.*
import com.music.myusiq.ui.*
import kotlin.math.max
import kotlin.math.min

class PlayerFragment : Fragment(R.layout.fragment_player) {
    private val viewModel: PlaybackViewModel by activityViewModels()
    private lateinit var themeManager: ThemeSettingsManager
    private lateinit var layoutCardContainer: FrameLayout
    private lateinit var layoutLyricsBack: View
    private lateinit var rvLyrics: RecyclerView
    private lateinit var lyricsAdapter: LyricsAdapter
    
    private lateinit var progressPlayer: CircularProgressIndicator
    private lateinit var layoutPlayPauseContainer: FrameLayout
    
    private lateinit var ivFullAlbumArt: ImageView
    private lateinit var ivBlurredBackground: ImageView
    private lateinit var tvFullTrackTitle: TextView
    private lateinit var tvFullArtistName: TextView
    private lateinit var tvPlayerTitle: TextView
    private lateinit var playerDragHandle: View
    private lateinit var waveformSeekBar: AnimatedWaveSeekBar
    private lateinit var btnShuffle: MaterialButton
    private lateinit var btnPrevious: MaterialButton
    private lateinit var btnRewind: MaterialButton
    private lateinit var btnForward: MaterialButton
    private lateinit var btnPlayPause: MaterialButton
    private lateinit var btnNext: MaterialButton
    private lateinit var btnRepeat: MaterialButton
    private lateinit var btnVolumeToggle: MaterialButton
    private lateinit var btnSleepTimer: MaterialButton
    private lateinit var btnMoreLikeThis: MaterialButton
    private lateinit var btnDrivingMode: MaterialButton
    private lateinit var layoutSliderExpandable: View
    private lateinit var sbVolume: SeekBar
    private lateinit var tvVolumeNumber: TextView
    private lateinit var tvCurrentTime: TextView
    private lateinit var tvTotalDuration: TextView
    private lateinit var tvSleepTimerStatus: TextView
    private lateinit var btnFavorite: MaterialButton
    private lateinit var btnPlaybackSpeed: MaterialButton

    private lateinit var btnLyricsPlus: MaterialButton
    private lateinit var btnLyricsMinus: MaterialButton
    private lateinit var tvLyricsOffset: TextView
    private lateinit var btnLyricsTransliterate: MaterialButton
    private lateinit var btnLyricsEdit: MaterialButton
    private lateinit var btnLyricsResetSearch: MaterialButton
    private lateinit var btnLyricsPoster: MaterialButton
    private lateinit var tvLyricOverlay: TextView
    private lateinit var tvMinimalistLyric: TextView
    private lateinit var layoutLyricsControls: View
    private lateinit var layoutLyricsLoading: View
    private lateinit var layoutLyricsError: View
    private lateinit var tvLyricsError: TextView
    private lateinit var btnLyricsRetry: MaterialButton

    private var originalLyricsText: String? = null
    private var transliteratedLyricsText: String? = null
    private var showTransliteratedLyrics: Boolean = false
    
    private lateinit var visualizerComponent: VisualizerComponent
    private lateinit var gestureHelper: GestureHelper
    private lateinit var animationHelper: AnimationHelper
    
    private lateinit var layoutSuggestionBanner: View
    private lateinit var tvSuggestionText: TextView
    private lateinit var tvSuggestionSubtext: TextView
    private lateinit var btnSuggestionApply: MaterialButton
    private lateinit var btnSuggestionDismiss: MaterialButton
    
    private var isLyricsShowing: Boolean = false
    private var lastAnimatedSongId: Long = -1L
    private var isShowingRemainingTime = false
    private var isBlurredModeCached: Boolean = false
    private var isLyricFocusBlurCached: Boolean = true
    // Cached lyric-mode prefs (kept in sync by the collectors below) so that
    // updateLyricsVisibility() can run synchronously on the UI thread instead
    // of launching a coroutine and re-reading the flows on every call.
    private var useLyricOverlayCached: Boolean = false
    private var useMinimalistCached: Boolean = false
    private var lyricsPromptDialog: androidx.appcompat.app.AlertDialog? = null

    fun setCustomMorphStart(x: Float, y: Float, size: Float) {
        animationHelper.setCustomMorphStart(x, y, size)
    }

    fun setTransitionAlpha(alpha: Float) {
        if (!isAdded) return
        // Player is collapsing (drag-down or auto-collapse): abort any in-flight
        // flip so its rotation animation cannot fight the collapse transform, and
        // return the card to the album-art face for the morph.
        if (alpha < animationHelper.getCurrentAlphaOffset() - 0.05f) {
            if (isLyricsShowing) {
                isLyricsShowing = false
                updateLyricsVisibility(false)
            }
            animationHelper.cancelFlip()
        }
        animationHelper.setTransitionAlpha(alpha, isLyricsShowing, isBlurredModeCached) {
            syncControlTints()
        }
        // A rotation makes the sheet fold and open again. The fold drops the
        // card to the album-art face for the morph, so when the sheet is open
        // again the face the user had comes back.
        if (alpha >= 0.99f && !isLyricsShowing && viewModel.playerUiState.lyricsFace) {
            flipCard()
        }
    }

    private fun updateDurationDisplay() {
        val song = viewModel.currentPlayingSong.value ?: return
        val pos = viewModel.currentPosition.value
        if (isShowingRemainingTime) {
            // UI 24: say what the number means instead of a bare minus.
            val remaining = max(0, song.duration - pos)
            tvTotalDuration.text = getString(R.string.player_time_left, formatTime(remaining))
        } else {
            tvTotalDuration.text = formatTime(song.duration)
        }
    }
    private lateinit var audioManager: AudioManager
    private var currentLyrics: List<LyricLine> = emptyList()
    private var activeLyricIndex: Int = -1
    private var isAutoScrolling = true
    private var isUserScrollParked = false
    private var lyricOffsetMs: Long = 0L

    /**
     * The button colour taken from the current cover, or null when the cover has
     * no colour worth using. Kept across a song change until the new palette is
     * ready, so the buttons never flash back to the theme colour.
     */
    private var artButtonColor: Int? = null
    // Kept so a switch of the adaptive colours can be applied without a reload.
    private var lastPalette: androidx.palette.graphics.Palette? = null

    // Lyric card surface, resolved from the theme. The card stays a dark stage
    // (its tool icons are drawn white), but the tone and the two lyric colours
    // now come from the theme instead of a fixed slate and pure blue/grey.
    private var lyricsStageColor: Int = Color.TRANSPARENT

    // One lyrics load at a time: a slow request for the previous song must not
    // paint over the new song's spinner or open its prompt.
    private var lyricsLoadJob: Job? = null
    private var lyricsSongPath: String? = null

    // Rotation: the offset and the transliteration choice are re-applied after
    // the first lyrics load, because loadLyrics() resets both.
    private var pendingRestoreOffsetMs: Long? = null
    private var pendingRestoreTransliteration: Boolean = false

    data class LyricLine(
        val timeMs: Long, 
        val text: String,
        var durationMs: Long = 0,
        var preGapMs: Long = 0,
        /** Word timings from enhanced LRC; empty when the line has none. */
        val words: List<com.music.myusiq.utils.LrcWord> = emptyList(),
    )

    private fun setUpCastButton(view: View) {
        // The landscape player layout has no cast button; bail out instead of NPE-ing.
        val castButton = view.findViewById<androidx.mediarouter.app.MediaRouteButton>(R.id.mediaRouteButton) ?: return
        try {
            com.google.android.gms.cast.framework.CastButtonFactory.setUpMediaRouteButton(
                requireContext(), castButton
            )
            castButton.visibility = View.VISIBLE
        } catch (e: Exception) {
            // No Cast support (missing Play services) - keep the button hidden
            castButton.visibility = View.GONE
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        setUpCastButton(view)
        super.onViewCreated(view, savedInstanceState)
        themeManager = ThemeSettingsManager(requireContext())
        audioManager = requireContext().getSystemService(Context.AUDIO_SERVICE) as AudioManager

        initViews(view)
        restorePlayerState(savedInstanceState)
        
        visualizerComponent = VisualizerComponent(requireContext(), waveformSeekBar, viewModel)
        animationHelper = AnimationHelper(requireContext(), viewModel, view)
        gestureHelper = GestureHelper(
            requireContext(),
            onFlipCard = { flipCard() },
            onExpand = { (activity as? MainActivity)?.expandFullPlayer() },
            onClosePopups = { closeAllPopups() }
        )

        setupListeners()
        setupViewModelObservers()
        setupVolumeControl()
        
        visualizerComponent.setup(viewLifecycleOwner)

        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            playerDragHandle.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = systemBars.top + (8 * resources.displayMetrics.density).toInt()
            }
            insets
        }
        
        // Ensure blurred mode state is cached early
        viewLifecycleOwner.lifecycleScope.launch {
            isBlurredModeCached = themeManager.useBlurredBackgroundFlow.first()
            updateSongUI(viewModel.currentPlayingSong.value)
        }

        // Initialize UI based on current expansion state to avoid disruption during theme changes
        view.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                if (isAdded) {
                    val mainActivity = activity as? MainActivity
                    if (mainActivity != null) {
                        val offset = if (mainActivity.isPlayerCollapsed()) 0f else 1f
                        updateSongUI(viewModel.currentPlayingSong.value)
                        setTransitionAlpha(offset)
                    }
                }
                view.viewTreeObserver.removeOnGlobalLayoutListener(this)
            }
        })

        gestureHelper.setupRootView(view)
    }

    private fun initViews(view: View) {
        layoutCardContainer = view.findViewById(R.id.layoutCardContainer)
        layoutLyricsBack = view.findViewById(R.id.layoutLyricsBack)
        rvLyrics = view.findViewById(R.id.rvLyrics)
        lyricsAdapter = LyricsAdapter()
        rvLyrics.layoutManager = LinearLayoutManager(requireContext())
        rvLyrics.adapter = lyricsAdapter
        rvLyrics.itemAnimator = null

        waveformSeekBar = view.findViewById(R.id.waveformSeekBar)
        ivFullAlbumArt = view.findViewById(R.id.ivFullAlbumArt)
        ivFullAlbumArt.transitionName = "album_art_transition"
        tvFullTrackTitle = view.findViewById(R.id.tvFullTrackTitle)
        tvFullArtistName = view.findViewById(R.id.tvFullArtistName)
        tvPlayerTitle = view.findViewById(R.id.tvPlayerTitle)
        playerDragHandle = view.findViewById(R.id.playerDragHandle)
        playerDragHandle.setOnClickListener { (activity as? MainActivity)?.collapseFullPlayer() }
        btnShuffle = view.findViewById(R.id.btnFullShuffle)
        btnPrevious = view.findViewById(R.id.btnFullPrevious)
        btnPlayPause = view.findViewById(R.id.btnFullPlayPause)
        btnNext = view.findViewById(R.id.btnFullNext)
        btnRepeat = view.findViewById(R.id.btnFullRepeat)
        sbVolume = view.findViewById(R.id.sbVolume)
        tvVolumeNumber = view.findViewById(R.id.tvVolumeNumber)
        tvCurrentTime = view.findViewById(R.id.tvCurrentTime)
        tvTotalDuration = view.findViewById(R.id.tvTotalDuration)
        btnVolumeToggle = view.findViewById(R.id.btnVolumeToggle)
        layoutSliderExpandable = view.findViewById(R.id.layoutSliderExpandable)
        btnSleepTimer = view.findViewById(R.id.btnSleepTimer)
        btnMoreLikeThis = view.findViewById(R.id.btnMoreLikeThis)
        btnDrivingMode = view.findViewById(R.id.btnDrivingMode)
        tvSleepTimerStatus = view.findViewById(R.id.tvSleepTimerStatus)
        btnPlaybackSpeed = view.findViewById(R.id.btnPlaybackSpeed)
        btnRewind = view.findViewById(R.id.btnFullRewind)
        btnForward = view.findViewById(R.id.btnFullForward)
        btnFavorite = view.findViewById(R.id.btnFavorite)

        btnLyricsPlus = view.findViewById(R.id.btnLyricsPlus)
        btnLyricsMinus = view.findViewById(R.id.btnLyricsMinus)
        tvLyricsOffset = view.findViewById(R.id.tvLyricsOffset)
        btnLyricsTransliterate = view.findViewById(R.id.btnLyricsTransliterate)
        btnLyricsEdit = view.findViewById(R.id.btnLyricsEdit)
        btnLyricsResetSearch = view.findViewById(R.id.btnLyricsResetSearch)
        btnLyricsPoster = view.findViewById(R.id.btnLyricsPoster)
        tvLyricOverlay = view.findViewById(R.id.tvLyricOverlay)
        tvMinimalistLyric = view.findViewById(R.id.tvMinimalistLyric)
        layoutLyricsControls = view.findViewById(R.id.layoutLyricsControls)
        // Player starts on the album-art face, so the lyric tools pill is hidden.
        layoutLyricsControls.isVisible = false
        layoutLyricsLoading = view.findViewById(R.id.layoutLyricsLoading)
        layoutLyricsError = view.findViewById(R.id.layoutLyricsError)
        tvLyricsError = view.findViewById(R.id.tvLyricsError)
        btnLyricsRetry = view.findViewById(R.id.btnLyricsRetry)
        applyLyricsStageColors()
        updateOffsetUI()

        layoutSuggestionBanner = view.findViewById(R.id.layoutSuggestionBanner)
        tvSuggestionText = view.findViewById(R.id.tvSuggestionText)
        tvSuggestionSubtext = view.findViewById(R.id.tvSuggestionSubtext)
        btnSuggestionApply = view.findViewById(R.id.btnSuggestionApply)
        btnSuggestionDismiss = view.findViewById(R.id.btnSuggestionDismiss)
        
        progressPlayer = view.findViewById<CircularProgressIndicator>(R.id.progressPlayer)
        layoutPlayPauseContainer = view.findViewById(R.id.layoutPlayPauseContainer)
        ivBlurredBackground = view.findViewById(R.id.ivBlurredBackground)
    }

    private var volumeHideRunnable: Runnable? = null
    private val volumeHandler = Handler(Looper.getMainLooper())

    private fun setupListeners() {
        btnPlayPause.setOnClickListener { 
            animateButton(it)
            viewModel.togglePlayPause() 
        }
        btnNext.setOnClickListener { 
            animateButton(it)
            viewModel.playNextSong() 
        }
        btnPrevious.setOnClickListener { 
            animateButton(it)
            viewModel.playPreviousSong() 
        }
        
        setupSeekButtons()

        btnShuffle.setOnClickListener { 
            animateButton(it)
            viewModel.setShuffleEnabled(!(viewModel.shuffleModeEnabled.value)) 
        }
        btnRepeat.setOnClickListener {
            animateButton(it)
            val next = when (viewModel.currentRepeatState) {
                PlaybackService.RepeatState.OFF -> PlaybackService.RepeatState.ALL
                PlaybackService.RepeatState.ALL -> PlaybackService.RepeatState.ONE
                else -> PlaybackService.RepeatState.OFF
            }
            viewModel.setRepeatState(next)
        }
        btnFavorite.setOnClickListener { 
            animateButton(it)
            viewModel.currentPlayingSong.value?.let { song ->
                val willBeFav = !(viewModel.isCurrentTrackFavorite.value)
                val msg = if (willBeFav) {
                    "${song.title} added to Favourites!"
                } else {
                    "${song.title} removed from Favourites!"
                }
                Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
            }
            viewModel.toggleFavoriteForCurrentTrack() 
        }
        btnMoreLikeThis.setOnClickListener { 
            animateButton(it)
            viewModel.currentPlayingSong.value?.let { viewModel.playMoreLikeThis(it) } 
        }
        btnDrivingMode.setOnClickListener {
            animateButton(it)
            (activity as? MainActivity)?.showFullScreenOverlay(DrivingModeFragment())
        }
        btnSleepTimer.setOnClickListener {
            SleepTimerBottomSheet.newInstance().show(childFragmentManager, SleepTimerBottomSheet.TAG)
        }
        btnPlaybackSpeed.setOnClickListener {
            val current = viewModel.playbackSpeed.value ?: 1.0f
            val next = when (current) {
                1.0f -> 1.25f
                1.25f -> 1.5f
                1.5f -> 2.0f
                2.0f -> 0.5f
                0.5f -> 0.75f
                else -> 1.0f
            }
            viewModel.setPlaybackSpeed(next)
        }
        
        tvTotalDuration.setOnClickListener {
            isShowingRemainingTime = !isShowingRemainingTime
            updateDurationDisplay()
            syncPlayerState()
        }

        waveformSeekBar.onSeekBarChangeListener = { progress ->
            viewModel.currentPlayingSong.value?.let { song ->
                viewModel.seekTo((progress * song.duration).toInt())
            }
        }
        waveformSeekBar.setOnLongClickListener {
            com.music.myusiq.ui.components.VisualizerStudioBottomSheet.newInstance()
                .show(childFragmentManager, com.music.myusiq.ui.components.VisualizerStudioBottomSheet.TAG)
            true
        }
        
        gestureHelper.setupAlbumArt(ivFullAlbumArt)
        gestureHelper.setupLyricsBack(layoutLyricsBack)

        // TalkBack: the flip was tap-only and both faces were silent (the art is
        // even marked notImportantForAccessibility). Give the flip card a labeled
        // click action whose label reflects the current face.
        layoutCardContainer.let { container ->
            androidx.core.view.ViewCompat.replaceAccessibilityAction(
                container,
                androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                container.context.getString(R.string.cd_show_lyrics)
            ) { _, _ -> flipCard(); true }
        }
        gestureHelper.setupLyricsRecyclerView(rvLyrics)

        view?.findViewById<View>(R.id.btnPlayerHelp)?.setOnClickListener {
            showPlayerGuideDialog()
        }
        
        // Ensure clicking lyrics or minimalist view flips back
        tvMinimalistLyric.setOnClickListener { 
            closeAllPopups()
            flipCard() 
        }
        
        btnLyricsPlus.setOnClickListener {
            lyricOffsetMs += 500
            updateOffsetUI()
            syncPlayerState()
        }
        btnLyricsMinus.setOnClickListener {
            lyricOffsetMs -= 500
            updateOffsetUI()
            syncPlayerState()
        }
        btnLyricsTransliterate.setOnClickListener {
            if (originalLyricsText.isNullOrBlank()) return@setOnClickListener
            showTransliteratedLyrics = !showTransliteratedLyrics
            val toastMsg = if (showTransliteratedLyrics) R.string.showing_transliterated_lyrics else R.string.showing_original_lyrics
            Toast.makeText(requireContext(), toastMsg, Toast.LENGTH_SHORT).show()
            updateTransliterateButtonState()
            syncPlayerState()

            val textToDisplay = if (showTransliteratedLyrics && !transliteratedLyricsText.isNullOrBlank()) {
                transliteratedLyricsText!!
            } else {
                originalLyricsText!!
            }

            val activeTimeMs = if (activeLyricIndex in currentLyrics.indices) currentLyrics[activeLyricIndex].timeMs else -1L
            parseLyrics(textToDisplay)

            if (activeTimeMs != -1L) {
                val newIndex = currentLyrics.indexOfFirst { it.timeMs == activeTimeMs }
                if (newIndex != -1) {
                    activeLyricIndex = newIndex
                    rvLyrics.scrollToPosition(newIndex)
                    lyricsAdapter.notifyItemChanged(newIndex)
                }
            }
        }
        btnLyricsEdit.setOnClickListener {
            showLyricsEditorDialog()
        }
        
        btnLyricsResetSearch.setOnClickListener {
            showLyricsSearchDialog()
        }
        
        btnLyricsPoster.setOnClickListener {
            com.music.myusiq.ui.components.FullscreenLyricsStageDialogFragment.newInstance()
                .show(childFragmentManager, com.music.myusiq.ui.components.FullscreenLyricsStageDialogFragment.TAG)
        }
        btnLyricsPoster.setOnLongClickListener {
            if (currentLyrics.isNotEmpty()) {
                showLyricsPosterGenerator()
            } else {
                Toast.makeText(requireContext(), R.string.lyrics_no_poster, Toast.LENGTH_SHORT).show()
            }
            true
        }
        
        btnLyricsResetSearch.setOnLongClickListener {
            val song = viewModel.currentPlayingSong.value ?: return@setOnLongClickListener true
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.lyrics_delete_title)
                .setMessage(R.string.lyrics_delete_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ ->
                    lifecycleScope.launch {
                        viewModel.deleteLyrics(song.path)
                        loadLyrics(song)
                    }
                }
                .show()
            true
        }

        btnLyricsRetry.setOnClickListener {
            viewModel.currentPlayingSong.value?.let { loadLyrics(it) }
        }

        view?.findViewById<View>(R.id.btnLyricsSearchManual)?.setOnClickListener {
            showLyricsSearchDialog()
        }
        
        btnSuggestionDismiss.setOnClickListener {
            layoutSuggestionBanner.visibility = View.GONE
        }

        rvLyrics.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                when (newState) {
                    RecyclerView.SCROLL_STATE_DRAGGING -> {
                        // User takes over: park auto-scroll until they scroll
                        // back near the active line (previously every lyric
                        // change yanked the view back immediately).
                        isAutoScrolling = false
                        isUserScrollParked = true
                    }
                    RecyclerView.SCROLL_STATE_IDLE -> {
                        if (isUserScrollParked && activeLyricIndex != -1 && rvLyrics.height > 0) {
                            val lm = rvLyrics.layoutManager as? LinearLayoutManager
                            val active = lm?.findViewByPosition(activeLyricIndex)
                            if (active != null) {
                                val itemCenter = (active.top + active.bottom) / 2
                                val rvCenter = rvLyrics.height / 2
                                if (Math.abs(itemCenter - rvCenter) < rvLyrics.height * 0.25f) {
                                    isAutoScrolling = true
                                    isUserScrollParked = false
                                }
                            }
                        }
                    }
                }
            }
        })
    }

    private fun setupViewModelObservers() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    themeManager.useBlurredBackgroundFlow.collectLatest { useBlurred ->
                        isBlurredModeCached = useBlurred
                        ivBlurredBackground.isVisible = useBlurred
                        val bgView = view?.findViewById<View>(R.id.playerPageBackground)
                        if (useBlurred) {
                            animationHelper.cancelBackgroundAnimation()
                            updateBlurredBackground(viewModel.currentPlayingSong.value)
                            // Always re-sync the transition alphas so the collapsed
                            // mini bar picks up the dimmed blurred floor immediately
                            // (not just when the sheet is already expanded).
                            setTransitionAlpha(animationHelper.getCurrentAlphaOffset())
                        } else {
                            ivBlurredBackground.alpha = 0f
                            if (animationHelper.getCurrentAlphaOffset() > 0.9f) bgView?.alpha = 1f
                            viewModel.currentBgColor.value?.let { startLivingBackground(it) }
                        }
                    }
                }
                launch {
                    viewModel.settingsChangedSignal.collectLatest {
                        // Refresh cached settings when signaled
                        isBlurredModeCached = themeManager.useBlurredBackgroundFlow.first()
                        ivBlurredBackground.isVisible = isBlurredModeCached
                        if (isBlurredModeCached) {
                            updateBlurredBackground(viewModel.currentPlayingSong.value)
                        }
                        
                        // Force a refresh of all control tints immediately
                        syncControlTints()
                        
                        // Force a transition sync to update alphas
                        val mainActivity = activity as? MainActivity
                        if (mainActivity != null) {
                            val offset = if (mainActivity.isPlayerCollapsed()) 0f else 1f
                            setTransitionAlpha(offset)
                        }
                    }
                }
                launch {
                    themeManager.useAlbumArtThemingFlow.collectLatest { useAdaptive ->
                        // The switch must repaint the whole page on the spot: the
                        // cover colour it left behind used to stay on the buttons,
                        // the seek bar and the sheets until a restart.
                        if (!useAdaptive) {
                            artButtonColor = null
                            viewModel.currentVibrantColor.value = null
                            viewModel.currentBgColor.value = null
                            viewModel.currentOnBgColor.value = null
                            animationHelper.cancelBackgroundAnimation()
                            val ctx = context ?: return@collectLatest
                            val baseColor = ThemeUtils.getThemeColor(ctx, android.R.attr.colorBackground)
                            view?.findViewById<View>(R.id.playerPageBackground)?.setBackgroundColor(baseColor)
                            view?.findViewById<View>(R.id.playerRootLayout)?.setBackgroundColor(Color.TRANSPARENT)
                            (activity as? MainActivity)?.refreshMiniPlayerTint()
                            progressPlayer.setIndicatorColor(
                                ThemeUtils.getThemeColor(ctx, androidx.appcompat.R.attr.colorPrimary)
                            )
                            syncControlTints()
                        } else {
                            viewModel.currentBgColor.value?.let { startLivingBackground(it) }
                            lastPalette?.let { palette -> applyPaletteToPlayer(palette) }
                            syncControlTints()
                        }
                    }
                }
                launch { viewModel.currentPlayingSong.collectLatest { song -> updateSongUI(song) } }
                launch { viewModel.isPlaying.collectLatest { isPlaying -> 
                    btnPlayPause.setIconResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
                    // TalkBack: announce the actual state instead of the
                    // static "Play Music" label.
                    btnPlayPause.contentDescription = if (isPlaying)
                        getString(R.string.cd_pause) else getString(R.string.cd_play)
                } }
                launch { viewModel.currentPosition.collectLatest { pos -> 
                    tvCurrentTime.text = formatTime(pos)
                    updateDurationDisplay()
                    updateActiveLyric(pos)
                } }
                launch { viewModel.shuffleModeEnabled.collectLatest { syncControlTints() } }
                launch { viewModel.repeatMode.collectLatest { syncControlTints() } }
                launch { viewModel.isSleepTimerActive.collectLatest { syncControlTints() } }
                launch { viewModel.isCurrentTrackFavorite.collectLatest { syncControlTints() } }
                launch { viewModel.playbackSpeed.collectLatest { speed -> 
                    btnPlaybackSpeed.text = "${speed}x"
                    syncControlTints() 
                } }
                launch { viewModel.playbackProgressPct.collectLatest { progress -> 
                    progressPlayer.setProgress(progress, true) 
                } }
                launch { viewModel.currentBgColor.collectLatest { color -> startLivingBackground(color) } }
                launch { viewModel.currentOnBgColor.collectLatest { syncControlTints() } }
                launch { viewModel.currentVibrantColor.collectLatest { syncControlTints() } }
                launch { themeManager.useAlbumArtThemingFlow.collectLatest { syncControlTints() } }
                launch { viewModel.sleepTimerTimeLeft.collectLatest { timeLeft ->
                    tvSleepTimerStatus.text = timeLeft
                    tvSleepTimerStatus.isVisible = timeLeft.isNotEmpty()
                } }
                launch { themeManager.useLyricOverlayFlow.collectLatest {
                    useLyricOverlayCached = it
                    updateLyricsVisibility()
                } }
                launch { themeManager.useSingleLineLyricsFlow.collectLatest {
                    useMinimalistCached = it
                    updateLyricsVisibility()
                } }
                launch { themeManager.useLyricFocusBlurFlow.collectLatest { 
                    isLyricFocusBlurCached = it
                    for (index in 0 until rvLyrics.childCount) {
                        val holder = rvLyrics.getChildViewHolder(rvLyrics.getChildAt(index))
                        if (holder.bindingAdapterPosition != RecyclerView.NO_POSITION) {
                            lyricsAdapter.notifyItemChanged(holder.bindingAdapterPosition)
                        }
                    }
                } }
                launch { themeManager.themeModeFlow.collectLatest {
                    // Re-apply palette when theme mode changes so adaptive colors
                    // (blended background, mini-player bar tint, text contrast)
                    // are recomputed for the new theme immediately.
                    // Force an artwork reload: at fragment (re)creation the album
                    // art view is not populated yet, so palette extraction from
                    // the current drawable would be skipped and the mini-player
                    // would keep the previous theme's blended color until the
                    // next track.
                    com.music.myusiq.utils.AppLog.d("PF_DBG", "themeMode collector: mode=$it, song=${viewModel.currentPlayingSong.value?.id}")
                    lastAnimatedSongId = -1L
                    updateSongUI(viewModel.currentPlayingSong.value)
                } }
            }
        }
    }

    private fun showPlayerGuideDialog() {
        val ctx = context ?: return
        val dialogView = LayoutInflater.from(ctx).inflate(R.layout.dialog_player_guide, null)
        MaterialAlertDialogBuilder(ctx)
            .setView(dialogView)
            .setPositiveButton(R.string.got_it) { dialog, _ -> dialog.dismiss() }
            .show()
    }

    private fun updateSongUI(song: Song?) {
        com.music.myusiq.utils.AppLog.d("PF_DBG", "updateSongUI: song=${song?.id} lastAnimated=$lastAnimatedSongId")
        if (song == null) {
            tvFullTrackTitle.text = getString(R.string.no_track_playing)
            tvFullArtistName.text = getString(R.string.unknown_artist)
            tvTotalDuration.text = "0:00"
            tvCurrentTime.text = "0:00"
            ivFullAlbumArt.setImageResource(R.drawable.ic_music_note_2)
            // Respect the blur mode instead of forcing GONE: on a cold start
            // this runs while the last track is still being restored, after
            // the blur-mode collector may already have made the background
            // visible — clobbering it here left the blurred art hidden (with
            // its bitmap loaded) until the setting was toggled off and on.
            ivBlurredBackground.isVisible = isBlurredModeCached
            view?.findViewById<View>(R.id.tvAudioQualityBadge)?.visibility = View.GONE
            return
        }
        
        tvFullTrackTitle.text = song.title
        tvFullArtistName.text = song.artist
        // Marquee only while the full player is expanded: in the collapsed mini
        // bar a scrolling title drifts left and breaks the horizontal alignment
        // with the artist line below it (which stays centered).
        tvFullTrackTitle.isSelected = animationHelper.getCurrentAlphaOffset() > 0.99f

        val ctx = context
        if (ctx != null) {
            val showBadge = com.music.myusiq.utils.MyusiqPrefs.showAudioQualityBadge(ctx)
            val badgeView = view?.findViewById<View>(R.id.tvAudioQualityBadge)
            val badgeText = view?.findViewById<TextView>(R.id.tvAudioQualityText)
            if (showBadge) {
                val qualityInfo = song.getAudioQualityInfo(ctx)
                badgeText?.text = qualityInfo.badgeText
                badgeView?.visibility = View.VISIBLE
                badgeView?.setOnClickListener {
                    TrackInfoBottomSheet.newInstance(song.id).show(childFragmentManager, "track_info")
                }
            } else {
                badgeView?.visibility = View.GONE
            }
        }

        if (animationHelper.getCurrentAlphaOffset() < 0.01f && isAdded) {
            view?.post { if (isAdded) setTransitionAlpha(0f) }
        } else if (animationHelper.getCurrentAlphaOffset() > 0.99f && isAdded) {
            view?.post { if (isAdded) setTransitionAlpha(1f) }
        }
        
        if (song.id != lastAnimatedSongId) {
            loadLyrics(song)
            updateBlurredBackground(song)
            val ctx = context ?: return
            val cachedArtFile = com.music.myusiq.utils.ArtworkUtils.getArtworkFile(ctx, song.id, song.path, song.album)
            val artworkUri = ContentUris.withAppendedId("content://media/external/audio/albumart".toUri(), song.albumId)
            val modelToLoad: Any = cachedArtFile ?: artworkUri
            val normPath = PlatformUtils.normalizePath(song.path)
            val signature = viewModel.artworkRefreshSignatures.value[normPath] ?: viewModel.artworkRefreshSignatures.value[song.id.toString()] ?: 0L

            Glide.with(this)
                .asBitmap()
                .load(modelToLoad)
                .signature(ObjectKey(signature))
                .placeholder(R.drawable.ic_music_note_2)
                .error(
                    Glide.with(this)
                        .asBitmap()
                        .load(ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id))
                        .signature(ObjectKey(signature))
                        .error(R.drawable.ic_music_note_2)
                )
                .into(object : CustomTarget<Bitmap>() {
                    override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                        ivFullAlbumArt.setImageBitmap(resource)
                        Palette.from(resource).generate { palette -> palette?.let { applyPaletteToPlayer(it) } }
                    }
                    override fun onLoadCleared(placeholder: Drawable?) {}
                    override fun onLoadFailed(errorDrawable: Drawable?) {
                        ivFullAlbumArt.setImageResource(R.drawable.ic_music_note_2)
                        // No cover means no cover colour: the buttons go back to
                        // the theme colours instead of keeping the last song's.
                        artButtonColor = null
                        resetAdaptiveColors()
                        syncControlTints()
                    }
                })
            lastAnimatedSongId = song.id
        }
    }

    private fun updateBlurredBackground(song: Song?) {
        if (song == null) return
        viewLifecycleOwner.lifecycleScope.launch {
            if (!themeManager.useBlurredBackgroundFlow.first()) return@launch
            
            val artworkUri = ContentUris.withAppendedId("content://media/external/audio/albumart".toUri(), song.albumId)
            val normPath = PlatformUtils.normalizePath(song.path)
            val signature = viewModel.artworkRefreshSignatures.value[normPath] ?: 0L

            Glide.with(this@PlayerFragment)
                .asBitmap()
                .load(artworkUri)
                .signature(ObjectKey(signature))
                .override(150) // Slightly larger for smoother blur
                .placeholder(R.drawable.ic_music_note_2)
                .into(object : CustomTarget<Bitmap>() {
                    override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                        ivBlurredBackground.setImageBitmap(resource)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            ivBlurredBackground.setRenderEffect(
                                RenderEffect.createBlurEffect(80f, 80f, Shader.TileMode.CLAMP)
                            )
                        }
                    }
                    override fun onLoadCleared(placeholder: Drawable?) {}
                    override fun onLoadFailed(errorDrawable: Drawable?) {
                        ivBlurredBackground.alpha = 0f
                        // Re-enable solid background if blur fails
                        view?.findViewById<View>(R.id.playerPageBackground)?.alpha = animationHelper.getCurrentAlphaOffset()
                    }
                })
        }
    }

    private fun showLyricsPosterGenerator() {
        val song = viewModel.currentPlayingSong.value ?: return
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_lyric_poster, null)
        
        val tvPosterLyrics = dialogView.findViewById<TextView>(R.id.tvPosterLyrics)
        val tvPosterTrackInfo = dialogView.findViewById<TextView>(R.id.tvPosterTrackInfo)
        val ivPosterBackground = dialogView.findViewById<ImageView>(R.id.ivPosterBackground)
        val layoutPosterContent = dialogView.findViewById<View>(R.id.layoutPosterContent)
        val rvSelection = dialogView.findViewById<RecyclerView>(R.id.rvLyricSelection)
        val btnShare = dialogView.findViewById<MaterialButton>(R.id.btnSharePoster)

        tvPosterTrackInfo.text = "${song.title} • ${song.artist}"
        
        // Load artwork for background
        val artworkUri = ContentUris.withAppendedId("content://media/external/audio/albumart".toUri(), song.albumId)
        Glide.with(this).load(artworkUri).placeholder(R.drawable.ic_music_note_2).into(ivPosterBackground)

        val selectedLines = mutableListOf<String>()
        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = object : RecyclerView.ViewHolder(
                LayoutInflater.from(parent.context).inflate(android.R.layout.simple_list_item_multiple_choice, parent, false)
            ) {}
            
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val line = currentLyrics[position].text
                val checkable = holder.itemView as? android.widget.Checkable
                val tv = holder.itemView as TextView
                
                tv.text = line
                checkable?.isChecked = selectedLines.contains(line)

                tv.setOnClickListener {
                    val isSelected = selectedLines.contains(line)
                    if (isSelected) {
                        selectedLines.remove(line)
                        checkable?.isChecked = false
                    } else {
                        if (selectedLines.size < 4) {
                            selectedLines.add(line)
                            checkable?.isChecked = true
                        } else {
                            Toast.makeText(requireContext(), R.string.lyrics_max_lines, Toast.LENGTH_SHORT).show()
                        }
                    }
                    tvPosterLyrics.text = if (selectedLines.isEmpty()) {
                        getString(R.string.lyrics_select_lines)
                    } else {
                        selectedLines.joinToString("\n")
                    }
                }
            }
            override fun getItemCount() = currentLyrics.size
        }
        
        rvSelection.layoutManager = LinearLayoutManager(requireContext())
        rvSelection.adapter = adapter

        val cgPosterThemes = dialogView.findViewById<com.google.android.material.chip.ChipGroup>(R.id.cgPosterThemes)
        cgPosterThemes?.applyAppTypographyToChildren()
        cgPosterThemes?.setOnCheckedStateChangeListener { _, checkedIds ->
            when (checkedIds.firstOrNull()) {
                R.id.chipThemeBlur -> {
                    ivPosterBackground.visibility = View.VISIBLE
                    layoutPosterContent.setBackgroundColor(Color.TRANSPARENT)
                    tvPosterLyrics.setTextColor(Color.WHITE)
                    tvPosterTrackInfo.setTextColor(Color.WHITE)
                }
                R.id.chipThemeDark -> {
                    ivPosterBackground.visibility = View.GONE
                    layoutPosterContent.setBackgroundColor(Color.parseColor("#121212"))
                    tvPosterLyrics.setTextColor(Color.WHITE)
                    tvPosterTrackInfo.setTextColor(Color.parseColor("#B0BEC5"))
                }
                R.id.chipThemeAccent -> {
                    ivPosterBackground.visibility = View.GONE
                    val accent = viewModel.currentBgColor.value ?: Color.parseColor("#1DB954")
                    layoutPosterContent.setBackgroundColor(accent)
                    val isLight = ColorUtils.calculateLuminance(accent) > 0.5
                    val textColor = if (isLight) Color.BLACK else Color.WHITE
                    tvPosterLyrics.setTextColor(textColor)
                    tvPosterTrackInfo.setTextColor(textColor)
                }
                R.id.chipThemeMinimal -> {
                    ivPosterBackground.visibility = View.GONE
                    layoutPosterContent.setBackgroundColor(Color.WHITE)
                    tvPosterLyrics.setTextColor(Color.BLACK)
                    tvPosterTrackInfo.setTextColor(Color.parseColor("#555555"))
                }
            }
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(dialogView)
            .show()

        btnShare.setOnClickListener {
            if (selectedLines.isEmpty()) return@setOnClickListener
            
            val bitmap = Bitmap.createBitmap(layoutPosterContent.width, layoutPosterContent.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            layoutPosterContent.draw(canvas)

            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val imagesDir = java.io.File(requireContext().cacheDir, "images")
                    if (!imagesDir.exists()) imagesDir.mkdirs()
                    val imageFile = java.io.File(imagesDir, "LyricPoster_${System.currentTimeMillis()}.jpg")
                    java.io.FileOutputStream(imageFile).use { out ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    }
                    
                    val uri = FileProvider.getUriForFile(
                        requireContext(),
                        "${requireContext().packageName}.fileprovider",
                        imageFile
                    )
                    
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "image/jpeg"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(intent, getString(R.string.i18n_share_lyric_poster)))
                        dialog.dismiss()
                    }
                } catch (e: Exception) {
                    Log.e("PlayerFragment", "Error sharing lyric poster", e)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        Toast.makeText(requireContext(), R.string.lyrics_poster_share_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun applyPaletteToPlayer(palette: Palette) {
        val context = context ?: return
        
        viewLifecycleOwner.lifecycleScope.launch {
            // Ignore stale palette callbacks: after a theme switch the old fragment
            // can briefly outlive the relaunch and its in-flight artwork load would
            // otherwise bake the previous theme's blended colors over the new ones.
            if (!isAdded) return@launch
            val currentMode = themeManager.themeModeFlow.first()
            val contextIsDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val staleContext = when (currentMode) {
                "dark" -> !contextIsDark
                "light" -> contextIsDark
                else -> false
            }
            if (staleContext) return@launch

            // The buttons follow the cover even when the background theming is
            // off, so the colour is taken here, before that switch is checked.
            artButtonColor = palette.getVibrantSwatch()?.rgb ?: palette.getDominantSwatch()?.rgb
            lastPalette = palette
            syncControlTints()

            if (!themeManager.useAlbumArtThemingFlow.first()) {
                viewModel.currentVibrantColor.value = null
                viewModel.currentBgColor.value = null
                viewModel.currentOnBgColor.value = null
                
                // When art theming is off, use the custom palette background
                val baseColor = ThemeUtils.getThemeColor(context, android.R.attr.colorBackground)
                val bgView = view?.findViewById<View>(R.id.playerPageBackground)
                bgView?.setBackgroundColor(baseColor)
                startLivingBackground(null) // Resets to base theme color
                (activity as? MainActivity)?.refreshMiniPlayerTint()
                setTransitionAlpha(animationHelper.getCurrentAlphaOffset())
                return@launch
            }

            val themePrimary = ThemeUtils.getThemeColor(context, android.R.attr.colorPrimary)
            val themeBg = ThemeUtils.getThemeColor(context, android.R.attr.colorBackground)
            val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

            val vibrant = palette.getVibrantColor(themePrimary)
            val dominant = palette.getDominantColor(themeBg)
            
            // The light theme keeps its surfaces neutral, so the album art no longer
            // washes the player with a pastel colour that read as a pink tint. The
            // dark theme keeps its blended dark surface, as it was.
            val blendedBg = if (isDark) {
                ColorUtils.blendARGB(dominant, Color.parseColor("#121212"), 0.85f)
            } else {
                themeBg
            }
            
            viewModel.currentVibrantColor.value = vibrant
            viewModel.currentBgColor.value = blendedBg
            // Re-tint the mini-player directly: the collector in MainActivity can
            // miss this emission when the activity is mid-relaunch (theme change).
            (activity as? MainActivity)?.refreshMiniPlayerTint()
            // Repaint the player's page background: in collapsed state only
            // setTransitionAlpha(0) paints currentBgColor behind the peek strip,
            // and nothing re-runs it after a palette recompute — the strip keeps
            // the old theme's color until the sheet is cycled.
            setTransitionAlpha(animationHelper.getCurrentAlphaOffset())
            
            // Detect optimal text color based on the blended background's luminance
            val onBg = if (ColorUtils.calculateLuminance(blendedBg) > 0.5) Color.BLACK else Color.WHITE
            viewModel.currentOnBgColor.value = onBg
            
            // Sync mini progress indicator
            progressPlayer.setIndicatorColor(vibrant)
            syncControlTints()
        }
    }

    private fun syncControlTints() {
        // A theme or palette change moves the card tone and the lyric colours too.
        applyLyricsStageColors()
        viewLifecycleOwner.lifecycleScope.launch {
            val ctx = context ?: return@launch
            val useAdaptive = themeManager.useAlbumArtThemingFlow.first()
            val colorPrimary = ThemeUtils.getThemeColor(ctx, androidx.appcompat.R.attr.colorPrimary)
            val themeBg = ThemeUtils.getThemeColor(ctx, android.R.attr.colorBackground)
            // The light theme keeps the accent for buttons and highlights, and that
            // accent is the theme colour, not the artwork colour that read as pink.
            // The dark theme keeps the artwork accent, as it was.
            val isLightTheme = ColorUtils.calculateLuminance(themeBg) > 0.5
            val accent = if (useAdaptive && !isLightTheme) {
                viewModel.currentVibrantColor.value ?: colorPrimary
            } else {
                colorPrimary
            }

            val isExpanded = animationHelper.getCurrentAlphaOffset() > 0.5f

            // Text Contrast Sync - Dynamically calculate based on the current adaptive background
            val onBg = if (isBlurredModeCached && isExpanded) {
                Color.WHITE // Immersive blur uses a dark scrim, so white text provides best contrast
            } else if (useAdaptive) {
                val dominantColor = viewModel.currentBgColor.value ?: themeBg
                if (ColorUtils.calculateLuminance(dominantColor) > 0.5) Color.BLACK else Color.WHITE
            } else {
                ThemeUtils.getThemeColor(ctx, android.R.attr.textColorPrimary)
            }

            val onBgVariant = if (isBlurredModeCached && useAdaptive && animationHelper.getCurrentAlphaOffset() > 0.5f) {
                ColorUtils.setAlphaComponent(onBg, 200)
            } else if (ColorUtils.calculateLuminance(onBg) > 0.5) {
                ColorUtils.setAlphaComponent(onBg, 230) 
            } else {
                Color.parseColor("#333333") 
            }
            
            progressPlayer.setIndicatorColor(accent)
            
            val accentTint = ColorStateList.valueOf(accent)
            val onAccent = if (ColorUtils.calculateLuminance(accent) > 0.5) Color.BLACK else Color.WHITE
            
            btnPlayPause.backgroundTintList = accentTint
            btnPlayPause.setIconTint(ColorStateList.valueOf(onAccent))
            
            val iconTintList = ColorStateList.valueOf(accent)

            // Shuffle Button
            val shuffleActive = viewModel.shuffleModeEnabled.value
            btnShuffle.setIconTint(iconTintList)
            btnShuffle.backgroundTintList = if (shuffleActive) 
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 45)) 
            else ColorStateList.valueOf(Color.TRANSPARENT)
            
            // Favorite Button
            val isFav = viewModel.isCurrentTrackFavorite.value
            btnFavorite.setIconResource(if (isFav) R.drawable.ic_heart_filled else R.drawable.ic_heart_border)
            btnFavorite.setIconTint(iconTintList)
            
            // Repeat Button
            val repeatState = viewModel.currentRepeatState
            btnRepeat.setIconResource(when(repeatState) {
                PlaybackService.RepeatState.ONE -> R.drawable.ic_repeat_one_on
                PlaybackService.RepeatState.ALL -> R.drawable.ic_repeat_on
                else -> R.drawable.ic_repeat
            })
            btnRepeat.setIconTint(iconTintList)
            btnRepeat.backgroundTintList = if (repeatState != PlaybackService.RepeatState.OFF) 
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 45)) 
            else ColorStateList.valueOf(Color.TRANSPARENT)

            waveformSeekBar.setColors(accent, ColorUtils.setAlphaComponent(accent, 60))

            // Help Question Icon & Audio Quality Badge Colors Sync
            val btnHelp = view?.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnPlayerHelp)
            btnHelp?.setIconTint(ColorStateList.valueOf(accent))

            // Cast icon follows the accent like every other player button;
            // the stock MediaRouteButton only tints at construction.
            (view?.findViewById<com.music.myusiq.ui.components.TintedMediaRouteButton>(R.id.mediaRouteButton))
                ?.setIndicatorTint(ColorStateList.valueOf(accent))

            val tvQualityText = view?.findViewById<TextView>(R.id.tvAudioQualityText)
            val ivQualityIcon = view?.findViewById<ImageView>(R.id.ivAudioQualityIcon)
            val cardQualityBadge = view?.findViewById<com.google.android.material.card.MaterialCardView>(R.id.tvAudioQualityBadge)
            
            tvQualityText?.setTextColor(onBg)
            ivQualityIcon?.imageTintList = ColorStateList.valueOf(accent)
            cardQualityBadge?.setCardBackgroundColor(ColorUtils.setAlphaComponent(accent, 30))
            cardQualityBadge?.strokeColor = ColorUtils.setAlphaComponent(accent, 80)

            if (!isAdded) return@launch

            listOf(btnNext, btnPrevious, btnRewind, btnForward, btnVolumeToggle, btnSleepTimer, btnMoreLikeThis, btnDrivingMode,
                btnLyricsTransliterate, btnLyricsEdit, btnLyricsResetSearch, btnLyricsPlus, btnLyricsMinus).forEach {
                it.setIconTint(iconTintList)
                it.alpha = 1.0f 
            }

            btnLyricsPoster.setIconTint(iconTintList)
            btnLyricsPoster.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            btnLyricsPoster.isEnabled = currentLyrics.isNotEmpty()
            btnLyricsPoster.alpha = if (currentLyrics.isNotEmpty()) 1.0f else 0.38f
            
            btnPlaybackSpeed.setTextColor(accent)
            btnPlaybackSpeed.setIconTint(iconTintList)
            val speed = viewModel.playbackSpeed.value ?: 1.0f
            btnPlaybackSpeed.backgroundTintList = if (speed != 1.0f)
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 45))
            else ColorStateList.valueOf(Color.TRANSPARENT)
            btnPlaybackSpeed.alpha = 1.0f

            // Player buttons: only the icons take the cover's colour. The button
            // shade stays as it is, so the player keeps its look. A cover colour
            // that does not read on the surface keeps the theme tint.
            val buttonSurface = viewModel.currentBgColor.value
                ?: ThemeUtils.getThemeColor(requireContext(), android.R.attr.colorBackground)
            // With the adaptive colours off every button takes the theme tint at
            // once, whatever cover colour the last song left behind.
            val artIcon = com.music.myusiq.utils.PlayerButtonColors.iconFor(
                useAdaptive, artButtonColor, buttonSurface, accent,
            )
            val artIconTint = ColorStateList.valueOf(artIcon)
            listOf(
                btnShuffle, btnPrevious, btnNext, btnRepeat,
                btnRewind, btnForward, btnVolumeToggle, btnSleepTimer,
                btnMoreLikeThis, btnDrivingMode, btnPlaybackSpeed, btnFavorite,
            ).forEach { button ->
                button.setIconTint(artIconTint)
                button.setTextColor(artIcon)
            }
            // The play button sits on a filled circle, so its icon has to read
            // on that fill instead of on the page surface.
            val playFallback = btnPlayPause.iconTint?.defaultColor ?: Color.WHITE
            btnPlayPause.setIconTint(
                ColorStateList.valueOf(
                    com.music.myusiq.utils.PlayerButtonColors.iconFor(
                        useAdaptive, artButtonColor, accent, playFallback,
                    )
                )
            )

            tvLyricsOffset.setTextColor(accent)

            // Update utility buttons background to a translucent accent
            val translucentAccent = ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 40))
            btnLyricsTransliterate.backgroundTintList = translucentAccent
            btnLyricsEdit.backgroundTintList = translucentAccent
            btnLyricsResetSearch.backgroundTintList = translucentAccent

            // Sync Lyrics Pill Container background & stroke
            (layoutLyricsControls as? MaterialCardView)?.setCardBackgroundColor(translucentAccent)
            (layoutLyricsControls as? MaterialCardView)?.strokeColor = ColorUtils.setAlphaComponent(accent, 80)

            // Sync Volume Slider popup colors
            sbVolume.progressTintList = accentTint
            sbVolume.thumbTintList = accentTint
            tvVolumeNumber.setTextColor(accent)


            tvFullTrackTitle.setTextColor(onBg)
            tvPlayerTitle.setTextColor(onBg)
            tvFullArtistName.setTextColor(onBgVariant)
            tvCurrentTime.setTextColor(onBgVariant)
            tvTotalDuration.setTextColor(onBgVariant)
            
            // Adjust drag handle tint
            (playerDragHandle as? ShapeableImageView)?.imageTintList = ColorStateList.valueOf(onBgVariant)
        }
    }

    private fun flipCard() {
        animationHelper.flipCard(
            isLyricsShowing = isLyricsShowing,
            updateLyricsVisibility = { updateLyricsVisibility(it) },
            onFlipEnd = { showing ->
                isLyricsShowing = showing
                syncPlayerState()
                // Keep the accessibility click label in sync with the face and
                // announce the change for TalkBack users.
                if (!isAdded) return@flipCard
                val label = requireContext().getString(
                    if (showing) R.string.cd_show_album_art else R.string.cd_show_lyrics
                )
                androidx.core.view.ViewCompat.replaceAccessibilityAction(
                    layoutCardContainer,
                    androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                    label
                ) { _, _ -> flipCard(); true }
                layoutCardContainer.announceForAccessibility(label)
            }
        )
    }

    private fun updateTransliterateButtonState() {
        val hasTransliteration = !transliteratedLyricsText.isNullOrBlank() && 
            transliteratedLyricsText != originalLyricsText && 
            TransliterationUtil.isAvailable()
        
        btnLyricsTransliterate.isVisible = hasTransliteration
        btnLyricsTransliterate.alpha = if (showTransliteratedLyrics) 1.0f else 0.5f
    }

    private fun applyAndParseSongLyrics(rawLyrics: String) {
        originalLyricsText = rawLyrics
        transliteratedLyricsText = TransliterationUtil.transliterateLyrics(rawLyrics)
        // After a rotation the lyric face keeps the transliteration the user had.
        val restoredTransliteration = pendingRestoreTransliteration &&
            !transliteratedLyricsText.isNullOrBlank() &&
            transliteratedLyricsText != rawLyrics
        pendingRestoreTransliteration = false
        showTransliteratedLyrics = restoredTransliteration
        updateTransliterateButtonState()
        parseLyrics(if (restoredTransliteration) transliteratedLyricsText!! else rawLyrics)
    }

    /** True while this song is still the one the lyrics request belongs to. */
    private fun isCurrentLyricsLoad(song: Song): Boolean =
        isAdded && view != null &&
            lyricsSongPath == song.path &&
            viewModel.currentPlayingSong.value?.id == song.id

    private fun updateLyricsVisibility(showingLyrics: Boolean = isLyricsShowing) {
        // Synchronous on the UI thread; the lyric-mode prefs are cached by the
        // theme collectors, so no coroutine / Flow.first() round-trip is needed
        // (the old async version could apply visibility after the flip ended).
        if (!isAdded) return
        val useOverlay = useLyricOverlayCached
        val useMinimalist = useMinimalistCached

        // The lyric tools / tap-sync offset pill belongs on the lyrics face
        // only: on the album-art face it floats over the artwork and follows
        // every track change, reading as stuck UI.
        layoutLyricsControls.isVisible = showingLyrics

        if (showingLyrics) {
            // Showing Lyrics Card
            tvLyricOverlay.isVisible = false
            tvLyricOverlay.alpha = 0f
            tvMinimalistLyric.isVisible = useMinimalist && currentLyrics.isNotEmpty()
            rvLyrics.isVisible = !useMinimalist && currentLyrics.isNotEmpty()

            if (currentLyrics.isEmpty() && layoutLyricsLoading.visibility != View.VISIBLE) {
                layoutLyricsError.visibility = View.VISIBLE
            } else if (currentLyrics.isNotEmpty()) {
                layoutLyricsError.visibility = View.GONE
                layoutLyricsLoading.visibility = View.GONE
            }
        } else {
            // Showing Album Art
            val hasOverlayText = tvLyricOverlay.text.isNotBlank()
            val shouldShowOverlay = useOverlay && activeLyricIndex != -1 && hasOverlayText
            tvLyricOverlay.isVisible = shouldShowOverlay
            if (!shouldShowOverlay) {
                tvLyricOverlay.alpha = 0f
            }
            tvMinimalistLyric.isVisible = false
            rvLyrics.isVisible = false
        }
    }

    private fun formatTime(ms: Int): String {
        val s = ms / 1000
        return "%02d:%02d".format(s / 60, s % 60)
    }

    private fun loadLyrics(song: Song) {
        // Only the newest request may touch the screen: drop the previous one.
        lyricsLoadJob?.cancel()
        lyricsPromptDialog?.dismiss()
        lyricsPromptDialog = null
        lyricsSongPath = song.path
        lyricOffsetMs = pendingRestoreOffsetMs ?: 0L
        pendingRestoreOffsetMs = null
        updateOffsetUI()

        // Clear all lyrics state immediately for the new song
        originalLyricsText = null
        transliteratedLyricsText = null
        updateLyricsList(emptyList())
        activeLyricIndex = -1
        btnLyricsPoster.isEnabled = false
        btnLyricsPoster.alpha = 0.38f
        updateTransliterateButtonState()

        tvLyricOverlay.text = ""
        tvLyricOverlay.alpha = 0f
        tvLyricOverlay.isVisible = false
        tvMinimalistLyric.text = ""
        tvMinimalistLyric.isVisible = false
        updateLyricsVisibility()

        lyricsLoadJob = viewLifecycleOwner.lifecycleScope.launch {
            layoutLyricsLoading.visibility = View.VISIBLE
            layoutLyricsError.visibility = View.GONE
            layoutSuggestionBanner.visibility = View.GONE
            rvLyrics.visibility = View.GONE
            tvMinimalistLyric.visibility = View.GONE
            
            val local = viewModel.getLyricsForSong(song.path)
            // A slow answer for a song the user already left is dropped here.
            if (!isCurrentLyricsLoad(song)) return@launch
            
            if (local != null) {
                layoutLyricsLoading.visibility = View.GONE
                applyAndParseSongLyrics(local)
                updateLyricsVisibility()
            } else {
                // Try to auto-discover online lyrics when a track is played
                val online = viewModel.fetchLyricsOnline(song.title, song.artist)
                if (!isCurrentLyricsLoad(song)) return@launch
                layoutLyricsLoading.visibility = View.GONE
                
                if (online != null && !online.lyricContent.isNullOrBlank()) {
                    originalLyricsText = null
                    transliteratedLyricsText = null
                    updateTransliterateButtonState()
                    updateLyricsList(emptyList())
                    layoutLyricsError.visibility = View.GONE
                    
                    if (isAdded && context != null) {
                        showLyricsPromptDialog(online, song)
                    }
                } else {
                    originalLyricsText = null
                    transliteratedLyricsText = null
                    updateTransliterateButtonState()
                    updateLyricsList(emptyList())
                    layoutLyricsError.visibility = View.VISIBLE
                    tvLyricsError.text = getString(R.string.no_lyrics_found_for_song)
                }
            }
        }
    }

    private fun showLyricsPromptDialog(result: LyricsResponse, song: Song) {
        val ctx = context ?: return
        // Never prompt for a song that is no longer on screen.
        if (!isCurrentLyricsLoad(song)) return
        val lyricsText = result.lyricContent ?: return

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (16 * ctx.resources.displayMetrics.density).toInt()
            setPadding(padding, padding / 2, padding, padding / 2)
        }

        val tvSub = TextView(ctx).apply {
            text = ctx.getString(R.string.i18n_found_lyrics_for, result.suggestedTitle ?: song.title, result.suggestedArtist ?: song.artist)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(ThemeUtils.getThemeColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, 0, 0, (12 * ctx.resources.displayMetrics.density).toInt())
        }
        container.addView(tvSub)

        val scrollView = ScrollView(ctx).apply {
            val maxH = (220 * ctx.resources.displayMetrics.density).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxH
            )
        }

        val tvLyrics = TextView(ctx).apply {
            text = lyricsText
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(ThemeUtils.getThemeColor(ctx, com.google.android.material.R.attr.colorOnSurface))
            setLineSpacing(0f, 1.2f)
        }
        scrollView.addView(tvLyrics)
        container.addView(scrollView)

        lyricsPromptDialog?.dismiss()
        lyricsPromptDialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.add_lyrics_prompt_title)
            .setView(container)
            .setPositiveButton(R.string.add_lyrics) { dialog, _ ->
                viewModel.saveLyrics(song.path, lyricsText)
                applyAndParseSongLyrics(lyricsText)
                layoutLyricsError.visibility = View.GONE
                layoutLyricsLoading.visibility = View.GONE
                updateLyricsVisibility()
                Toast.makeText(ctx, R.string.lyrics_applied, Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .setNeutralButton(R.string.search_another) { dialog, _ ->
                dialog.dismiss()
                showLyricsSearchDialog()
            }
            .setNegativeButton(R.string.cancel) { dialog, _ ->
                dialog.dismiss()
                layoutLyricsError.visibility = View.VISIBLE
                tvLyricsError.text = getString(R.string.no_lyrics_found_for_song)
            }
            .show()
    }

    private fun showMetadataUpdateDialog(result: LyricsResponse, song: Song) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.metadata_update_title)
            .setMessage(
                getString(
                    R.string.metadata_update_message,
                    result.suggestedTitle ?: "",
                    result.suggestedArtist ?: "",
                    result.suggestedAlbum ?: "",
                )
            )
            .setNegativeButton(R.string.metadata_update_lyrics_only) { _, _ ->
                result.lyricContent?.let { content ->
                    viewModel.saveLyrics(song.path, content)
                    applyAndParseSongLyrics(content)
                    layoutLyricsError.visibility = View.GONE
                    layoutLyricsLoading.visibility = View.GONE
                    updateLyricsVisibility()
                    Toast.makeText(context, R.string.lyrics_applied, Toast.LENGTH_SHORT).show()
                }
            }
            .setPositiveButton(R.string.metadata_update_all) { _, _ ->
                result.lyricContent?.let { content ->
                    viewModel.saveLyrics(song.path, content)
                    applyAndParseSongLyrics(content)
                    layoutLyricsError.visibility = View.GONE
                    layoutLyricsLoading.visibility = View.GONE
                    updateLyricsVisibility()
                }
                
                if (result.suggestedTitle != null && result.suggestedArtist != null) {
                    viewLifecycleOwner.lifecycleScope.launch {
                        val artUri = result.artworkUrl?.let { url -> viewModel.downloadImageToCache(requireContext(), url) }
                        viewModel.permanentUpdateSongMetadata(
                            requireContext(), song.id, result.suggestedTitle, result.suggestedArtist, result.suggestedAlbum ?: song.album,
                            artUri = artUri, path = song.path
                        )
                    }
                }
            }
            .show()
    }

    private fun parseLyrics(raw: String) {
        // One parser for every `.lrc` shape: [mm:ss], [mm:ss.xx], two stamps
        // on one line, and the [offset:] tag.
        val lines = com.music.myusiq.utils.LrcParser.parse(raw)
            .map { LyricLine(it.timeMs, it.text, words = it.words) }
        
        val sorted = lines.sortedBy { it.timeMs }
        val songDuration = viewModel.currentPlayingSong.value?.duration?.toLong()?.times(1000) ?: 0L
        
        for (i in sorted.indices) {
            val current = sorted[i]
            if (current.timeMs < 0) continue
            
            val nextTime = if (i < sorted.size - 1) sorted[i + 1].timeMs else songDuration
            current.durationMs = (nextTime - current.timeMs).coerceAtLeast(0)
            
            if (i > 0) {
                val prev = sorted[i - 1]
                current.preGapMs = (current.timeMs - (prev.timeMs + prev.durationMs)).coerceAtLeast(0)
            } else {
                current.preGapMs = current.timeMs
            }
        }
        
        updateLyricsList(sorted)
        activeLyricIndex = -1
        isAutoScrolling = true
        isUserScrollParked = false
        btnLyricsPoster.isEnabled = sorted.isNotEmpty()
        btnLyricsPoster.alpha = if (sorted.isNotEmpty()) 1.0f else 0.38f
        rvLyrics.scrollToPosition(0)

        if (sorted.isNotEmpty()) {
            layoutLyricsLoading.visibility = View.GONE
            layoutLyricsError.visibility = View.GONE
        }
        updateLyricsVisibility()
    }

    private fun updateLyricsList(newLyrics: List<LyricLine>) {
        val previousLyrics = currentLyrics
        currentLyrics = newLyrics
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = previousLyrics.size
            override fun getNewListSize() = newLyrics.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val oldLine = previousLyrics[oldItemPosition]
                val newLine = newLyrics[newItemPosition]
                return oldLine.timeMs == newLine.timeMs && oldLine.text == newLine.text
            }
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                previousLyrics[oldItemPosition] == newLyrics[newItemPosition]
        })
        diff.dispatchUpdatesTo(lyricsAdapter)
    }

    private fun updateActiveLyric(pos: Int) {
        if (currentLyrics.isEmpty()) {
            tvLyricOverlay.text = ""
            tvLyricOverlay.alpha = 0f
            tvLyricOverlay.isVisible = false
            tvMinimalistLyric.text = ""
            updateLyricsVisibility()
            return
        }
        
        val adjustedPos = pos.toLong() + effectiveLyricOffsetMs()
        var newIndex = -1
        
        // Find the active line for LRC
        if (currentLyrics.any { it.timeMs >= 0 }) {
            newIndex = currentLyrics.indexOfLast { it.timeMs <= adjustedPos }
        }

        // MediaController position jitters a few ms around line boundaries; a
        // backward dip would flip the index to the previous line for one 32ms
        // tick, re-rendering the old line with progress 0 - the sweep visibly
        // flashed back for a moment before advancing. Only roll back on a real
        // backward move (>= 200ms before the current line's start, i.e. a seek).
        if (newIndex in 0 until activeLyricIndex) {
            val activeLineStart = currentLyrics[activeLyricIndex].timeMs
            if (activeLineStart - adjustedPos < 200L) {
                newIndex = activeLyricIndex
            }
        }

        val activeColor = lyricTextColors().first

        if (newIndex != activeLyricIndex) {
            val oldIndex = activeLyricIndex
            activeLyricIndex = newIndex
            
            // Resume following the active line on change, unless the user has
            // parked the scroll to read another part of the lyrics
            if (!isUserScrollParked) {
                isAutoScrolling = true
            }
            
            if (newIndex != -1) {
                // Update UI for the active line
                val activeText = currentLyrics[activeLyricIndex].text
                tvLyricOverlay.text = activeText
                tvMinimalistLyric.text = activeText
                
                updateLyricsVisibility()
                
                // Simple fade animation for overlay
                if (tvLyricOverlay.isVisible) {
                    tvLyricOverlay.animate().cancel()
                    tvLyricOverlay.alpha = 0f
                    tvLyricOverlay.animate().alpha(1f).setDuration(250).start()
                }
                
                if (tvMinimalistLyric.isVisible) {
                    tvMinimalistLyric.animate().cancel()
                    tvMinimalistLyric.alpha = 0f
                    tvMinimalistLyric.animate().alpha(1f).setDuration(250).start()
                }
            } else {
                tvLyricOverlay.text = ""
                tvLyricOverlay.alpha = 0f
                tvLyricOverlay.isVisible = false
                tvMinimalistLyric.text = ""
                updateLyricsVisibility()
            }
            
            if (oldIndex != -1) lyricsAdapter.notifyItemChanged(oldIndex)
            if (activeLyricIndex != -1) lyricsAdapter.notifyItemChanged(activeLyricIndex)
            
            if (isAutoScrolling && activeLyricIndex != -1) {
                smoothScrollToCenter(activeLyricIndex)
            }
        }

        // Smooth progress update for the active line and countdown for the next
        if (activeLyricIndex != -1) {
            val holder = rvLyrics.findViewHolderForAdapterPosition(activeLyricIndex) as? LyricsAdapter.ViewHolder
            holder?.updateProgress(adjustedPos, activeColor)
        }
        
        val nextIndex = activeLyricIndex + 1
        if (nextIndex < currentLyrics.size) {
            val nextLyric = currentLyrics[nextIndex]
            val timeToNext = nextLyric.timeMs - adjustedPos
            if (nextLyric.preGapMs > 3000) {
                val nextHolder = rvLyrics.findViewHolderForAdapterPosition(nextIndex) as? LyricsAdapter.ViewHolder
                nextHolder?.updateCountdown(timeToNext, activeColor)
            } else {
                val nextHolder = rvLyrics.findViewHolderForAdapterPosition(nextIndex) as? LyricsAdapter.ViewHolder
                nextHolder?.layoutCountdown?.visibility = View.GONE
            }
        } else if (activeLyricIndex == -1 && currentLyrics.isNotEmpty()) {
            // First track intro countdown
            val firstLyric = currentLyrics[0]
            val timeToFirst = firstLyric.timeMs - adjustedPos
            if (firstLyric.preGapMs > 2000) {
                val firstHolder = rvLyrics.findViewHolderForAdapterPosition(0) as? LyricsAdapter.ViewHolder
                firstHolder?.updateCountdown(timeToFirst, activeColor)
            }
        }
    }

    /**
     * How much of [lyric] is already sung, from its word stamps.
     *
     * The reveal is a character fraction, which is exactly what the lyric view
     * draws, so a word lights when its own stamp passes. The loop allocates
     * nothing: this runs on every position tick. Returns -1 when the line has
     * no word tags, so the caller keeps the old time-based sweep.
     */
    private fun wordProgress(lyric: LyricLine, posMs: Long): Float {
        val words = lyric.words
        val length = lyric.text.length
        if (words.isEmpty() || length <= 0) return -1f
        var sungTo = 0
        for (index in words.indices) {
            if (posMs < words[index].timeMs) break
            sungTo = words[index].end
        }
        return (sungTo.toFloat() / length).coerceIn(0f, 1f)
    }

    private fun smoothScrollToCenter(position: Int) {
        val layoutManager = rvLyrics.layoutManager as? LinearLayoutManager ?: return
        val scroller = object : LinearSmoothScroller(requireContext()) {
            override fun calculateDtToFit(viewStart: Int, viewEnd: Int, boxStart: Int, boxEnd: Int, snapPreference: Int): Int {
                return (boxStart + (boxEnd - boxStart) / 2) - (viewStart + (viewEnd - viewStart) / 2)
            }
            override fun calculateSpeedPerPixel(displayMetrics: DisplayMetrics): Float {
                return 150f / displayMetrics.densityDpi
            }
        }
        scroller.targetPosition = position
        layoutManager.startSmoothScroll(scroller)
    }

    /** WCAG contrast ratio between two colours (1.0 to 21.0). */
    private fun contrastRatio(foreground: Int, background: Int): Double {
        val a = ColorUtils.calculateLuminance(foreground) + 0.05
        val b = ColorUtils.calculateLuminance(background) + 0.05
        return if (a > b) a / b else b / a
    }

    /**
     * The lyric card's surface, taken from the theme.
     *
     * The lyric tools are drawn white, so a bright theme surface (Light) is
     * taken down to the same dark stage the card always had; a palette surface
     * is already dark and is used as it is.
     */
    private fun resolveLyricsStageColor(): Int {
        val ctx = context ?: return lyricsStageColor
        val base = ThemeUtils.getThemeColor(ctx, com.google.android.material.R.attr.colorSurfaceVariant)
        return if (ColorUtils.calculateLuminance(base) > 0.10) {
            ColorUtils.blendARGB(base, Color.BLACK, 0.85f)
        } else {
            base
        }
    }

    /**
     * Active and inactive lyric colours for the card surface.
     *
     * Each candidate is checked against the surface, so the active line is never
     * the least readable line on the page: the artwork accent is used when it
     * passes, then the theme primary, then the theme on-surface text.
     */
    private fun lyricTextColors(): Pair<Int, Int> {
        val stage = if (lyricsStageColor == Color.TRANSPARENT) resolveLyricsStageColor() else lyricsStageColor
        val ctx = context
        val vibrant = viewModel.currentVibrantColor.value
        val primary = if (ctx != null) {
            ThemeUtils.getThemeColor(ctx, androidx.appcompat.R.attr.colorPrimary)
        } else {
            Color.WHITE
        }
        val onSurface = if (ctx != null) {
            ThemeUtils.getThemeColor(ctx, android.R.attr.textColorPrimary)
        } else {
            Color.WHITE
        }
        val onSurfaceVariant = if (ctx != null) {
            ThemeUtils.getThemeColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant)
        } else {
            Color.LTGRAY
        }
        val fallback = if (ColorUtils.calculateLuminance(stage) < 0.5) Color.WHITE else Color.BLACK

        val active = when {
            vibrant != null && contrastRatio(vibrant, stage) >= 4.5 -> vibrant
            contrastRatio(primary, stage) >= 4.5 -> primary
            contrastRatio(onSurface, stage) >= 4.5 -> onSurface
            else -> fallback
        }
        val inactive = when {
            contrastRatio(onSurfaceVariant, stage) >= 4.5 -> onSurfaceVariant
            contrastRatio(onSurface, stage) >= 4.5 -> onSurface
            else -> fallback
        }
        return active to inactive
    }

    /** Tints the lyric card from the theme and repaints the lines when it moves. */
    private fun applyLyricsStageColors() {
        if (!isAdded || !::layoutLyricsBack.isInitialized) return
        val stage = resolveLyricsStageColor()
        if (stage == lyricsStageColor) return
        lyricsStageColor = stage
        layoutLyricsBack.backgroundTintList = ColorStateList.valueOf(stage)
        if (::lyricsAdapter.isInitialized && currentLyrics.isNotEmpty()) {
            lyricsAdapter.notifyItemRangeChanged(0, currentLyrics.size)
        }
    }

    /**
     * Puts back the face, the offset and the two toggles from before a rotation.
     * The offset and the transliteration are re-applied by the first lyrics
     * load, because loadLyrics() clears both for the new song.
     */
    private fun restorePlayerState(savedInstanceState: Bundle?) {
        // The view model outlives a rotation, so it is the source of truth; the
        // Bundle only covers a process restart.
        val fromBundle = if (savedInstanceState != null) {
            PlayerUiState(
                lyricsFace = savedInstanceState.getBoolean(STATE_LYRICS_FACE, false),
                offsetMs = savedInstanceState.getLong(STATE_LYRIC_OFFSET_MS, 0L),
                transliterated = savedInstanceState.getBoolean(STATE_TRANSLITERATED, false),
                remainingTime = savedInstanceState.getBoolean(STATE_REMAINING_TIME, false),
            )
        } else {
            null
        }
        // The activity keeps the view model across a rotation, so a state that
        // is not the default one is the truth, even when the Bundle disagrees.
        val state = viewModel.playerUiState.takeIf { it != PlayerUiState() }
            ?: fromBundle
            ?: viewModel.playerUiState
        isLyricsShowing = state.lyricsFace
        lyricOffsetMs = state.offsetMs
        // loadLyrics() resets the offset for a new song; it has to keep this one.
        pendingRestoreOffsetMs = state.offsetMs
        pendingRestoreTransliteration = state.transliterated
        isShowingRemainingTime = state.remainingTime
        viewModel.playerUiState = state
        updateOffsetUI()
        updateDurationDisplay()

        // The face is drawn by AnimationHelper, so setting the flag alone left
        // the album art on screen after a rotation.
        if (state.lyricsFace) {
            view?.post {
                if (!isAdded || view == null) return@post
                animationHelper.setFace(true)
                updateLyricsVisibility(true)
            }
        }
    }

    /** Writes the player page state where a rotation cannot lose it. */
    private fun syncPlayerState() {
        viewModel.playerUiState = PlayerUiState(
            lyricsFace = isLyricsShowing,
            offsetMs = lyricOffsetMs,
            transliterated = showTransliteratedLyrics,
            remainingTime = isShowingRemainingTime,
        )
    }

    private fun updateOffsetUI() {
        val seconds = effectiveLyricOffsetMs() / 1000f
        tvLyricsOffset.text = if (seconds > 0) "+%.1fs".format(seconds) else "%.1fs".format(seconds)
    }

    /** Global offset from Lyrics settings, on top of the in-player per-song offset. */
    private fun effectiveLyricOffsetMs(): Long {
        val global = context?.let {
            com.music.myusiq.utils.MyusiqPrefs.globalLyricOffsetMs(it)
        } ?: 0L
        return lyricOffsetMs + global
    }

    private fun showLyricsEditorDialog() {
        com.music.myusiq.ui.components.LyricEditorBottomSheet.newInstance()
            .show(childFragmentManager, com.music.myusiq.ui.components.LyricEditorBottomSheet.TAG)
    }

    private fun showLyricsSearchDialog() {
        val song = viewModel.currentPlayingSong.value ?: return
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_search_lyrics, null)
        val etTitle = dialogView.findViewById<TextInputEditText>(R.id.etSearchTitle)
        val etArtist = dialogView.findViewById<TextInputEditText>(R.id.etSearchArtist)
        val btnSearch = dialogView.findViewById<View>(R.id.btnPerformSearch)
        val btnReset = dialogView.findViewById<View>(R.id.btnResetSearch)
        val progress = dialogView.findViewById<View>(R.id.progressSearch)
        val rvResults = dialogView.findViewById<RecyclerView>(R.id.rvSearchResults)
        
        etTitle.setText(song.title)
        etArtist.setText(song.artist)
        
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.search_online)
            .setView(dialogView)
            .setNegativeButton(R.string.close, null)
            .show()

        val adapter = LyricsSearchAdapter { result ->
            val content = result.lyricContent
            if (content != null) {
                viewModel.saveLyrics(song.path, content)
                parseLyrics(content)
                layoutLyricsError.visibility = View.GONE
                layoutLyricsLoading.visibility = View.GONE
                updateLyricsVisibility()
                Toast.makeText(context, R.string.lyrics_applied, Toast.LENGTH_SHORT).show()
                
                // Show metadata update dialog after applying lyrics
                if (result.suggestedTitle != null && result.suggestedArtist != null) {
                    showMetadataUpdateDialog(result, song)
                }
                
                dialog.dismiss()
            }
        }
        rvResults.layoutManager = LinearLayoutManager(requireContext())
        rvResults.adapter = adapter

        btnSearch.setOnClickListener {
            val t = etTitle.text?.toString().orEmpty()
            val a = etArtist.text?.toString().orEmpty()
            
            progress.visibility = View.VISIBLE
            rvResults.visibility = View.GONE
            
            viewLifecycleOwner.lifecycleScope.launch {
                val results = viewModel.searchLyricsOnline(t, a)
                progress.visibility = View.GONE
                if (results.isNotEmpty()) {
                    adapter.submitList(results)
                    rvResults.visibility = View.VISIBLE
                } else {
                    Toast.makeText(context, R.string.no_matches_found_lyrics, Toast.LENGTH_SHORT).show()
                }
            }
        }
        
        btnReset.setOnClickListener {
            etTitle.setText(song.title)
            etArtist.setText(song.artist)
        }
    }

    private inner class LyricsSearchAdapter(private val onSelected: (LyricsResponse) -> Unit) : RecyclerView.Adapter<LyricsSearchAdapter.ViewHolder>() {
        private var results: List<LyricsResponse> = emptyList()
        
        fun submitList(newResults: List<LyricsResponse>) {
            val previousResults = results
            results = newResults.toList()
            val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize() = previousResults.size
                override fun getNewListSize() = results.size
                override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                    previousResults[oldItemPosition] == results[newItemPosition]
                override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                    previousResults[oldItemPosition] == results[newItemPosition]
            })
            diff.dispatchUpdatesTo(this)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ViewHolder(LayoutInflater.from(parent.context).inflate(android.R.layout.simple_list_item_2, parent, false))
        
        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = results[position]
            val tv1 = holder.itemView.findViewById<TextView>(android.R.id.text1)
            val tv2 = holder.itemView.findViewById<TextView>(android.R.id.text2)
            
            tv1.text = item.suggestedTitle
            tv2.text = "${item.suggestedArtist} • ${item.suggestedAlbum}"
            
            holder.itemView.setOnClickListener { onSelected(item) }
        }
        
        override fun getItemCount() = results.size
        inner class ViewHolder(v: View) : RecyclerView.ViewHolder(v)
    }

    private fun animateButton(view: View) {
        animationHelper.animateButton(view)
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun setupSeekButtons() {
        var isLongPressing = false
        val seekRunnable = object : Runnable {
            override fun run() {
                if (isLongPressing) {
                    if (btnForward.isPressed) viewModel.fastForward(5000)
                    else if (btnRewind.isPressed) viewModel.fastRewind(5000)
                    volumeHandler.postDelayed(this, 300)
                }
            }
        }

        val touchListener = View.OnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    isLongPressing = false
                    volumeHandler.postDelayed({
                        if (v.isPressed) {
                            isLongPressing = true
                            volumeHandler.post(seekRunnable)
                        }
                    }, 500)
                    animateButton(v)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!isLongPressing && event.action == MotionEvent.ACTION_UP) {
                        if (v.id == R.id.btnFullForward) viewModel.fastForward(5000)
                        else viewModel.fastRewind(5000)
                    }
                    isLongPressing = false
                    volumeHandler.removeCallbacks(seekRunnable)
                }
            }
            false
        }

        btnForward.setOnTouchListener(touchListener)
        btnRewind.setOnTouchListener(touchListener)
    }

    private fun setupVolumeControl() {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        sbVolume.max = max
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        sbVolume.progress = current
        updateVolumeText(current, max)

        sbVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) { 
                if (f) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, p, 0)
                    updateVolumeText(p, max)
                    resetVolumeTimer()
                }
            }
            override fun onStartTrackingTouch(s: SeekBar?) { resetVolumeTimer() }
            override fun onStopTrackingTouch(s: SeekBar?) { resetVolumeTimer() }
        })

        btnVolumeToggle.setOnClickListener {
            if (layoutSliderExpandable.isVisible) {
                hideVolumePanelAnimated()
            } else {
                showVolumePanelAnimated()
            }
        }
        
        gestureHelper.setupRootView(requireView())
        
        view?.findViewById<View>(R.id.playerPageBackground)?.setOnClickListener {
            if ((activity as? MainActivity)?.isPlayerCollapsed() == true) {
                (activity as? MainActivity)?.expandFullPlayer()
            } else {
                closeAllPopups()
            }
        }
    }

    /** Grows the volume pill out of the volume icon (bottom-left pivot). */
    private fun showVolumePanelAnimated() {
        layoutSliderExpandable.isVisible = true
        layoutSliderExpandable.post {
            if (!isAdded) return@post
            layoutSliderExpandable.pivotX = 0f
            layoutSliderExpandable.pivotY = layoutSliderExpandable.height * 0.5f
            layoutSliderExpandable.scaleX = 0f
            layoutSliderExpandable.scaleY = 0f
            layoutSliderExpandable.alpha = 0f
            layoutSliderExpandable.animate()
                .scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(240)
                .setInterpolator(OvershootInterpolator(0.9f))
                .start()
        }
        resetVolumeTimer()
    }

    /** Shrinks the volume pill back into the volume icon. */
    private fun hideVolumePanelAnimated() {
        volumeHideRunnable?.let { volumeHandler.removeCallbacks(it) }
        layoutSliderExpandable.animate()
            .scaleX(0f).scaleY(0f).alpha(0f)
            .setDuration(200)
            .withEndAction {
                layoutSliderExpandable.visibility = View.GONE
                layoutSliderExpandable.scaleX = 1f
                layoutSliderExpandable.scaleY = 1f
                layoutSliderExpandable.alpha = 1f
            }
            .start()
    }

    private fun closeAllPopups() {
        if (layoutSliderExpandable.isVisible) {
            hideVolumePanelAnimated()
        }
        if (layoutSuggestionBanner.isVisible) {
            layoutSuggestionBanner.visibility = View.GONE
        }
    }

    private fun updateVolumeText(current: Int, max: Int) {
        val pct = if (max > 0) (current * 100) / max else 0
        tvVolumeNumber.text = "$pct%"
    }

    private fun resetVolumeTimer() {
        volumeHideRunnable?.let { volumeHandler.removeCallbacks(it) }
        volumeHideRunnable = Runnable {
            if (isAdded) {
                hideVolumePanelAnimated()
            }
        }
        volumeHandler.postDelayed(volumeHideRunnable!!, 5000)
    }

    private fun startLivingBackground(color: Int?) {
        animationHelper.startLivingBackground(color, isBlurredModeCached)
    }

    private inner class LyricsAdapter : RecyclerView.Adapter<LyricsAdapter.ViewHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = 
            ViewHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_lyric_line, parent, false))
        
        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(position)
        }
        
        override fun getItemCount() = currentLyrics.size

        inner class ViewHolder(v: View) : RecyclerView.ViewHolder(v) {
            private val tvLine: LyricLineView = v.findViewById(R.id.tvLyricLine)
            // not private: updateActiveLyric() hides the dots from outside on
            // every position tick; a cached reference beats a per-tick findViewById
            val layoutCountdown: View = v.findViewById(R.id.layoutCountdownDots)
            private val dot1: View = v.findViewById(R.id.dot1)
            private val dot2: View = v.findViewById(R.id.dot2)
            private val dot3: View = v.findViewById(R.id.dot3)

            fun bind(position: Int) {
                val lyric = currentLyrics[position]
                tvLine.text = lyric.text
                
                val isActive = position == activeLyricIndex
                val (activeLineColor, inactiveLineColor) = lyricTextColors()
                val color = if (isActive) activeLineColor else inactiveLineColor
                val textSizePx = itemView.context.resources.getDimension(if (isActive) R.dimen.text_size_lyric_active else R.dimen.text_size_lyric_inactive)
                // The inactive colour is already a quiet tone; 0.5 alpha on top
                // of it sank the line to about 2:1 on a dark card.
                val alpha = if (isActive) 1.0f else 0.75f
                
                tvLine.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textSizePx)
                tvLine.alpha = alpha
                tvLine.setTypeface(null, if (isActive) Typeface.BOLD else Typeface.NORMAL)
                tvLine.setActive(isActive, isLyricFocusBlurCached)
                
                if (isActive && lyric.durationMs > 0) {
                    val adjusted = viewModel.currentPosition.value + effectiveLyricOffsetMs()
                    // Enhanced LRC carries the start of every word, so the
                    // reveal can follow the voice instead of a flat sweep.
                    val wordFraction = wordProgress(lyric, adjusted)
                    val progress = if (wordFraction >= 0f) {
                        wordFraction
                    } else {
                        (adjusted - lyric.timeMs).toFloat() / lyric.durationMs
                    }
                    tvLine.setProgress(progress, color, inactiveLineColor)
                } else {
                    tvLine.setProgress(0f, color, inactiveLineColor)
                }

                // Countdown logic: Show dots if this line has a significant pre-gap
                val nextIndex = activeLyricIndex + 1
                if (position == nextIndex && nextIndex < currentLyrics.size) {
                    val nextLyric = currentLyrics[nextIndex]
                    val adjustedPos = viewModel.currentPosition.value + effectiveLyricOffsetMs()
                    val timeToNext = nextLyric.timeMs - adjustedPos
                    
                    if (nextLyric.preGapMs > 3000) {
                        layoutCountdown.visibility = View.VISIBLE
                        updateCountdown(timeToNext, color)
                    } else {
                        layoutCountdown.visibility = View.GONE
                    }
                } else if (activeLyricIndex == -1 && position == 0 && currentLyrics.isNotEmpty()) {
                    // Handle intro gap for the very first line
                    val firstLyric = currentLyrics[0]
                                            val timeToFirst = firstLyric.timeMs - (viewModel.currentPosition.value + effectiveLyricOffsetMs())
                    if (firstLyric.preGapMs > 2000) {
                        layoutCountdown.visibility = View.VISIBLE
                        updateCountdown(timeToFirst, color)
                    } else {
                        layoutCountdown.visibility = View.GONE
                    }
                } else {
                    layoutCountdown.visibility = View.GONE
                }

                itemView.setOnClickListener {
                    val isTapToSeekEnabled =
                        com.music.myusiq.utils.MyusiqPrefs.isTapLyricToSeekEnabled(itemView.context)
                    if (isTapToSeekEnabled && lyric.timeMs >= 0) {
                        val targetMs = (lyric.timeMs - effectiveLyricOffsetMs()).coerceAtLeast(0L)
                        viewModel.seekTo(targetMs.toInt())
                        itemView.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    } else {
                        flipCard()
                    }
                }
            }

            fun updateProgress(pos: Long, activeColor: Int) {
                val index = layoutPosition
                // A rebound or removed row has no position; indexing the list
                // with NO_POSITION crashed the ticker.
                if (index !in currentLyrics.indices) return
                val lyric = currentLyrics[index]
                if (lyric.durationMs <= 0) return
                val wordFraction = wordProgress(lyric, pos)
                val progress = if (wordFraction >= 0f) {
                    wordFraction
                } else {
                    (pos - lyric.timeMs).toFloat() / lyric.durationMs
                }
                tvLine.setProgress(progress, activeColor, lyricTextColors().second)
            }

            fun updateCountdown(timeToNext: Long, activeColor: Int) {
                layoutCountdown.visibility = View.VISIBLE
                dot1.alpha = if (timeToNext <= 3000) 1.0f else 0.3f
                dot2.alpha = if (timeToNext <= 2000) 1.0f else 0.3f
                dot3.alpha = if (timeToNext <= 1000) 1.0f else 0.3f
                
                dot1.backgroundTintList = ColorStateList.valueOf(activeColor)
                dot2.backgroundTintList = ColorStateList.valueOf(activeColor)
                dot3.backgroundTintList = ColorStateList.valueOf(activeColor)
            }
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == "android.media.VOLUME_CHANGED_ACTION") {
                val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                sbVolume.progress = current
                updateVolumeText(current, max)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        visualizerComponent.onResume()
        // A rotation rebuilds this view, and the activity then pushes the sheet
        // offset, which draws the card on the album-art face again. Put the
        // saved face and offset back on the first frame after that.
        view?.post { restoreSavedFace() }
        try {
            requireContext().registerReceiver(volumeReceiver,
                IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            )
            
            // Refresh volume UI on resume (handles Bluetooth connection changes while app was backgrounded)
            view?.postDelayed({
                if (isAdded) {
                    val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    sbVolume.progress = current
                    updateVolumeText(current, max)
                }
            }, 500)
        } catch (e: Exception) {
            Log.e("PlayerFragment", "Error registering volume receiver", e)
        }
    }

    override fun onPause() {
        super.onPause()
        visualizerComponent.onPause()
        try {
            requireContext().unregisterReceiver(volumeReceiver)
        } catch (e: Exception) {
            Log.e("PlayerFragment", "Error unregistering volume receiver", e)
        }
    }

    fun resetAdaptiveColors() {
        val context = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.currentVibrantColor.value = null
            viewModel.currentBgColor.value = null
            viewModel.currentOnBgColor.value = null
            (activity as? MainActivity)?.refreshMiniPlayerTint()
            setTransitionAlpha(animationHelper.getCurrentAlphaOffset())
            
            val themeBg = ThemeUtils.getThemeColor(context, android.R.attr.colorBackground)
            view?.findViewById<View>(R.id.playerPageBackground)?.setBackgroundColor(themeBg)
            
            // Clear blurred background (respecting the collapsed mini-bar floor
            // so the dimmed blurred art stays visible after a theme/style change)
            ivBlurredBackground.alpha = if (isBlurredModeCached) {
                0.45f + 0.55f * animationHelper.getCurrentAlphaOffset()
            } else 0f
            
            if (!isBlurredModeCached) {
                startLivingBackground(null)
            }
            
            syncControlTints()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        syncPlayerState()
        // A rotation or a split-screen resize used to send the user back to the
        // artwork face at offset 0 with their lyric options lost.
        outState.putBoolean(STATE_LYRICS_FACE, isLyricsShowing)
        outState.putLong(STATE_LYRIC_OFFSET_MS, lyricOffsetMs)
        outState.putBoolean(STATE_TRANSLITERATED, showTransliteratedLyrics)
        outState.putBoolean(STATE_REMAINING_TIME, isShowingRemainingTime)
    }

    /** Re-applies the face and the offset from the state the player keeps. */
    private fun restoreSavedFace() {
        if (!isAdded || view == null || !::animationHelper.isInitialized) return
        val saved = viewModel.playerUiState
        if (saved.lyricsFace != isLyricsShowing) {
            isLyricsShowing = saved.lyricsFace
            animationHelper.setFace(saved.lyricsFace)
            updateLyricsVisibility(saved.lyricsFace)
        }
        if (saved.offsetMs != lyricOffsetMs) {
            lyricOffsetMs = saved.offsetMs
            pendingRestoreOffsetMs = saved.offsetMs
            updateOffsetUI()
        }
    }

    override fun onDestroyView() {
        // A prompt or a lyric load must not outlive the view it was built for.
        lyricsLoadJob?.cancel()
        lyricsLoadJob = null
        lyricsPromptDialog?.dismiss()
        lyricsPromptDialog = null
        try {
            if (::ivFullAlbumArt.isInitialized) {
                Glide.with(this).clear(ivFullAlbumArt)
                ivFullAlbumArt.setImageDrawable(null)
            }
            if (::ivBlurredBackground.isInitialized) {
                Glide.with(this).clear(ivBlurredBackground)
                ivBlurredBackground.setImageDrawable(null)
            }
        } catch (_: Exception) {}
        visualizerComponent.release()
        animationHelper.cancelBackgroundAnimation()
        super.onDestroyView()
    }

    private companion object {
        const val STATE_LYRICS_FACE = "player_state_lyrics_face"
        const val STATE_LYRIC_OFFSET_MS = "player_state_lyric_offset_ms"
        const val STATE_TRANSLITERATED = "player_state_transliterated"
        const val STATE_REMAINING_TIME = "player_state_remaining_time"
    }
}
