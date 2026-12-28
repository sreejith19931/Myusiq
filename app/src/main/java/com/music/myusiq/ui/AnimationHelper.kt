package com.music.myusiq.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.music.myusiq.R
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.AlbumPalette
import com.music.myusiq.utils.MiniBarGeometry
import com.music.myusiq.utils.ThemeUtils

class AnimationHelper(
    private val context: Context,
    private val viewModel: PlaybackViewModel,
    private val root: View
) {
    private var backgroundAnimator: ValueAnimator? = null
    private var flipAnimator: ObjectAnimator? = null

    private val layoutCardContainer: FrameLayout = root.findViewById(R.id.layoutCardContainer)
    private val layoutLyricsBack: View = root.findViewById(R.id.layoutLyricsBack)
    private val ivFullAlbumArt: ImageView = root.findViewById(R.id.ivFullAlbumArt)
    private val tvFullTrackTitle: TextView = root.findViewById(R.id.tvFullTrackTitle)
    private val tvFullArtistName: TextView = root.findViewById(R.id.tvFullArtistName)
    private val tvPlayerTitle: TextView = root.findViewById(R.id.tvPlayerTitle)
    private val progressPlayer: CircularProgressIndicator = root.findViewById(R.id.progressPlayer)
    private val layoutPlayPauseContainer: FrameLayout = root.findViewById(R.id.layoutPlayPauseContainer)
    private val btnPlayPause: MaterialButton = root.findViewById(R.id.btnFullPlayPause)
    private val ivBlurredBackground: ImageView = root.findViewById(R.id.ivBlurredBackground)
    private val titleFullPadLeft = tvFullTrackTitle.paddingLeft
    private val titleFullPadRight = tvFullTrackTitle.paddingRight
    private val artistFullPadLeft = tvFullArtistName.paddingLeft
    private val artistFullPadRight = tvFullArtistName.paddingRight
    private var compactTextPadding: Boolean? = null
    
    /**
     * The dim over the blurred cover, in alpha 0-255. The player page sets this
     * to the same value it checked the text against, so the page really is the
     * colour the numbers promised.
     */
    var blurScrimAlpha: Int = AlbumPalette.BLUR_DIM_ALPHA
    /** Scrim floor for the collapsed bar: 0 keeps the old dimmed-blur look. */
    var blurScrimMinAlpha: Float = 0f
    /** False when adaptive colours are off: buttons and lyrics use theme colours only. */
    var useAdaptiveColors: Boolean = true

    private var currentAlphaOffset: Float = 0f
    private var customMorphX: Float? = null
    private var customMorphY: Float? = null
    private var customMorphSize: Float? = null

    fun setCustomMorphStart(x: Float, y: Float, size: Float) {
        customMorphX = x
        customMorphY = y
        customMorphSize = size
    }

    fun getCurrentAlphaOffset() = currentAlphaOffset

    /** The collapsed bar the page folds into: a sibling of the player view. */
    private fun findMiniPlayerBar(): View? {
        var parent = root.parent
        while (parent is View) {
            val bar = (parent as View).findViewById<View>(R.id.miniPlayerBar)
            if (bar != null) return bar
            parent = parent.parent
        }
        return null
    }

    /**
     * Narrows the title and artist to the slot between the art and the play
     * button while collapsed, so a long name ellipsizes inside that slot. The
     * full-width padding comes back as soon as the page starts to expand.
     */
    private fun setCompactTextPadding(
        compact: Boolean,
        artRight: Float,
        playLeft: Float,
        density: Float,
    ) {
        if (compact == compactTextPadding) return
        compactTextPadding = compact
        if (compact) {
            val titlePad = MiniBarGeometry.textHorizontalPadding(
                tvFullTrackTitle.width.toFloat(), artRight, playLeft, density,
            ).toInt()
            val artistPad = MiniBarGeometry.textHorizontalPadding(
                tvFullArtistName.width.toFloat(), artRight, playLeft, density,
            ).toInt()
            tvFullTrackTitle.setPadding(
                titlePad, tvFullTrackTitle.paddingTop, titlePad, tvFullTrackTitle.paddingBottom,
            )
            tvFullArtistName.setPadding(
                artistPad, tvFullArtistName.paddingTop, artistPad, tvFullArtistName.paddingBottom,
            )
        } else {
            tvFullTrackTitle.setPadding(
                titleFullPadLeft, tvFullTrackTitle.paddingTop,
                titleFullPadRight, tvFullTrackTitle.paddingBottom,
            )
            tvFullArtistName.setPadding(
                artistFullPadLeft, tvFullArtistName.paddingTop,
                artistFullPadRight, tvFullArtistName.paddingBottom,
            )
        }
    }

    fun setTransitionAlpha(
        alpha: Float,
        isLyricsShowing: Boolean,
        isBlurredModeCached: Boolean,
        onSyncControlTints: () -> Unit
    ) {
        if (!root.isLaidOut || (root.width <= 0) || (root.height <= 0) || (tvFullTrackTitle.top <= 0)) {
            root.post {
                if (root.isLaidOut && (root.width > 0) && (root.height > 0) && (tvFullTrackTitle.top > 0)) {
                    setTransitionAlpha(alpha, isLyricsShowing, isBlurredModeCached, onSyncControlTints)
                }
            }
            return
        }

        val oldOffset = currentAlphaOffset
        currentAlphaOffset = alpha
        
        if ((oldOffset <= 0.5f && alpha > 0.5f) || (oldOffset > 0.5f && alpha <= 0.5f)) {
            onSyncControlTints()
        }
        
        if (alpha <= 0.01f || alpha >= 0.99f) {
            if (alpha <= 0.01f) {
                customMorphX = null
                customMorphY = null
                customMorphSize = null
            }
        }

        val density = context.resources.displayMetrics.density
        val screenWidth = context.resources.displayMetrics.widthPixels
        val screenHeight = context.resources.displayMetrics.heightPixels
        val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        val fragLoc = IntArray(2)
        root.getLocationOnScreen(fragLoc)
        val contentWidth = root.width.toFloat()
        
        val railWidth = if (isLandscape) context.resources.getDimension(R.dimen.nav_rail_width) else 0f
        
        // Every position below is measured in the root's own coordinates from
        // layout, ignoring translation and scale. getLocationOnScreen includes
        // the scale-about-centre shift of a scaled text line, which is why the
        // old lookup put the collapsed title and artist left of the bar centre.
        fun layoutLeftInRoot(v: View): Float {
            var x = 0f
            var current: View? = v
            while (current != null && current !== root) {
                x += current.left
                val parent = current.parent as? View ?: break
                x -= parent.scrollX
                current = parent
            }
            return x
        }

        fun layoutTopInRoot(v: View): Float {
            var y = 0f
            var current: View? = v
            while (current != null && current !== root) {
                y += current.top
                val parent = current.parent as? View ?: break
                y -= parent.scrollY
                current = parent
            }
            return y
        }

        // The collapsed bar is measured, not guessed. Fixed dp offsets left the
        // title cut to a sliver at the top edge, the artist where the title
        // belongs, the art and the play button cut at the top, and an empty
        // strip of bar under the artist.
        val miniBar = findMiniPlayerBar()?.takeIf { it.isShown }
        val barLoc = IntArray(2)
        miniBar?.getLocationOnScreen(barLoc)
        val barLeft = if (miniBar != null) (barLoc[0] - fragLoc[0]).toFloat() else railWidth
        val barTop = if (miniBar != null) (barLoc[1] - fragLoc[1]).toFloat() else 0f
        val barWidth = if (miniBar != null && miniBar.width > 0) {
            miniBar.width.toFloat()
        } else {
            (contentWidth - barLeft).coerceAtLeast(0f)
        }
        val barHeight = if (miniBar != null && miniBar.height > 0) {
            miniBar.height.toFloat()
        } else {
            context.resources.getDimension(R.dimen.mini_player_height)
        }

        val miniArtSize = customMorphSize ?: (if (isLandscape) 44 * density else 48 * density)
        val miniArtX = customMorphX?.minus(fragLoc[0])
            ?: MiniBarGeometry.artLeft(barLeft, MiniBarGeometry.ART_EDGE_DP, density)
        val miniArtY = customMorphY?.minus(fragLoc[1])
            ?: MiniBarGeometry.centeredTop(barTop, barHeight, miniArtSize)

        val miniPlaySize = if (isLandscape) 40 * density else 48 * density
        val miniPlayEdge = if (isLandscape) {
            MiniBarGeometry.LANDSCAPE_PLAY_EDGE_DP
        } else {
            MiniBarGeometry.PORTRAIT_PLAY_EDGE_DP
        }
        val miniPlayX = MiniBarGeometry.playLeft(
            barLeft, barWidth, miniPlaySize, miniPlayEdge, density,
        )
        val miniPlayY = MiniBarGeometry.centeredTop(barTop, barHeight, miniPlaySize)

        var fullArtSize = ivFullAlbumArt.width.toFloat()
        if (fullArtSize <= 0) fullArtSize = layoutCardContainer.width.toFloat()
        var fullArtX = layoutLeftInRoot(ivFullAlbumArt)
        var fullArtY = layoutTopInRoot(ivFullAlbumArt)
        
        if (fullArtSize <= 0) {
            if (isLandscape) {
                fullArtSize = screenHeight * 0.7f
                fullArtX = 32 * density
                fullArtY = 64 * density
            } else {
                fullArtSize = screenWidth - 64 * density
                fullArtX = 32 * density
                fullArtY = 100 * density
            }
        }
        
        val titleScale = (18f / 24f)
        val artistScale = (15f / 22f)

        // The 1.9.6 bar offsets: title 6 dp under the bar top, artist 30 dp
        // under the bar top. The art and play button are centred vertically
        // in the bar separately above.
        val miniTextY = MiniBarGeometry.titleTop(barTop, density)
        val miniArtistY = MiniBarGeometry.artistTop(barTop, density)

        val fullTextY = layoutTopInRoot(tvFullTrackTitle).takeIf { it > 0f }
            ?: (if (isLandscape) 64 * density else fullArtY + fullArtSize + 48 * density)

        val fullArtistY = layoutTopInRoot(tvFullArtistName).takeIf { it > 0f }
            ?: (fullTextY + 36 * density)

        var fullPlayX = layoutLeftInRoot(layoutPlayPauseContainer)
        var fullPlayY = layoutTopInRoot(layoutPlayPauseContainer)
        if (fullPlayY <= 0f) {
            if (isLandscape) {
                fullPlayX = screenWidth * 0.7f
                fullPlayY = screenHeight * 0.6f
            } else {
                fullPlayX = screenWidth / 2f - 44 * density
                fullPlayY = screenHeight - 152 * density
            }
        }

        val offset = alpha.coerceIn(0f, 1f)
        
        val cameraDist = 12000 * density
        layoutCardContainer.cameraDistance = cameraDist
        layoutLyricsBack.cameraDistance = cameraDist

        if (isLyricsShowing) {
            layoutCardContainer.rotationY = 180f * offset
            layoutLyricsBack.rotationY = 180f
            if (offset < 0.5f) {
                ivFullAlbumArt.visibility = View.VISIBLE
                layoutLyricsBack.visibility = View.GONE
            } else {
                ivFullAlbumArt.visibility = View.GONE
                layoutLyricsBack.visibility = View.VISIBLE
            }
        } else {
            layoutCardContainer.rotationY = 0f
            ivFullAlbumArt.visibility = View.VISIBLE
            layoutLyricsBack.visibility = View.GONE
        }

        ivFullAlbumArt.translationX = (1f - offset) * (miniArtX - fullArtX)
        ivFullAlbumArt.translationY = (1f - offset) * (miniArtY - fullArtY)
        val artScale = (miniArtSize / fullArtSize) * (1f - offset) + offset
        ivFullAlbumArt.scaleX = artScale
        ivFullAlbumArt.scaleY = artScale
        ivFullAlbumArt.pivotX = 0f
        ivFullAlbumArt.pivotY = 0f
        
        if (offset < 0.2f) {
            layoutCardContainer.translationZ = (1f - offset) * 10 * density
        } else if (offset > 0.8f) {
            layoutCardContainer.translationZ = 0f
        }
        
        val cornerPx = (8 * (1f - offset) + 16 * offset) * density
        (ivFullAlbumArt as? ShapeableImageView)?.let {
            it.shapeAppearanceModel = it.shapeAppearanceModel.toBuilder()
                .setAllCornerSizes(cornerPx)
                .build()
        }
        ivFullAlbumArt.alpha = 1f

        val targetGravity = Gravity.CENTER
        if (tvFullTrackTitle.gravity != targetGravity) {
            tvFullTrackTitle.gravity = targetGravity
            tvFullArtistName.gravity = targetGravity
        }

        val titleLayoutWidth = tvFullTrackTitle.width.takeIf { it > 0 }?.toFloat()
            ?: if (isLandscape) contentWidth * 0.55f else contentWidth
        val titleLayoutX = if (tvFullTrackTitle.width > 0) {
            layoutLeftInRoot(tvFullTrackTitle)
        } else if (isLandscape) {
            contentWidth * 0.45f
        } else {
            0f
        }
        val artistLayoutWidth = tvFullArtistName.width.takeIf { it > 0 }?.toFloat()
            ?: titleLayoutWidth
        val artistLayoutX = if (tvFullArtistName.width > 0) {
            layoutLeftInRoot(tvFullArtistName)
        } else if (isLandscape) {
            contentWidth * 0.45f
        } else {
            0f
        }

        // The text slot is the space between the album art and the play
        // button, with equal gaps on both sides. Its centre is the bar's
        // visual centre on every width.
        val artRight = miniArtX + miniArtSize
        val miniTextX = MiniBarGeometry.textCenterX(artRight, miniPlayX)
        setCompactTextPadding(offset <= 0.02f, artRight, miniPlayX, density)

        val currentTitleScale = titleScale * (1f - offset) + offset
        val currentArtistScale = artistScale * (1f - offset) + offset

        // Scale around the centre of each line and move that centre to the
        // middle of the art/play slot. Both lines share the same target centre.
        tvFullTrackTitle.pivotX = titleLayoutWidth / 2f
        tvFullTrackTitle.translationX =
            (1f - offset) * (miniTextX - (titleLayoutX + titleLayoutWidth / 2f))
        tvFullArtistName.pivotX = artistLayoutWidth / 2f
        tvFullArtistName.translationX =
            (1f - offset) * (miniTextX - (artistLayoutX + artistLayoutWidth / 2f))

        tvFullTrackTitle.translationY = (1f - offset) * (miniTextY - fullTextY)
        tvFullTrackTitle.scaleX = currentTitleScale
        tvFullTrackTitle.scaleY = currentTitleScale
        tvFullTrackTitle.pivotY = 0f
        tvFullTrackTitle.alpha = 1f

        tvFullArtistName.translationY = (1f - offset) * (miniArtistY - fullArtistY)
        tvFullArtistName.scaleX = currentArtistScale
        tvFullArtistName.scaleY = currentArtistScale
        tvFullArtistName.pivotY = 0f
        tvFullArtistName.alpha = 1f

        layoutPlayPauseContainer.translationX = (1f - offset) * (miniPlayX - fullPlayX)
        layoutPlayPauseContainer.translationY = (1f - offset) * (miniPlayY - fullPlayY)
        val fullPlayWidth = layoutPlayPauseContainer.width.takeIf { it > 0 }?.toFloat()
            ?: (if (isLandscape) 64 * density else 96 * density)
        val playScale = (miniPlaySize / fullPlayWidth) * (1f - offset) + offset
        layoutPlayPauseContainer.scaleX = playScale
        layoutPlayPauseContainer.scaleY = playScale
        layoutPlayPauseContainer.pivotX = 0f
        layoutPlayPauseContainer.pivotY = 0f
        layoutPlayPauseContainer.alpha = 1f
        
        btnPlayPause.elevation = offset * 6 * density
        progressPlayer.alpha = (1f - (offset / 0.15f)).coerceIn(0f, 1f)
        
        // Both the expanded page and the collapsed mini bar keep the title on
        // one line with an END ellipsis: a marquee scrolls out of the centred
        // slot and clips the text at the screen edges with no ellipsis.
        if (tvFullTrackTitle.isSelected) {
            tvFullTrackTitle.isSelected = false
        }
        if (tvFullTrackTitle.ellipsize != TextUtils.TruncateAt.END) {
            tvFullTrackTitle.ellipsize = TextUtils.TruncateAt.END
        }
        if (tvFullArtistName.ellipsize != TextUtils.TruncateAt.END) {
            tvFullArtistName.ellipsize = TextUtils.TruncateAt.END
        }

        if (offset == 1f && oldOffset < 1f) {
            if (useAdaptiveColors) {
                viewModel.currentBgColor.value?.let { startLivingBackground(it, isBlurredModeCached) }
            }
        } else if (offset < 1f) {
            backgroundAnimator?.cancel()
            root.findViewById<View>(R.id.playerRootLayout)?.setBackgroundColor(Color.TRANSPARENT)
        }

        val scaffoldAlpha = (offset - 0.2f).coerceIn(0f, 1f)
        // The badge carries its own theme pill, so the faded scaffold washed
        // its text down and cost the contrast the tint was chosen for. It still
        // fades with the fold, and reaches full strength when the player is open.
        val badgeAlpha = ((offset - 0.2f) / 0.8f).coerceIn(0f, 1f)
        val bgView = root.findViewById<View>(R.id.playerPageBackground)
        val blurredBg = root.findViewById<View>(R.id.ivBlurredBackground)
        val scrimView = root.findViewById<View>(R.id.playerScrim)
        
        // The blurred cover has its own switch and never depends on adaptive colours.
        val coverBlurVisible = isBlurredModeCached
        if (coverBlurVisible) {
            // Keep a dimmed blurred-art layer visible on the collapsed mini bar
            // so the bar carries the same background as the full player instead
            // of the flat surface color. The floor alpha keeps bar content
            // readable; it crossfades into the full-strength background as the
            // sheet expands.
            val miniFloor = 0.45f
            blurredBg?.alpha = miniFloor + (1f - miniFloor) * offset
            // The dim over the cover. The controls are painted for the colour
            // that results from this same dim, so the two always agree.
            val scrimBase = blurScrimAlpha / 255f
            scrimView?.alpha = (blurScrimMinAlpha + (1f - blurScrimMinAlpha) * offset) * scrimBase
            bgView?.alpha = 1.0f // Keep solid background fully opaque but hidden behind blurred art
        } else {
            blurredBg?.alpha = 0f
            scrimView?.alpha = 0f
            bgView?.alpha = 1.0f
        }
        
        val themeBg = ThemeUtils.getThemeColor(context, android.R.attr.colorBackground)
        val lightPage = com.music.myusiq.utils.PlayerButtonColors.relativeLuminance(themeBg) > 0.5
        // The blurred cover sets a dark base under its 45% collapsed floor even
        // in the light theme, whether adaptive colours are on or off.
        val targetBg = when {
            coverBlurVisible -> 0xFF101010.toInt()
            useAdaptiveColors && !lightPage -> viewModel.currentBgColor.value ?: themeBg
            else -> themeBg
        }
        bgView?.setBackgroundColor(targetBg)
        
        // Everything that rides the page fades with it. The driving button is
        // NOT in this list: it sits inside layoutUtilityControls, so listing it
        // again applied the alpha twice and drew it fainter than its neighbours.
        listOf(
            R.id.playerDragHandle, R.id.tvPlayerTitle, R.id.waveformSeekBar,
            R.id.layoutTimeInfo, R.id.btnFullShuffle, R.id.btnFullPrevious,
            R.id.btnFullRewind, R.id.btnFullForward, R.id.btnFullNext,
            R.id.btnFullRepeat, R.id.layoutUtilityControls,
            R.id.tvAudioQualityBadge,
            // Top-bar controls sit directly in playerScrollContent (not inside
            // layoutUtilityControls); without fading them the EQ chip, cast
            // button and help button bleed through the collapsed mini bar.
            R.id.btnEqToggle, R.id.mediaRouteButton, R.id.btnPlayerHelp
        ).forEach { id ->
            val view = root.findViewById<View>(id) ?: return@forEach
            view.alpha = if (id == R.id.tvAudioQualityBadge) badgeAlpha else scaffoldAlpha
        }
    }

    fun animateButton(view: View) {
        view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        view.animate()
            .scaleX(0.85f)
            .scaleY(0.85f)
            .setDuration(100)
            .withEndAction {
                view.animate()
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .setDuration(150)
                    .setInterpolator(OvershootInterpolator())
                    .start()
            }
            .start()
    }

    fun flipCard(
        isLyricsShowing: Boolean,
        updateLyricsVisibility: (Boolean) -> Unit,
        onFlipEnd: (Boolean) -> Unit
    ) {
        // Guard: a tap during an in-flight flip used to restart the same-direction
        // animation from 0 degrees (visible jump) and could never flip back.
        // Ignore the tap while a flip is animating; the user can tap again after.
        if (flipAnimator?.isRunning == true) return

        val density = context.resources.displayMetrics.density
        val cameraDist = 12000 * density
        layoutCardContainer.cameraDistance = cameraDist
        layoutLyricsBack.cameraDistance = cameraDist

        val targetIsLyricsShowing = !isLyricsShowing
        val start = if (isLyricsShowing) 180f else 0f
        val end = if (isLyricsShowing) 0f else 180f
        
        var visibilityToggled = false
        var wasCanceled = false
        
        ObjectAnimator.ofFloat(layoutCardContainer, "rotationY", start, end).apply {
            duration = 400
            addUpdateListener { anim ->
                // Subtle depth: dip the card to 92% around 90 degrees so the
                // flip reads as a real object instead of a flat spin.
                val f = anim.animatedFraction
                val depth = 1f - 0.08f * (1f - Math.abs(f - 0.5f) * 2f)
                layoutCardContainer.scaleX = depth
                layoutCardContainer.scaleY = depth

                if (anim.animatedFraction >= 0.5f && !visibilityToggled) {
                    visibilityToggled = true
                    if (targetIsLyricsShowing) {
                        ivFullAlbumArt.visibility = View.GONE
                        layoutLyricsBack.visibility = View.VISIBLE
                        layoutLyricsBack.rotationY = 180f
                    } else {
                        layoutLyricsBack.visibility = View.GONE
                        ivFullAlbumArt.visibility = View.VISIBLE
                    }
                    updateLyricsVisibility(targetIsLyricsShowing)
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    wasCanceled = true
                }
                override fun onAnimationEnd(animation: Animator) { 
                    if (flipAnimator === animation) flipAnimator = null
                    if (wasCanceled) return  // cancelFlip() already restored the art face
                    if (!targetIsLyricsShowing) {
                        layoutCardContainer.rotationY = 0f
                    }
                    layoutCardContainer.scaleX = 1f
                    layoutCardContainer.scaleY = 1f
                    // Re-apply the target face after the animation, so a
                    // position tick during the second half cannot hide lyrics.
                    updateLyricsVisibility(targetIsLyricsShowing)
                    onFlipEnd(targetIsLyricsShowing)
                }
            })
            flipAnimator = this
            start()
        }
    }

    /**
     * Puts the card on the chosen face with no animation.
     *
     * Used when the player is rebuilt after a rotation: the saved state says
     * which face the user was on, and the card has to be drawn on that face
     * instead of the album art.
     */
    fun setFace(showingLyrics: Boolean) {
        flipAnimator?.cancel()
        flipAnimator = null
        val density = context.resources.displayMetrics.density
        val cameraDist = 12000 * density
        layoutCardContainer.cameraDistance = cameraDist
        layoutLyricsBack.cameraDistance = cameraDist
        layoutCardContainer.rotationY = if (showingLyrics) 180f else 0f
        layoutCardContainer.scaleX = 1f
        layoutCardContainer.scaleY = 1f
        layoutLyricsBack.rotationY = 180f
        ivFullAlbumArt.visibility = if (showingLyrics) View.GONE else View.VISIBLE
        layoutLyricsBack.visibility = if (showingLyrics) View.VISIBLE else View.GONE
    }

    /** Cancels any in-flight flip and resets the card to the album-art side,
     *  so collapsing the player mid-flip cannot leave the card stuck on the
     *  lyrics face with a dangling rotation animation. */
    fun cancelFlip() {
        flipAnimator?.cancel()
        flipAnimator = null
        layoutCardContainer.rotationY = 0f
        layoutCardContainer.scaleX = 1f
        layoutCardContainer.scaleY = 1f
        layoutLyricsBack.rotationY = 180f
        ivFullAlbumArt.visibility = View.VISIBLE
        layoutLyricsBack.visibility = View.GONE
    }

    fun startLivingBackground(color: Int?, isBlurredModeCached: Boolean) {
        backgroundAnimator?.cancel()
        if (isBlurredModeCached) return
        
        val rootBackground = root.findViewById<View>(R.id.playerPageBackground) ?: return
        val themeBg = ThemeUtils.getThemeColor(context, android.R.attr.colorBackground)
        val lightPage = com.music.myusiq.utils.PlayerButtonColors.relativeLuminance(themeBg) > 0.5
        // The light page keeps its neutral surface; the cover colour only tints
        // the mini-player bar there.
        val targetColor = if (lightPage) themeBg else color ?: themeBg
        
        val oldColor = (rootBackground.background as? ColorDrawable)?.color ?: themeBg
        
        backgroundAnimator = ValueAnimator.ofObject(ArgbEvaluator(), oldColor, targetColor).apply {
            duration = 1000
            addUpdateListener { anim ->
                rootBackground.setBackgroundColor(anim.animatedValue as Int)
            }
            start()
        }
    }

    fun cancelBackgroundAnimation() {
        backgroundAnimator?.cancel()
    }
}
