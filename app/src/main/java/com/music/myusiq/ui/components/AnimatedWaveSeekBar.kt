package com.music.myusiq.ui.components

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.os.Bundle
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withClip
import com.google.android.material.color.MaterialColors
import kotlin.math.*
import com.music.myusiq.R
import com.music.myusiq.utils.SeekAccessibility
import com.music.myusiq.utils.SeekMath
import com.music.myusiq.utils.ThemeUtils

class AnimatedWaveSeekBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    private var playedColor: Int = Color.RED
    private var unplayedColor: Int = Color.GRAY
    
    private val playedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 12f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    
    private val backgroundTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f // Thinner
        strokeCap = Paint.Cap.ROUND
    }
    
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    
    private var thumbScale = 1.0f
    private var thumbAnimator: ValueAnimator? = null
    private var isSeeking = false

    /**
     * True while a finger drags the bar. Playback ticks must not move the thumb
     * during that time, or the finger and the song fight and the seek is lost.
     */
    var isUserSeeking: Boolean = false
        private set

    /** Length of the current track, used for the step and the spoken position. */
    var durationMs: Long = 0L
        set(value) {
            field = value.coerceAtLeast(0L)
            refreshAccessibilityState()
        }

    var progress: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            updatePaints()
            invalidate()
            refreshAccessibilityState()
        }

    /** The position on the current track, in milliseconds. */
    fun positionMs(): Long = (progress * durationMs).toLong()

    /**
     * Position coming from playback. It is ignored while the user drags, so the
     * thumb stays under the finger and the release seeks where the user chose.
     */
    fun setPlaybackProgress(fraction: Float) {
        if (isUserSeeking) return
        progress = fraction
    }

    /** Called while the finger moves, with the time under it. */
    var onSeekPreview: ((Long) -> Unit)? = null

    /** Called once, on release, with the final position (0..1). */
    var onSeekCommit: ((Float) -> Unit)? = null

    /** What a screen reader reads for this bar: "1 minute 12 seconds of 3 minutes 40 seconds". */
    fun accessibilityLabel(): String = SeekAccessibility.describe(positionMs(), durationMs)

    /** Keeps the spoken position in step with playback and with a drag. */
    private fun refreshAccessibilityState() {
        val fallback = context.getString(R.string.a11y_seek_bar)
        val label = SeekAccessibility.labelOrFallback(accessibilityLabel(), fallback)
        if (contentDescription != label && android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
            contentDescription = label
        }
        setSpokenState(label)
    }

    @Suppress("NewApi")
    private fun setSpokenState(label: String) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            stateDescription = label
        } else {
            contentDescription = label
        }
    }

    private fun updatePaints() {
        if (width > 0) {
            // 1. Played Wave Solid Color
            playedPaint.shader = null
            playedPaint.color = playedColor
            
            // 2. Unplayed Track Color (Solid for better visibility)
            val onSurface = ThemeUtils.getThemeColor(context, android.R.attr.textColorPrimary)
            backgroundTrackPaint.color = ColorUtils.setAlphaComponent(onSurface, 80) // 30% opacity for better visibility
            backgroundTrackPaint.shader = null 
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updatePaints()
    }

    /** The drawn bar stays thin, but the area a thumb can hit is at least 48 dp. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val minimum = (SeekMath.MIN_TOUCH_DP * resources.displayMetrics.density).toInt()
        if (measuredHeight < minimum) {
            setMeasuredDimension(measuredWidth, minimum)
        }
    }

    var isPlaying: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (value && !isFftModeEnabled) startWaveAnimation() else stopWaveAnimation()
            }
        }
        
    var onSeekBarChangeListener: ((Float) -> Unit)? = null
    private var phaseShift = 0f
    private var waveAnimator: ValueAnimator? = null
    private val wavePath = Path()
    private val baseThumbRadius = 8f * context.resources.displayMetrics.density
    private var fftMagnitudes: FloatArray? = null
    
    var isFftModeEnabled: Boolean = false
        set(value) {
            field = value
            if (!value) {
                fftMagnitudes = null
                if (isPlaying) startWaveAnimation()
            } else {
                stopWaveAnimation()
            }
            postInvalidate()
        }

    init {
        val defaultPlayed = try {
            MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimaryContainer, Color.RED)
        } catch (_: Exception) {
            Color.RED
        }
        val defaultUnplayed = try {
            MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurfaceVariant, Color.GRAY)
        } catch (_: Exception) {
            Color.GRAY
        }
        
        playedColor = defaultPlayed
        unplayedColor = defaultUnplayed

        val typedArray = context.obtainStyledAttributes(attrs, R.styleable.AnimatedWaveSeekBar, 0, 0)
        try {
            playedColor = typedArray.getColor(R.styleable.AnimatedWaveSeekBar_playedColor, defaultPlayed)
            unplayedColor = typedArray.getColor(R.styleable.AnimatedWaveSeekBar_unplayedColor, defaultUnplayed)
        } catch (_: Exception) {
            // Keep defaults if custom attributes failed to resolve
        } finally {
            typedArray.recycle()
        }

        playedPaint.color = playedColor
        // The thumb was hard-coded white, so it disappeared on a near-white
        // page. It follows the theme now: dark ink on a light surface and the
        // reverse in the dark theme.
        thumbPaint.color = thumbColor()
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        // Material asks for a 48 dp touch target for every control.
        minimumHeight = (48f * context.resources.displayMetrics.density).toInt()
        contentDescription = context.getString(R.string.a11y_seek_bar)
        
        // Disable hardware acceleration artifacts
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    /** Thumb colour from the theme, so it stays visible in light and dark. */
    private fun thumbColor(): Int = try {
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.DKGRAY)
    } catch (_: Exception) {
        Color.DKGRAY
    }

    /**
     * A screen reader can change the position: a swipe up or down moves it by
     * one step, and the bar says where it is. The bar is a plain View, so the
     * node has to carry the seek bar class, the range and the actions itself,
     * else TalkBack can only focus it and say nothing.
     */
    @Suppress("NewApi")
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = android.widget.SeekBar::class.java.name
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(
            AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT,
            0f,
            100f,
            progress * 100f,
        )
        val label = SeekAccessibility.labelOrFallback(
            accessibilityLabel(),
            context.getString(R.string.a11y_seek_bar),
        )
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            info.stateDescription = label
        } else {
            info.contentDescription = label
        }
        if (isEnabled) {
            info.isScrollable = true
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        }
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        when (action) {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id ->
                return seekByAccessibility(SeekAccessibility.stepFraction(durationMs))
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id ->
                return seekByAccessibility(-SeekAccessibility.stepFraction(durationMs))
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id -> {
                val value = arguments
                    ?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)
                    ?: return false
                progress = SeekAccessibility.progressFromArgument(value)
                onSeekBarChangeListener?.invoke(progress)
                announcePosition()
                return true
            }
        }
        return super.performAccessibilityAction(action, arguments)
    }

    private fun seekByAccessibility(delta: Float): Boolean {
        if (!isEnabled) return false
        progress = (progress + delta).coerceIn(0f, 1f)
        onSeekBarChangeListener?.invoke(progress)
        announcePosition()
        return true
    }

    /** Reads the new position after a screen reader moves the bar. */
    private fun announcePosition() {
        val label = accessibilityLabel()
        if (label.isNotEmpty()) announceForAccessibility(label)
    }

    fun setColors(played: Int, unplayed: Int) {
        this.playedColor = played
        this.unplayedColor = unplayed
        playedPaint.color = played
        thumbPaint.color = thumbColor()
        thumbPaint.clearShadowLayer()
        backgroundTrackPaint.color = unplayed
        updatePaints()
        invalidate()
    }

    fun updateFftData(fft: ByteArray) {
        if (!isFftModeEnabled) return
        val magnitudesSize = fft.size / 2
        val currentFftMagnitudes = fftMagnitudes
        if ((currentFftMagnitudes == null) || (currentFftMagnitudes.size != magnitudesSize)) {
            fftMagnitudes = FloatArray(magnitudesSize)
        }
        for (i in 0 until magnitudesSize) {
            val r = fft[2 * i].toFloat()
            val im = fft[2 * i + 1].toFloat()
            val magnitude = hypot(r, im)
            val currentAmp = fftMagnitudes!![i]
            fftMagnitudes!![i] = currentAmp + 0.3f * (magnitude - currentAmp)
        }
        postInvalidate()
    }

    private fun startWaveAnimation() {
        if (isFftModeEnabled) return
        waveAnimator?.cancel()
        waveAnimator = ValueAnimator.ofFloat(0f, (2 * PI).toFloat()).apply {
            duration = 2000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { animator ->
                phaseShift = animator.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopWaveAnimation() {
        waveAnimator?.cancel()
        phaseShift = 0f
        invalidate()
    }

    private fun animateThumb(expand: Boolean) {
        thumbAnimator?.cancel()
        val targetScale = if (expand) 1.6f else 1.0f
        thumbAnimator = ValueAnimator.ofFloat(thumbScale, targetScale).apply {
            duration = 200L
            addUpdateListener {
                thumbScale = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val centerY = height / 2f
        val progressX = width * progress
        
        // 1. Draw the background track (Simple Grey Bar for unplayed part)
        // We only draw it from the current progress to the end
        canvas.drawLine(progressX, centerY, width.toFloat(), centerY, backgroundTrackPaint)
        
        // 2. Prepare the Animated Wave Path (Top overlay)
        val baseAmplitude = 15f
        val seekingBoost = if (isSeeking) 2.5f else 1.0f 
        val pulseAmplitude = if (isPlaying) {
            (baseAmplitude + (sin(phaseShift * 2) * 6f)) * seekingBoost
        } else {
            baseAmplitude * seekingBoost
        }
        
        val wavelength = 60f
        wavePath.reset()
        val magnitudes = fftMagnitudes
        
        if (isFftModeEnabled && magnitudes != null && magnitudes.isNotEmpty()) {
            var x = 0f
            var isFirst = true
            while (x <= width) {
                val normalizedPosition = x / width.toFloat()
                val targetIndex = (normalizedPosition * (magnitudes.size * 0.6f)).toInt().coerceIn(0, magnitudes.size - 1)
                val rawFrequencyValue = magnitudes[targetIndex]
                val adaptiveAmplitude = (rawFrequencyValue * 0.5f * seekingBoost).coerceIn(0f, centerY - 10f)
                val frequencyPhaseModifier = sin(x / 12f)
                val y = centerY + (frequencyPhaseModifier * adaptiveAmplitude)
                if (isFirst) {
                    wavePath.moveTo(x, y)
                    isFirst = false
                } else {
                    wavePath.lineTo(x, y)
                }
                x += 3f
            }
        } else if (isPlaying || isSeeking) {
            var x = 0f
            var isFirst = true
            while (x <= width) {
                val y = centerY + (sin((x / wavelength) - phaseShift) * pulseAmplitude)
                if (isFirst) {
                   wavePath.moveTo(x, y)
                   isFirst = false
                } else {
                    wavePath.lineTo(x, y)
                }
                x += 3f
            }
        } else {
            wavePath.moveTo(0f, centerY)
            wavePath.lineTo(width.toFloat(), centerY)
        }

        // 3. Draw the animated wave ONLY from the start to the thumb
        canvas.withClip(0f, 0f, progressX, height.toFloat()) {
            drawPath(wavePath, playedPaint)
        }
        
        // 4. Draw pulsing thumb
        val pulseScale = if (isPlaying) 1.0f + (sin(phaseShift * 3) * 0.1f) else 1.0f
        val currentThumbScale = thumbScale * pulseScale
        val safeThumbRadius = baseThumbRadius * currentThumbScale
        val safeThumbX = progressX.coerceIn(safeThumbRadius, width - safeThumbRadius)
        
        canvas.drawCircle(safeThumbX, centerY, safeThumbRadius, thumbPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isSeeking = true
                isUserSeeking = true
                animateThumb(expand = true)
                // The whole 48 dp+ strip answers, not only the small thumb.
                handleTouch(event.x)
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isUserSeeking) return false
                handleTouch(event.x)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!isUserSeeking) return false
                // Use the finger's last place, so a tap that ends off the small
                // thumb still seeks to where the user pointed.
                handleTouch(event.x)
                isUserSeeking = false
                isSeeking = false
                animateThumb(expand = false)
                // Seek once, on release. A screen reader still seeks through the
                // old listener, so it stays as the fallback.
                if (onSeekCommit != null) {
                    onSeekCommit?.invoke(progress)
                } else {
                    onSeekBarChangeListener?.invoke(progress)
                }
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                isUserSeeking = false
                isSeeking = false
                animateThumb(expand = false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** Shows where the finger is. The seek itself happens on release. */
    private fun handleTouch(x: Float) {
        progress = SeekMath.fractionAt(x, width)
        onSeekPreview?.invoke(positionMs())
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
