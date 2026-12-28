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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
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
    private lateinit var btnEqToggle: MaterialButton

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
    /** The face currently painted, updated at the flip midpoint and at flip end. */
    private var lyricsFaceShowing: Boolean = false
    private var lastAnimatedSongId: Long = -1L
    /** Last artwork-refresh key (song id + stamp) applied to the playing cover. */
    private var lastArtworkRefreshKey: String = ""
    private var isShowingRemainingTime = false
    private var isBlurredModeCached: Boolean = false
    /** The adaptive colours switch, kept so the lyrics repaint at once. */
    private var useAdaptiveCached: Boolean = true
    private var artworkRequestGeneration: Int = 0
    /** True while the player page folds down into the mini bar, or opens again. */
    private var isPlayerFolding = false
    private var scrollTapDownX = 0f
    private var scrollTapDownY = 0f
    private var scrollTapMoved = false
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
        // While the sheet folds, the page is a moving strip over the Tracks
        // list. The pinned lyric and the quality badge used to stay at full
        // size over that list, so the fold is now a state of its own.
        setPlayerFolding(alpha > 0.001f && alpha < 0.999f)
        // Player is collapsing (drag-down or auto-collapse): abort any in-flight
        // flip so its rotation animation cannot fight the collapse transform, and
        // return the card to the album-art face for the morph.
        if (alpha < animationHelper.getCurrentAlphaOffset() - 0.05f) {
            if (isLyricsShowing) {
                isLyricsShowing = false
                lyricsFaceShowing = false
                updateLyricsVisibility(false)
            }
            animationHelper.cancelFlip()
        }
        // In the collapsed mini bar the full-page controls are invisible. The
        // drag handle is still on top of the bar centre, so clear its click
        // target to let a tap there bubble to the scroll view and expand.
        val collapsed = alpha <= 0.001f
        if (::playerDragHandle.isInitialized) {
            playerDragHandle.isClickable = !collapsed
            playerDragHandle.isFocusable = !collapsed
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

    /**
     * Marks the fold, and keeps the lyric overlay off the screen while it runs.
     * The overlay and the single-line lyric are pinned to the card, so they
     * stayed at full size and opacity over the Tracks list.
     */
    private fun setPlayerFolding(folding: Boolean) {
        if (folding == isPlayerFolding) return
        isPlayerFolding = folding
        if (!::tvLyricOverlay.isInitialized) return
        if (folding) {
            tvLyricOverlay.animate().cancel()
            tvLyricOverlay.alpha = 0f
            tvLyricOverlay.isVisible = false
            if (::tvMinimalistLyric.isInitialized) {
                tvMinimalistLyric.animate().cancel()
                tvMinimalistLyric.alpha = 0f
                tvMinimalistLyric.isVisible = false
            }
        } else {
            updateLyricsVisibility()
        }
    }

    private fun updateDurationDisplay() {
        val song = viewModel.currentPlayingSong.value ?: return
        val pos = viewModel.currentPosition.value
        val display = if (isShowingRemainingTime) {
            // UI 24: say what the number means instead of a bare minus.
            val remaining = max(0, song.duration - pos)
            getString(R.string.player_time_left, formatTime(remaining))
        } else {
            formatTime(song.duration)
        }
        tvTotalDuration.text = display
        // The value toggles between total and remaining; expose the current
        // state to TalkBack instead of only the raw digits.
        androidx.core.view.ViewCompat.setStateDescription(tvTotalDuration, display)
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
    /**
     * The lightest colour of the blurred cover. This is the worst case behind
     * the controls while the blurred background is on, so the contrast check
     * uses it instead of the flat page colour.
     */
    private var blurSurfaceColor: Int? = null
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
        parentFragmentManager.setFragmentResultListener(
            com.music.myusiq.ui.components.LyricEditorBottomSheet.RESULT_LYRICS_SAVED,
            viewLifecycleOwner,
        ) { _, result ->
            val savedPath = result.getString(com.music.myusiq.ui.components.LyricEditorBottomSheet.ARG_SONG_PATH)
            val current = viewModel.currentPlayingSong.value
            if (current != null && (savedPath == null || savedPath == current.path)) {
                loadLyrics(current)
            }
        }
        setupViewModelObservers()
        setupVolumeControl()
        
        visualizerComponent.setup(viewLifecycleOwner)

        // The player scroll fills the sheet to the screen edge. Add the system
        // navigation-bar inset to its bottom padding so the last control row
        // stays above the navigation bar instead of sitting behind it.
        val playerScroll = view?.findViewById<View>(R.id.playerScroll)
            ?: view?.findViewById(R.id.playerLandscapeScroll)
        val baseScrollBottomPadding = playerScroll?.paddingBottom ?: 0
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            playerDragHandle.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = systemBars.top
            }
            playerScroll?.setPadding(
                playerScroll.paddingLeft,
                playerScroll.paddingTop,
                playerScroll.paddingRight,
                baseScrollBottomPadding + systemBars.bottom,
            )
            insets
        }

        // The portrait column must fit on first open: the transport and utility
        // rows cannot sit below the fold. Keep the cover as large as the space
        // allows, shrinking it only when the window is short or fonts are large;
        // the ScrollView still covers extreme split-screen sizes.
        val portraitScroll = view?.findViewById<ScrollView>(R.id.playerScroll)
        val portraitContent = view?.findViewById<View>(R.id.playerScrollContent)
        val utilityControls = view?.findViewById<View>(R.id.layoutUtilityControls)
        val coverCard = view?.findViewById<View>(R.id.layoutCardContainer)
        if (portraitScroll != null && portraitContent != null &&
            utilityControls != null && coverCard != null
        ) {
            val fitCoverToViewport = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                val main = activity as? MainActivity ?: return@OnLayoutChangeListener
                if (main.isPlayerCollapsed()) return@OnLayoutChangeListener
                val metrics = resources.displayMetrics
                if (portraitScroll.height < metrics.heightPixels * 0.75f) return@OnLayoutChangeListener
                val cardParams = coverCard.layoutParams as ViewGroup.MarginLayoutParams
                val contentWidth = portraitContent.width
                if (contentWidth <= 0) return@OnLayoutChangeListener
                val maxCard = contentWidth - cardParams.leftMargin - cardParams.rightMargin
                val availableHeight = portraitScroll.height -
                    portraitScroll.paddingTop - portraitScroll.paddingBottom
                val utilityParams = utilityControls.layoutParams as ViewGroup.MarginLayoutParams
                val overhead = coverCard.top +
                    (utilityControls.bottom + utilityParams.bottomMargin - coverCard.bottom)
                if (maxCard <= 0 || availableHeight <= 0 || overhead <= 0) {
                    return@OnLayoutChangeListener
                }
                val minCard = (160f * metrics.density).toInt().coerceAtMost(maxCard)
                val target = (availableHeight - overhead).coerceIn(minCard, maxCard)
                if (cardParams.width != target || cardParams.height != target) {
                    cardParams.width = target
                    cardParams.height = target
                    coverCard.layoutParams = cardParams
                }
            }
            portraitScroll.addOnLayoutChangeListener(fitCoverToViewport)
            portraitContent.addOnLayoutChangeListener(fitCoverToViewport)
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
        btnEqToggle = view.findViewById(R.id.btnEqToggle)
        btnEqToggle.setOnClickListener { showQuickEqDialog() }
        updateEqButton()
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
    private var seekStarterRunnable: Runnable? = null
    private var seekRepeatRunnable: Runnable? = null
    private var resumeVolumeRefreshRunnable: Runnable? = null
    private var isSeekLongPressing = false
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

        // A tap or drag anywhere on the 48 dp+ strip moves the bar. The new time
        // is shown while the finger moves; the seek itself happens once, on
        // release, so the audio does not chase the finger.
        waveformSeekBar.onSeekPreview = { targetMs ->
            tvCurrentTime.text = formatTime(targetMs.toInt())
        }
        val seekToProgress: (Float) -> Unit = { progress ->
            viewModel.currentPlayingSong.value?.let { song ->
                val target = (progress * song.duration).toInt()
                tvCurrentTime.text = formatTime(target)
                viewModel.seekTo(target)
                waveformSeekBar.durationMs = song.duration.toLong()
            }
        }
        // A screen reader moves the bar through the listener; a finger through
        // the commit. Both land on the same seek.
        waveformSeekBar.onSeekBarChangeListener = seekToProgress
        waveformSeekBar.onSeekCommit = seekToProgress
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
            persistLyricOffset()
            updateActiveLyric(viewModel.currentPosition.value)
            syncPlayerState()
        }
        btnLyricsMinus.setOnClickListener {
            lyricOffsetMs -= 500
            updateOffsetUI()
            persistLyricOffset()
            updateActiveLyric(viewModel.currentPosition.value)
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
                        val showBlur = com.music.myusiq.utils.AdaptiveColorPolicy
                            .showCoverBlur(useBlurred)
                        ivBlurredBackground.isVisible = showBlur
                        val bgView = view?.findViewById<View>(R.id.playerPageBackground)
                        if (showBlur) {
                            animationHelper.cancelBackgroundAnimation()
                            updateBlurredBackground(viewModel.currentPlayingSong.value)
                            setTransitionAlpha(animationHelper.getCurrentAlphaOffset())
                        } else {
                            ivBlurredBackground.alpha = 0f
                            if (animationHelper.getCurrentAlphaOffset() > 0.9f) bgView?.alpha = 1f
                            if (useAdaptiveCached) {
                                viewModel.currentBgColor.value?.let { startLivingBackground(it) }
                            }
                            setTransitionAlpha(animationHelper.getCurrentAlphaOffset())
                        }
                    }
                }
                launch {
                    viewModel.settingsChangedSignal.collectLatest {
                        // Refresh cached settings when signaled
                        useAdaptiveCached = themeManager.useAlbumArtThemingFlow.first()
                        animationHelper.useAdaptiveColors = useAdaptiveCached
                        isBlurredModeCached = themeManager.useBlurredBackgroundFlow.first()
                        val showBlur = com.music.myusiq.utils.AdaptiveColorPolicy
                            .showCoverBlur(isBlurredModeCached)
                        ivBlurredBackground.isVisible = showBlur
                        if (!showBlur) ivBlurredBackground.alpha = 0f
                        if (showBlur) {
                            updateBlurredBackground(viewModel.currentPlayingSong.value)
                        }
                        // Reload the cover palette for the current theme on a
                        // System light/dark change instead of keeping the cache.
                        lastAnimatedSongId = -1L
                        updateSongUI(viewModel.currentPlayingSong.value)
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
                        useAdaptiveCached = useAdaptive
                        animationHelper.useAdaptiveColors = useAdaptive
                        // The switch must repaint the whole page on the spot.
                        if (!useAdaptive) {
                            artButtonColor = null
                            viewModel.currentVibrantColor.value = null
                            viewModel.currentBgColor.value = null
                            viewModel.currentOnBgColor.value = null
                            animationHelper.cancelBackgroundAnimation()
                            val ctx = context ?: return@collectLatest
                            // Adaptive colours stop the button, lyric and accent
                            // tints only. The blurred cover reads the art directly
                            // and stays on while its own switch is on.
                            ivBlurredBackground.isVisible = isBlurredModeCached
                            if (!isBlurredModeCached) ivBlurredBackground.alpha = 0f
                            val baseColor = ThemeUtils.getThemeColor(ctx, android.R.attr.colorBackground)
                            playerPageBackgroundColor(baseColor)
                            view?.findViewById<View>(R.id.playerRootLayout)?.setBackgroundColor(Color.TRANSPARENT)
                            (activity as? MainActivity)?.refreshMiniPlayerTint()
                            progressPlayer.setIndicatorColor(
                                ThemeUtils.getThemeColor(ctx, androidx.appcompat.R.attr.colorPrimary)
                            )
                            if (isBlurredModeCached) {
                                updateBlurredBackground(viewModel.currentPlayingSong.value)
                            }
                            setTransitionAlpha(animationHelper.getCurrentAlphaOffset())
                            syncControlTints()
                        } else {
                            ivBlurredBackground.isVisible = isBlurredModeCached
                            if (isBlurredModeCached) updateBlurredBackground(viewModel.currentPlayingSong.value)
                            viewModel.currentBgColor.value?.let { startLivingBackground(it) }
                            lastPalette?.let { palette -> applyPaletteToPlayer(palette) }
                            setTransitionAlpha(animationHelper.getCurrentAlphaOffset())
                            syncControlTints()
                        }
                    }
                }
                launch { viewModel.currentPlayingSong.collectLatest { song -> updateSongUI(song) } }
                // A metadata fix can replace the cover without changing the
                // song id, so the id guard in updateSongUI would never reload
                // it. Follow the artwork-refresh signal for the playing track.
                launch {
                    // A bulk fix changes many tracks in one burst: coalesce the
                    // notifications so the playing cover is reloaded once.
                    viewModel.artworkRefreshSignatures.collectLatest { signatures ->
                        val song = viewModel.currentPlayingSong.value ?: return@collectLatest
                        val normPath = PlatformUtils.normalizePath(song.path)
                        val stamp = signatures[normPath]
                            ?: signatures[song.id.toString()]
                            ?: return@collectLatest
                        val refreshKey = "${song.id}:$stamp"
                        if (refreshKey != lastArtworkRefreshKey) {
                            lastArtworkRefreshKey = refreshKey
                            kotlinx.coroutines.delay(80)
                            lastAnimatedSongId = -1L
                            updateSongUI(song)
                        }
                    }
                }
                launch { viewModel.isPlaying.collectLatest { isPlaying -> 
                    btnPlayPause.setIconResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
                    // TalkBack: announce the actual state instead of the
                    // static "Play Music" label.
                    btnPlayPause.contentDescription = if (isPlaying)
                        getString(R.string.cd_pause) else getString(R.string.cd_play)
                } }
                launch { viewModel.currentPosition.collectLatest { pos ->
                    // Do not fight the finger: while the user drags, the time
                    // under it stays on screen.
                    if (!waveformSeekBar.isUserSeeking) tvCurrentTime.text = formatTime(pos)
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
                launch { com.music.myusiq.service.EqualizerManager.isEqualizerEnabled.collectLatest { updateEqButton() } }
                launch { com.music.myusiq.service.EqualizerManager.activePreset.collectLatest { updateEqButton() } }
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
                    // Read the blur switch again on a theme change.
                    isBlurredModeCached = themeManager.useBlurredBackgroundFlow.first()
                    ivBlurredBackground.isVisible = isBlurredModeCached
                    if (!isBlurredModeCached) ivBlurredBackground.alpha = 0f
                    updateSongUI(viewModel.currentPlayingSong.value)
                    syncControlTints()
                } }
            }
        }
    }

    /** Label and spoken name of the equalizer button, without resetting bands. */
    private fun updateEqButton() {
        if (!::btnEqToggle.isInitialized) return
        val enabled = com.music.myusiq.service.EqualizerManager.isEqualizerEnabled.value
        val preset = com.music.myusiq.service.EqualizerManager.activePreset.value
        val label = EqPlayerLabel.text(enabled, preset, getString(R.string.eq_player_off))
        btnEqToggle.text = label
        btnEqToggle.contentDescription = getString(R.string.eq_player_desc, label)
    }

    /**
     * Quick equalizer panel: one switch mutes the effect at once (the preset
     * and the bands stay saved), and one tap picks a preset for the current
     * output. Both changes go through EqualizerManager, the same state as the
     * full equalizer screen.
     */
    private fun showQuickEqDialog() {
        val ctx = context ?: return
        val eq = com.music.myusiq.service.EqualizerManager
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val switch = com.google.android.material.materialswitch.MaterialSwitch(ctx).apply {
            text = getString(R.string.eq_quick_switch)
            isChecked = eq.isEqualizerEnabled.value
            setOnCheckedChangeListener { _, isChecked ->
                eq.toggleEqualizer(ctx.applicationContext, isChecked)
                updateEqButton()
                syncControlTints()
            }
        }
        container.addView(switch)
        val chips = com.google.android.material.chip.ChipGroup(ctx).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        val active = eq.activePreset.value
        eq.getAllPresets(ctx).keys.forEach { name ->
            val chip = com.google.android.material.chip.Chip(ctx).apply {
                text = name
                isCheckable = true
                isChecked = name == active
                setOnClickListener {
                    if (eq.applyPresetToHardware(ctx.applicationContext, name)) {
                        updateEqButton()
                        syncControlTints()
                    }
                }
            }
            chips.addView(chip)
        }
        container.addView(chips)
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.audio_equalizer)
            .setView(android.widget.ScrollView(ctx).apply { addView(container) })
            .setPositiveButton(R.string.done, null)
            .show()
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
            artworkRequestGeneration++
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
        // The title keeps its single-line END ellipsis in both states: a
        // marquee on the expanded page scrolls out of the centred slot and
        // clips the text at the screen edges instead of showing an ellipsis.
        tvFullTrackTitle.isSelected = false

        val ctx = context
        if (ctx != null) {
            val showBadge = com.music.myusiq.utils.MyusiqPrefs.showAudioQualityBadge(ctx)
            val badgeView = view?.findViewById<View>(R.id.tvAudioQualityBadge)
            val badgeText = view?.findViewById<TextView>(R.id.tvAudioQualityText)
            if (showBadge) {
                val qualityInfo = song.getAudioQualityInfo(ctx)
                badgeText?.text = qualityInfo.badgeText
                // A long badge must stay on one line beside the artwork.
                badgeText?.setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_SP,
                    QualityBadge.textSizeSp(resources.configuration.screenWidthDp),
                )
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
            val ctx = context ?: return
            val appContext = ctx.applicationContext
            val requestSongId = song.id
            val generation = ++artworkRequestGeneration
            lastAnimatedSongId = song.id
            updateBlurredBackground(song)
            val normPath = PlatformUtils.normalizePath(song.path)
            val stamp = viewModel.artworkRefreshSignatures.value[normPath]
                ?: viewModel.artworkRefreshSignatures.value[song.id.toString()]
                ?: com.music.myusiq.utils.ArtworkUtils.refreshStampFor(song.path, song.id)
            val isCurrentRequest = {
                isAdded && generation == artworkRequestGeneration &&
                    viewModel.currentPlayingSong.value?.id == requestSongId
            }
            viewLifecycleOwner.lifecycleScope.launch {
                // Cover extraction reads tags/files; keep it off the main thread.
                val cachedArtFile = withContext(Dispatchers.IO) {
                    com.music.myusiq.utils.ArtworkUtils.getArtworkFile(
                        appContext, song.id, song.path, song.album, song.albumArtist,
                    )
                }
                if (!isCurrentRequest()) return@launch
                val artworkUri = ContentUris.withAppendedId("content://media/external/audio/albumart".toUri(), song.albumId)
                val modelToLoad: Any = cachedArtFile ?: artworkUri
                // The old cover must not stay behind a track that has no art.
                if (cachedArtFile == null && song.albumId <= 0L) {
                    showNoArtTile()
                    return@launch
                }
                val signature = com.music.myusiq.utils.ArtworkUtils.artworkSignature(cachedArtFile, stamp)
                Glide.with(this@PlayerFragment)
                    .asBitmap()
                    .load(modelToLoad)
                    .signature(ObjectKey(signature))
                    // No placeholder on the art itself: the old cover stays until
                    // the new one is ready, so a track change does not flash.
                    .dontAnimate()
                    .error(
                        Glide.with(this@PlayerFragment)
                            .asBitmap()
                            .load(ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id))
                            .signature(ObjectKey(signature))
                            .error(R.drawable.ic_music_note_2)
                    )
                    .into(object : CustomTarget<Bitmap>() {
                        override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                            if (!isCurrentRequest()) return
                            ivFullAlbumArt.setImageBitmap(resource)
                            Palette.from(resource).generate { palette ->
                                if (isCurrentRequest()) palette?.let { applyPaletteToPlayer(it) }
                            }
                        }
                        override fun onLoadCleared(placeholder: Drawable?) {}
                        override fun onLoadFailed(errorDrawable: Drawable?) {
                            if (!isCurrentRequest()) return
                            showNoArtTile()
                        }
                    })
            }
        }
    }

    private fun updateBlurredBackground(song: Song?) {
        if (song == null) return
        viewLifecycleOwner.lifecycleScope.launch {
            // The blurred cover is its own setting. It reads the current album
            // art directly and must not depend on adaptive colours.
            if (!themeManager.useBlurredBackgroundFlow.first()) return@launch
            val ctx = context ?: return@launch
            val requestSongId = song.id
            val generation = artworkRequestGeneration
            val isCurrentRequest = {
                isAdded && generation == artworkRequestGeneration &&
                    viewModel.currentPlayingSong.value?.id == requestSongId
            }
            
            val artworkUri = ContentUris.withAppendedId("content://media/external/audio/albumart".toUri(), song.albumId)
            val cachedArtFile = withContext(Dispatchers.IO) {
                com.music.myusiq.utils.ArtworkUtils.getArtworkFile(
                    ctx.applicationContext, song.id, song.path, song.album, song.albumArtist,
                )
            }
            if (!isCurrentRequest()) return@launch
            val modelToLoad: Any = cachedArtFile ?: artworkUri
            val normPath = PlatformUtils.normalizePath(song.path)
            val signature = com.music.myusiq.utils.ArtworkUtils.artworkSignature(
                cachedArtFile,
                viewModel.artworkRefreshSignatures.value[normPath]
                    ?: viewModel.artworkRefreshSignatures.value[song.id.toString()]
                    ?: com.music.myusiq.utils.ArtworkUtils.refreshStampFor(song.path, song.id),
            )

            Glide.with(this@PlayerFragment)
                .asBitmap()
                .load(modelToLoad)
                .signature(ObjectKey(signature))
                // A bigger source keeps the upscaled blur smooth instead of blocky.
                .override(420)
                .dontAnimate()
                .placeholder(R.drawable.ic_music_note_2)
                .error(
                    Glide.with(this@PlayerFragment)
                        .asBitmap()
                        .load(ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id))
                        .signature(ObjectKey(signature))
                        .error(R.drawable.ic_music_note_2)
                )
                .into(object : CustomTarget<Bitmap>() {
                    override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                        if (!isCurrentRequest()) return
                        // Sample the cover: the controls are checked against the
                        // lightest part of the cover under its scrim, so a bright
                        // band cannot leave one part of the page unreadable.
                        val pixels = sampledPixels(resource)
                        blurSurfaceColor = AlbumPalette.peakOf(pixels)
                        val detailed = AlbumPalette.hasDetail(pixels)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            ivBlurredBackground.setImageBitmap(resource)
                            ivBlurredBackground.setRenderEffect(
                                if (detailed) {
                                    RenderEffect.createBlurEffect(45f, 45f, Shader.TileMode.CLAMP)
                                } else {
                                    null
                                }
                            )
                        } else {
                            ivBlurredBackground.setImageBitmap(resource)
                        }
                        setTransitionAlpha(animationHelper.getCurrentAlphaOffset())
                        syncControlTints()
                    }
                    override fun onLoadCleared(placeholder: Drawable?) {}
                    override fun onLoadFailed(errorDrawable: Drawable?) {
                        if (!isCurrentRequest()) return
                        ivBlurredBackground.alpha = 0f
                        // Re-enable solid background if blur fails
                        view?.findViewById<View>(R.id.playerPageBackground)?.alpha = animationHelper.getCurrentAlphaOffset()
                    }
                })
        }
    }

    /** Two-pass box blur for Android 11 and older, where RenderEffect is absent. */
    private fun blurBitmapSoftware(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 2 || h < 2) return source
        val input = IntArray(w * h)
        source.getPixels(input, 0, w, 0, 0, w, h)
        val radius = (minOf(w, h) / 16).coerceIn(6, 30)
        val window = radius * 2 + 1
        val horizontal = IntArray(w * h)
        val output = IntArray(w * h)

        for (y in 0 until h) {
            val row = y * w
            var a = 0; var r = 0; var g = 0; var b = 0
            for (i in -radius..radius) {
                val p = input[row + i.coerceIn(0, w - 1)]
                a += p ushr 24 and 0xFF
                r += p ushr 16 and 0xFF
                g += p ushr 8 and 0xFF
                b += p and 0xFF
            }
            for (x in 0 until w) {
                horizontal[row + x] = ((a / window) shl 24) or
                    ((r / window) shl 16) or ((g / window) shl 8) or (b / window)
                val outP = input[row + (x - radius).coerceIn(0, w - 1)]
                val inP = input[row + (x + radius + 1).coerceIn(0, w - 1)]
                a += (inP ushr 24 and 0xFF) - (outP ushr 24 and 0xFF)
                r += (inP ushr 16 and 0xFF) - (outP ushr 16 and 0xFF)
                g += (inP ushr 8 and 0xFF) - (outP ushr 8 and 0xFF)
                b += (inP and 0xFF) - (outP and 0xFF)
            }
        }

        for (x in 0 until w) {
            var a = 0; var r = 0; var g = 0; var b = 0
            for (i in -radius..radius) {
                val p = horizontal[i.coerceIn(0, h - 1) * w + x]
                a += p ushr 24 and 0xFF
                r += p ushr 16 and 0xFF
                g += p ushr 8 and 0xFF
                b += p and 0xFF
            }
            for (y in 0 until h) {
                output[y * w + x] = ((a / window) shl 24) or
                    ((r / window) shl 16) or ((g / window) shl 8) or (b / window)
                val outP = horizontal[(y - radius).coerceIn(0, h - 1) * w + x]
                val inP = horizontal[(y + radius + 1).coerceIn(0, h - 1) * w + x]
                a += (inP ushr 24 and 0xFF) - (outP ushr 24 and 0xFF)
                r += (inP ushr 16 and 0xFF) - (outP ushr 16 and 0xFF)
                g += (inP ushr 8 and 0xFF) - (outP ushr 8 and 0xFF)
                b += (inP and 0xFF) - (outP and 0xFF)
            }
        }

        return Bitmap.createBitmap(output, w, h, Bitmap.Config.ARGB_8888)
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

        // The poster colours come from the theme, not from fixed codes, so the
        // light, dark and coloured themes each draw a poster that belongs to
        // them. "Dark glass" uses the inverse surface, which stays dark in the
        // light theme and light in the dark theme.
        val posterSurface = ThemeUtils.getThemeColor(
            requireContext(), com.google.android.material.R.attr.colorSurface,
        )
        val posterOnSurface = ThemeUtils.getThemeColor(
            requireContext(), com.google.android.material.R.attr.colorOnSurface,
        )
        val posterOnSurfaceVariant = ThemeUtils.getThemeColor(
            requireContext(), com.google.android.material.R.attr.colorOnSurfaceVariant,
        )
        val posterInverseSurface = ThemeUtils.getThemeColor(
            requireContext(), com.google.android.material.R.attr.colorSurfaceInverse,
        )
        val posterInverseOnSurface = ThemeUtils.getThemeColor(
            requireContext(), com.google.android.material.R.attr.colorOnSurfaceInverse,
        )
        val posterThemeFallback = ThemeUtils.getThemeColor(
            requireContext(), androidx.appcompat.R.attr.colorPrimary,
        )

        val cgPosterThemes = dialogView.findViewById<com.google.android.material.chip.ChipGroup>(R.id.cgPosterThemes)
        cgPosterThemes?.applyAppTypographyToChildren()
        cgPosterThemes?.setOnCheckedStateChangeListener { _, checkedIds ->
            when (checkedIds.firstOrNull()) {
                R.id.chipThemeBlur -> {
                    ivPosterBackground.visibility = View.VISIBLE
                    layoutPosterContent.setBackgroundColor(Color.TRANSPARENT)
                    // Over the cover itself, white with a shadow is the only
                    // choice that reads on both a pale and a dark photo.
                    tvPosterLyrics.setTextColor(Color.WHITE)
                    tvPosterTrackInfo.setTextColor(Color.WHITE)
                }
                R.id.chipThemeDark -> {
                    ivPosterBackground.visibility = View.GONE
                    layoutPosterContent.setBackgroundColor(posterInverseSurface)
                    tvPosterLyrics.setTextColor(posterInverseOnSurface)
                    tvPosterTrackInfo.setTextColor(
                        PlayerButtonColors.withAlpha(posterInverseOnSurface, 220)
                    )
                }
                R.id.chipThemeAccent -> {
                    ivPosterBackground.visibility = View.GONE
                    val accent = viewModel.currentBgColor.value ?: posterThemeFallback
                    layoutPosterContent.setBackgroundColor(accent)
                    val textColor = PlayerButtonColors.inkFor(
                        accent, PlayerButtonColors.MIN_TEXT_CONTRAST,
                    )
                    tvPosterLyrics.setTextColor(textColor)
                    tvPosterTrackInfo.setTextColor(textColor)
                }
                R.id.chipThemeMinimal -> {
                    ivPosterBackground.visibility = View.GONE
                    layoutPosterContent.setBackgroundColor(posterSurface)
                    tvPosterLyrics.setTextColor(posterOnSurface)
                    tvPosterTrackInfo.setTextColor(posterOnSurfaceVariant)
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

            // The adaptive switch decides whether the cover colour is used.
            // The tint follows the prominent (most populous) usable swatch
            // rather than the most saturated accent, and the theme colour is
            // the fallback so grey covers stay readable.
            val useAdaptive = themeManager.useAlbumArtThemingFlow.first()
            useAdaptiveCached = useAdaptive
            val themeFallback = ThemeUtils.getThemeColor(context, androidx.appcompat.R.attr.colorPrimary)
            artButtonColor = if (useAdaptive) {
                AlbumPalette.pickProminent(
                    palette.swatches.map {
                        AlbumPalette.WeightedSwatch(it.rgb, it.population)
                    },
                    themeFallback,
                )
            } else {
                null
            }
            lastPalette = palette

            if (!useAdaptive) {
                viewModel.currentVibrantColor.value = null
                viewModel.currentBgColor.value = null
                viewModel.currentOnBgColor.value = null
                // When art theming is off, use the custom palette background
                val baseColor = ThemeUtils.getThemeColor(context, android.R.attr.colorBackground)
                playerPageBackgroundColor(baseColor)
                startLivingBackground(null)
                (activity as? MainActivity)?.refreshMiniPlayerTint()
                setTransitionAlpha(animationHelper.getCurrentAlphaOffset())
                syncControlTints()
                return@launch
            }
            syncControlTints()

            val themePrimary = ThemeUtils.getThemeColor(context, android.R.attr.colorPrimary)
            val themeBg = ThemeUtils.getThemeColor(context, android.R.attr.colorBackground)
            val themeSurface = ThemeUtils.getThemeColor(
                context,
                com.google.android.material.R.attr.colorSurface,
            )
            val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

            val vibrant = artButtonColor ?: themePrimary
            
            // The light theme keeps its surfaces neutral, so the album art no longer
            // washes the player with a pastel colour that read as a pink tint. The
            // dark theme tints its own surface with the cover instead of blending
            // to near-black, so a coloured theme keeps its colour.
            val blendedBg = if (isDark) {
                AlbumPalette.pageSurface(vibrant, themeSurface)
            } else {
                // Light keeps its neutral page, but the mini-player tint still
                // follows the cover while adaptive colours are on.
                vibrant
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
            
            // The progress ring is painted by syncControlTints() with the same
            // checked accent as every other control.
            syncControlTints()
        }
    }

    /** Repaints the player from the live theme without rebuilding its view. */
    fun refreshTheme() {
        if (view == null || !isAdded) return
        syncControlTints()
    }

    private fun syncControlTints() {
        // A theme or palette change moves the card tone and the lyric colours too.
        applyLyricsStageColors()
        viewLifecycleOwner.lifecycleScope.launch {
            val ctx = context ?: return@launch
            val useAdaptive = themeManager.useAlbumArtThemingFlow.first()
            useAdaptiveCached = useAdaptive
            val colorPrimary = ThemeUtils.getThemeColor(ctx, androidx.appcompat.R.attr.colorPrimary)
            val themeBg = ThemeUtils.getThemeColor(ctx, android.R.attr.colorBackground)
            // The page that is really painted. The light theme keeps a neutral
            // surface even while the cover tints the mini player.
            val themeText = ThemeUtils.getThemeColor(ctx, android.R.attr.textColorPrimary)
            val themeIcon = ThemeUtils.getThemeColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant)
            val themeBadgeBackground = ThemeUtils.getThemeColor(ctx, com.google.android.material.R.attr.colorSurfaceContainerHigh)
            val themeBadgeText = ThemeUtils.getThemeColor(ctx, com.google.android.material.R.attr.colorOnSurface)
            val themeSecondaryContainer = ThemeUtils.getThemeColor(ctx, com.google.android.material.R.attr.colorSecondaryContainer)
            val themeOnSecondaryContainer = ThemeUtils.getThemeColor(ctx, com.google.android.material.R.attr.colorOnSecondaryContainer)

            // The blurred cover is controlled by its own switch. Adaptive
            // colours only change the button, lyric and accent tints.
            animationHelper.useAdaptiveColors = useAdaptive
            val pageColor = if (isNightMode()) {
                com.music.myusiq.utils.AdaptiveColorPolicy
                    .pageColor(themeBg, viewModel.currentBgColor.value, useAdaptive)
            } else {
                themeBg
            }
            val blurOn = com.music.myusiq.utils.AdaptiveColorPolicy
                .showCoverBlur(isBlurredModeCached)
            val blurPeak = blurSurfaceColor
            val scrimView = view?.findViewById<View>(R.id.playerScrim)
            var scrimAlpha = 0
            val minScrimAlpha = 0f
            val surface: Int
            if (blurOn && blurPeak != null) {
                scrimAlpha = AlbumPalette.scrimAlphaFor(blurPeak)
                if ((scrimView?.background as? android.graphics.drawable.ColorDrawable)?.color != Color.BLACK) {
                    scrimView?.setBackgroundColor(Color.BLACK)
                }
                surface = AlbumPalette.surfaceUnderScrim(blurPeak, scrimAlpha)
            } else {
                if ((scrimView?.background as? android.graphics.drawable.ColorDrawable)?.color != Color.BLACK) {
                    scrimView?.setBackgroundColor(Color.BLACK)
                }
                surface = pageColor
            }
            // The real player surface (theme page or dark blurred cover) drives
            // the mini bar tint and the system bar icons in both themes.
            viewModel.currentPlayerSurfaceColor.value = surface
            if (!blurOn) {
                ivBlurredBackground.alpha = 0f
            }
            animationHelper.blurScrimAlpha = scrimAlpha
            animationHelper.blurScrimMinAlpha = minScrimAlpha
            if (scrimAlpha > 0) {
                val offset = animationHelper.getCurrentAlphaOffset()
                scrimView?.alpha =
                    (minScrimAlpha + (1f - minScrimAlpha) * offset) * (scrimAlpha / 255f)
            } else {
                scrimView?.alpha = 0f
            }

            // Every colour on the page comes from one shared function. The tint
            // is the cover's hue, moved until it reads; the theme colour is the
            // fail-safe. The quality badge keeps its theme pill and both its
            // text and its icon take the cover tint checked against that pill.
            val buttons = PlayerButtonStyler(
                useAdaptive = useAdaptive,
                swatch = artButtonColor,
                surface = surface,
                themeTint = colorPrimary,
                themeText = themeText,
                themeIcon = themeIcon,
                badgeBackground = themeBadgeBackground,
                badgeText = themeBadgeText,
                badgeIcon = themeIcon,
            )
            val accent = buttons.accentColor()

            progressPlayer.setIndicatorColor(accent)

            val accentTint = ColorStateList.valueOf(accent)

            val tvQualityText = view?.findViewById<TextView>(R.id.tvAudioQualityText)
            val cardQualityBadge = view?.findViewById<com.google.android.material.card.MaterialCardView>(R.id.tvAudioQualityBadge)

            // Transport row.
            buttons.filled(btnPlayPause)
            buttons.plain(btnPrevious)
            buttons.plain(btnNext)
            buttons.plain(btnRewind)
            buttons.plain(btnForward)

            // Modes and favourite.
            val shuffleActive = viewModel.shuffleModeEnabled.value
            buttons.toggle(btnShuffle, shuffleActive)

            val isFav = viewModel.isCurrentTrackFavorite.value
            btnFavorite.setIconResource(if (isFav) R.drawable.ic_heart_filled else R.drawable.ic_heart_border)
            buttons.plain(btnFavorite)

            val repeatState = viewModel.currentRepeatState
            btnRepeat.setIconResource(when (repeatState) {
                PlaybackService.RepeatState.ONE -> R.drawable.ic_repeat_one_on
                PlaybackService.RepeatState.ALL -> R.drawable.ic_repeat_on
                else -> R.drawable.ic_repeat
            })
            buttons.toggle(btnRepeat, repeatState != PlaybackService.RepeatState.OFF)

            // Utility row.
            buttons.plain(btnVolumeToggle)
            buttons.plain(btnSleepTimer)
            // The driving icon keeps the same tint and the same full alpha as
            // its neighbours.
            buttons.plain(btnDrivingMode)
            btnDrivingMode.alpha = 1.0f
            buttons.plain(btnMoreLikeThis)
            val speed = viewModel.playbackSpeed.value ?: 1.0f
            buttons.toggle(btnPlaybackSpeed, speed != 1.0f)
            btnPlaybackSpeed.alpha = 1.0f
            buttons.toggle(btnEqToggle, com.music.myusiq.service.EqualizerManager.isEqualizerEnabled.value)
            btnEqToggle.alpha = 1.0f

            // Top bar, cast and the quality badge icon.
            view?.findViewById<MaterialButton>(R.id.btnPlayerHelp)?.let { buttons.plain(it) }
            (view?.findViewById<TintedMediaRouteButton>(R.id.mediaRouteButton))
                ?.setIndicatorTint(ColorStateList.valueOf(buttons.iconColor()))

            // The lyrics face sits on its own dark stage, so its tools are checked
            // against the stage rather than the player page behind the card.
            val lyricsStage = if (lyricsStageColor == Color.TRANSPARENT) {
                resolveLyricsStageColor()
            } else {
                lyricsStageColor
            }
            val lyricsButtons = PlayerButtonStyler(
                useAdaptive = useAdaptive,
                swatch = artButtonColor,
                surface = lyricsStage,
                themeTint = colorPrimary,
                themeText = themeText,
                themeIcon = themeIcon,
                badgeBackground = themeBadgeBackground,
                badgeText = themeBadgeText,
                badgeIcon = themeIcon,
            )
            view?.findViewById<MaterialButton>(R.id.btnLyricsRetry)?.let { lyricsButtons.plain(it) }
            view?.findViewById<MaterialButton>(R.id.btnLyricsSearchManual)?.let { lyricsButtons.plain(it) }
            listOf(
                btnLyricsPlus, btnLyricsMinus,
                btnLyricsTransliterate, btnLyricsEdit, btnLyricsResetSearch,
            ).forEach { lyricsButtons.toggle(it, true) }
            lyricsButtons.plain(btnLyricsPoster)
            lyricsButtons.label(tvLyricsOffset)

            waveformSeekBar.setColors(accent, ColorUtils.setAlphaComponent(accent, 60))
            buttons.badge(cardQualityBadge, tvQualityText)
            view?.findViewById<ImageView>(R.id.ivAudioQualityIcon)?.let { buttons.badgeIcon(it) }

            // Static views take their colours from XML at inflation time. The
            // player view is kept across a theme change, so repaint them here.
            view?.findViewById<MaterialCardView>(R.id.layoutSuggestionBanner)?.let { card ->
                card.setCardBackgroundColor(themeBadgeBackground)
                card.strokeColor = colorPrimary
            }
            view?.findViewById<TextView>(R.id.tvSuggestionText)?.setTextColor(themeBadgeText)
            view?.findViewById<TextView>(R.id.tvSuggestionSubtext)?.setTextColor(themeIcon)
            view?.findViewById<MaterialButton>(R.id.btnSuggestionDismiss)?.let { button ->
                button.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                button.setTextColor(colorPrimary)
                button.setIconTint(ColorStateList.valueOf(colorPrimary))
            }
            view?.findViewById<MaterialButton>(R.id.btnSuggestionApply)?.let { button ->
                button.backgroundTintList = ColorStateList.valueOf(themeSecondaryContainer)
                button.setTextColor(themeOnSecondaryContainer)
                button.setIconTint(ColorStateList.valueOf(themeOnSecondaryContainer))
            }
            (view?.findViewById<View>(R.id.layoutSliderExpandable) as? MaterialCardView)
                ?.setCardBackgroundColor(themeBadgeBackground)
            view?.findViewById<TextView>(R.id.tvSleepTimerStatus)?.setTextColor(colorPrimary)
            view?.findViewById<TextView>(R.id.tvLyricsError)?.setTextColor(themeIcon)
            view?.findViewById<TextView>(R.id.tvLyricsLoading)?.setTextColor(themeIcon)
            view?.findViewById<com.music.myusiq.ui.components.WritingLoadingView>(R.id.writingLoadingView)
                ?.refreshThemeColors()

            // The lyrics sweep takes the same cover colour, and clears at once
            // when the adaptive colours are switched off.
            refreshLyricsSweepColors()

            if (!isAdded) return@launch

            btnLyricsPoster.isEnabled = currentLyrics.isNotEmpty()
            btnLyricsPoster.alpha = if (currentLyrics.isNotEmpty()) 1.0f else 0.38f

            // Update utility buttons background to a translucent accent
            val translucentAccent = ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 40))

            // Sync Lyrics Pill Container background & stroke. The pill sits on the
            // lyrics stage, so its tint comes from the stage-checked accent.
            val lyricsAccent = lyricsButtons.accentColor()
            (layoutLyricsControls as? MaterialCardView)?.setCardBackgroundColor(
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(lyricsAccent, 40))
            )
            (layoutLyricsControls as? MaterialCardView)?.strokeColor =
                ColorUtils.setAlphaComponent(lyricsAccent, 96)

            // Sync Volume Slider popup colors
            sbVolume.progressTintList = accentTint
            sbVolume.thumbTintList = accentTint
            buttons.label(tvVolumeNumber)

            // The title, the artist and both time labels take the same full
            // strength ink: the old dimmed copy measured 2.1 to 1 on a cover.
            listOf(tvFullTrackTitle, tvPlayerTitle, tvFullArtistName, tvCurrentTime, tvTotalDuration)
                .forEach { buttons.label(it) }

            // Adjust drag handle tint (3 to 1, like every icon).
            (playerDragHandle as? ShapeableImageView)?.imageTintList =
                ColorStateList.valueOf(buttons.iconColor())
        }
    }

    private fun flipCard() {
        animationHelper.flipCard(
            isLyricsShowing = isLyricsShowing,
            updateLyricsVisibility = { showing ->
                lyricsFaceShowing = showing
                updateLyricsVisibility(showing)
            },
            onFlipEnd = { showing ->
                isLyricsShowing = showing
                lyricsFaceShowing = showing
                updateLyricsVisibility(showing)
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

    private fun updateLyricsVisibility(showingLyrics: Boolean = lyricsFaceShowing, force: Boolean = false) {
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
            // Showing Lyrics Card. Check the parent too: after a restored face
            // rvLyrics can report visible while layoutLyricsBack was GONE.
            val wasLyricsListVisible = layoutLyricsBack.visibility == View.VISIBLE && rvLyrics.isVisible
            tvLyricOverlay.isVisible = false
            tvLyricOverlay.alpha = 0f
            tvMinimalistLyric.isVisible = useMinimalist && currentLyrics.isNotEmpty()
            rvLyrics.isVisible = !useMinimalist && currentLyrics.isNotEmpty()

            // The list is hidden on the album-art face. Center the current line
            // when it opens or when the face is restored.
            if (force || !wasLyricsListVisible) {
                syncLyricsToActiveLine(force)
            }

            if (currentLyrics.isEmpty() && layoutLyricsLoading.visibility != View.VISIBLE) {
                layoutLyricsError.visibility = View.VISIBLE
            } else if (currentLyrics.isNotEmpty()) {
                layoutLyricsError.visibility = View.GONE
                layoutLyricsLoading.visibility = View.GONE
            }
        } else {
            // Showing Album Art
            val hasOverlayText = tvLyricOverlay.text.isNotBlank()
            // No pinned lyric while the page folds: it would sit at full size
            // and full opacity over the list behind the sheet.
            val shouldShowOverlay =
                useOverlay && activeLyricIndex != -1 && hasOverlayText && !isPlayerFolding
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
        lyricOffsetMs = pendingRestoreOffsetMs
            ?: com.music.myusiq.utils.LyricsOffsetStore.load(requireContext(), song.path)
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

    /** Shows the current lyric line at once when the lyrics face opens. */
    private fun syncLyricsToActiveLine(force: Boolean = false) {
        if (!isAdded || currentLyrics.isEmpty()) return
        val index = if (activeLyricIndex in currentLyrics.indices) activeLyricIndex else 0
        if (force) isUserScrollParked = false
        if (!isUserScrollParked) isAutoScrolling = true
        rvLyrics.scrollToPosition(index)
        rvLyrics.post {
            if (!isAdded || layoutLyricsBack.visibility != View.VISIBLE || !rvLyrics.isVisible) return@post
            if (activeLyricIndex in currentLyrics.indices) lyricsAdapter.notifyItemChanged(activeLyricIndex)
            smoothScrollToCenter(index)
        }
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

        val sweep = lyricSweepColors()
        val activeColor = sweep.sung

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
                if (!isPlayerFolding && tvLyricOverlay.isVisible) {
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
            
            if (isAutoScrolling && !isPlayerFolding && activeLyricIndex != -1) {
                smoothScrollToCenter(activeLyricIndex)
            }
        }

        // Smooth progress update for the active line and countdown for the next
        if (activeLyricIndex != -1) {
            val holder = rvLyrics.findViewHolderForAdapterPosition(activeLyricIndex) as? LyricsAdapter.ViewHolder
            holder?.updateProgress(adjustedPos)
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
     * The three colours of the lyrics sweep, taken from the album art.
     * The shared page function checks them against the lyric card surface, and
     * with the adaptive colours off every colour is a theme colour.
     */
    private fun lyricSweepColors(largeText: Boolean = false): LyricsColors {
        val ctx = context
        val stage = if (lyricsStageColor == Color.TRANSPARENT) resolveLyricsStageColor() else lyricsStageColor
        val primary = if (ctx != null) {
            ThemeUtils.getThemeColor(ctx, androidx.appcompat.R.attr.colorPrimary)
        } else {
            Color.WHITE
        }
        val unsungTheme = if (ctx != null) {
            ThemeUtils.getThemeColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant)
        } else {
            Color.LTGRAY
        }
        return PlayerPageColors.lyricsFor(
            useAdaptive = useAdaptiveCached,
            swatch = artButtonColor,
            surface = stage,
            themeSung = primary,
            themeUnsung = unsungTheme,
            largeText = largeText,
        )
    }

    /**
     * Paints the single-line lyrics and rebinds the list with the new sweep.
     * Called after every palette or theme change, so no restart is needed.
     */
    private fun refreshLyricsSweepColors() {
        if (!isAdded || !::tvMinimalistLyric.isInitialized) return
        val sweep = lyricSweepColors()
        tvMinimalistLyric.setTextColor(sweep.sung)
        if (::tvLyricOverlay.isInitialized) {
            // The pill is an opaque dark surface, so the ink is checked against
            // exactly that colour at a stronger ratio than normal text.
            val tint = artButtonColor
            tvLyricOverlay.setTextColor(
                if (useAdaptiveCached && tint != null) {
                    PlayerPageColors.readable(
                        tint,
                        LYRIC_OVERLAY_PILL,
                        LYRIC_OVERLAY_MIN_CONTRAST,
                        Color.WHITE,
                    )
                } else {
                    Color.WHITE
                },
            )
        }
        if (::lyricsAdapter.isInitialized && currentLyrics.isNotEmpty()) {
            lyricsAdapter.notifyItemRangeChanged(0, currentLyrics.size)
        }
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
        lyricsFaceShowing = state.lyricsFace
        lyricOffsetMs = state.offsetMs
        // loadLyrics() resets the offset for a new song; it has to keep this one.
        pendingRestoreOffsetMs = state.offsetMs
        pendingRestoreTransliteration = state.transliterated
        isShowingRemainingTime = state.remainingTime
        // The lyric view is drawn on the first frame from the cached flags. Put
        // the saved tab back, so a rotation cannot show a different tab until
        // the settings flows emit.
        when (state.lyricsTab) {
            1 -> { useMinimalistCached = true; useLyricOverlayCached = false }
            2 -> { useMinimalistCached = false; useLyricOverlayCached = true }
            else -> { useMinimalistCached = false; useLyricOverlayCached = false }
        }
        viewModel.playerUiState = state
        updateOffsetUI()
        updateDurationDisplay()

        // The face is drawn by AnimationHelper, so setting the flag alone left
        // the album art on screen after a rotation.
        if (state.lyricsFace) {
            view?.post {
                if (!isAdded || view == null) return@post
                animationHelper.setFace(true)
                updateLyricsVisibility(true, force = true)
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
            lyricsTab = when {
                useMinimalistCached -> 1
                useLyricOverlayCached -> 2
                else -> 0
            },
        )
    }

    private fun updateOffsetUI() {
        tvLyricsOffset.text = LyricsOffset.label(effectiveLyricOffsetMs())
    }

    /** Global offset from Lyrics settings, on top of the in-player per-song offset. */
    private fun effectiveLyricOffsetMs(): Long {
        val global = context?.let {
            com.music.myusiq.utils.MyusiqPrefs.globalLyricOffsetMs(it)
        } ?: 0L
        return lyricOffsetMs + global

        tvLyricsOffset.text = LyricsOffset.label(lyricOffsetMs)
    }

    private fun persistLyricOffset() {
        val ctx = context ?: return
        val path = lyricsSongPath ?: viewModel.currentPlayingSong.value?.path ?: return
        com.music.myusiq.utils.LyricsOffsetStore.save(ctx, path, lyricOffsetMs)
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

    private fun cancelSeekCallbacks() {
        seekStarterRunnable?.let { volumeHandler.removeCallbacks(it) }
        seekStarterRunnable = null
        seekRepeatRunnable?.let { volumeHandler.removeCallbacks(it) }
        seekRepeatRunnable = null
        isSeekLongPressing = false
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun setupSeekButtons() {
        cancelSeekCallbacks()
        val repeatRunnable = object : Runnable {
            override fun run() {
                if (view == null || !isAdded) {
                    cancelSeekCallbacks()
                    return
                }
                if (isSeekLongPressing) {
                    if (btnForward.isPressed) viewModel.fastForward(5000)
                    else if (btnRewind.isPressed) viewModel.fastRewind(5000)
                    if (isSeekLongPressing && view != null && isAdded) {
                        volumeHandler.postDelayed(this, 300)
                    }
                }
            }
        }
        seekRepeatRunnable = repeatRunnable

        val touchListener = View.OnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    cancelSeekCallbacks()
                    val starter = Runnable {
                        seekStarterRunnable = null
                        if (view == null || !isAdded) return@Runnable
                        if (v.isPressed) {
                            isSeekLongPressing = true
                            volumeHandler.post(repeatRunnable)
                        }
                    }
                    seekStarterRunnable = starter
                    volumeHandler.postDelayed(starter, 500)
                    animateButton(v)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val wasLongPressing = isSeekLongPressing
                    cancelSeekCallbacks()
                    if (!wasLongPressing && event.action == MotionEvent.ACTION_UP) {
                        if (v.id == R.id.btnFullForward) viewModel.fastForward(5000)
                        else viewModel.fastRewind(5000)
                    }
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

        // The ScrollView covers the whole page, including the collapsed mini
        // bar area, and it takes the touch events before the root click can
        // fire. In the collapsed state a tap on the title, the artist or the
        // empty bar area expands the player instead of doing nothing.
        val touchSlop = android.view.ViewConfiguration.get(requireContext()).scaledTouchSlop
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        val collapsedBarTap = View.OnTouchListener { _, event ->
            if ((activity as? MainActivity)?.isPlayerCollapsed() != true) return@OnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    scrollTapDownX = event.x
                    scrollTapDownY = event.y
                    scrollTapMoved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.abs(event.x - scrollTapDownX) > touchSlop ||
                        kotlin.math.abs(event.y - scrollTapDownY) > touchSlop
                    ) {
                        scrollTapMoved = true
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!scrollTapMoved) {
                        (activity as? MainActivity)?.expandFullPlayer()
                    }
                }
                MotionEvent.ACTION_CANCEL -> scrollTapMoved = true
            }
            false
        }
        view?.findViewById<View>(R.id.playerScroll)?.setOnTouchListener(collapsedBarTap)
        view?.findViewById<View>(R.id.playerScrollContent)?.setOnTouchListener(collapsedBarTap)
        view?.findViewById<View>(R.id.playerLandscapeScroll)?.setOnTouchListener(collapsedBarTap)
        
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
                val sweep = lyricSweepColors()
                val color = if (isActive) sweep.sung else sweep.unsung
                val textSizePx = itemView.context.resources.getDimension(if (isActive) R.dimen.text_size_lyric_active else R.dimen.text_size_lyric_inactive)
                // The unsung colour itself is already checked at 4.5, so the line
                // is drawn solid instead of dimming it below the rule.
                tvLine.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textSizePx)
                tvLine.alpha = 1.0f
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
                    tvLine.setProgress(progress, color, sweep.unsung, sweep.highlight)
                } else {
                    tvLine.setProgress(0f, color, sweep.unsung, sweep.highlight)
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

            fun updateProgress(pos: Long) {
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
                val sweep = lyricSweepColors()
                tvLine.setProgress(progress, sweep.sung, sweep.unsung, sweep.highlight)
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
            resumeVolumeRefreshRunnable?.let { volumeHandler.removeCallbacks(it) }
            val refresh = Runnable {
                resumeVolumeRefreshRunnable = null
                if (view == null || !isAdded) return@Runnable
                val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                sbVolume.progress = current
                updateVolumeText(current, max)
            }
            resumeVolumeRefreshRunnable = refresh
            volumeHandler.postDelayed(refresh, 500)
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

    /** Up to ~4,000 pixels of a cover: enough for a mean colour and a spread. */
    private fun sampledPixels(bitmap: Bitmap): IntArray {
        val width = bitmap.width.coerceAtLeast(1)
        val height = bitmap.height.coerceAtLeast(1)
        val step = max(1, kotlin.math.sqrt(width * height / 4000.0).toInt())
        val columns = (width + step - 1) / step
        val rows = (height + step - 1) / step
        val out = IntArray(columns * rows)
        var index = 0
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                out[index++] = bitmap.getPixel(x, y)
                x += step
            }
            y += step
        }
        return out
    }

    /** Behind the blurred cover a dark base keeps the dimmed mini bar dark
     * in the light theme too; without blur the page keeps its theme colour. */
    private fun playerPageBackgroundColor(themeBg: Int) {
        val showBlur = com.music.myusiq.utils.AdaptiveColorPolicy
            .showCoverBlur(isBlurredModeCached)
        val color = if (showBlur) 0xFF101010.toInt() else themeBg
        view?.findViewById<View>(R.id.playerPageBackground)?.setBackgroundColor(color)
    }

    /** True when the dark theme is showing. */
    private fun isNightMode(): Boolean {
        val ctx = context ?: return false
        return (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    /** Replaces the previous cover with the no-art tile and clears cover colours. */
    private fun showNoArtTile() {
        if (!::ivFullAlbumArt.isInitialized) return
        ivFullAlbumArt.setImageResource(R.drawable.ic_music_note_2)
        blurSurfaceColor = null
        artButtonColor = null
        resetAdaptiveColors()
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
            playerPageBackgroundColor(themeBg)
            
            // No art means no cover colour, including the blurred backdrop.
            ivBlurredBackground.alpha = 0f
            startLivingBackground(null)
            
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
        lyricsFaceShowing = saved.lyricsFace
        if (saved.lyricsFace != isLyricsShowing) {
            isLyricsShowing = saved.lyricsFace
            animationHelper.setFace(saved.lyricsFace)
            updateLyricsVisibility(saved.lyricsFace, force = saved.lyricsFace)
        } else if (saved.lyricsFace) {
            updateLyricsVisibility(true, force = true)
        }
        if (saved.offsetMs != lyricOffsetMs) {
            lyricOffsetMs = saved.offsetMs
            pendingRestoreOffsetMs = saved.offsetMs
            updateOffsetUI()
        }
    }

    override fun onDestroyView() {
        // Handler callbacks (long-press seek, volume timers, delayed resume
        // refresh) must not outlive the view they were built for.
        cancelSeekCallbacks()
        resumeVolumeRefreshRunnable?.let { volumeHandler.removeCallbacks(it) }
        resumeVolumeRefreshRunnable = null
        volumeHideRunnable?.let { volumeHandler.removeCallbacks(it) }
        volumeHideRunnable = null
        volumeHandler.removeCallbacksAndMessages(null)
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
        const val LYRIC_OVERLAY_PILL = 0xFF17151B.toInt()
        const val LYRIC_OVERLAY_MIN_CONTRAST = 7.0
        const val STATE_LYRICS_FACE = "player_state_lyrics_face"
        const val STATE_LYRIC_OFFSET_MS = "player_state_lyric_offset_ms"
        const val STATE_TRANSLITERATED = "player_state_transliterated"
        const val STATE_REMAINING_TIME = "player_state_remaining_time"
    }
}
