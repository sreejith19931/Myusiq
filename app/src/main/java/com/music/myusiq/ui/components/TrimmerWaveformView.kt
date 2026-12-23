package com.music.myusiq.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.graphics.ColorUtils
import com.music.myusiq.R
import com.music.myusiq.utils.ThemeUtils
import com.music.myusiq.utils.TrimmerSafety
import kotlin.math.abs

/**
 * Waveform with start/end handles, horizontal pan of the zoomed window, tap
 * to seek, palette-aware colours, album-art accent and TalkBack actions.
 */
@android.annotation.SuppressLint("ClickableViewAccessibility")
class TrimmerWaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val handleTouchRadiusPx = 24f * density
    private val handleLineWidthPx = 3f * density
    private val handleThumbRadiusPx = 8f * density
    private val handleThumbY = 14f * density
    private val playheadWidthPx = 3f * density

    private var amplitudes: FloatArray = floatArrayOf()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        strokeCap = Paint.Cap.ROUND
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val thumbOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val regionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = playheadWidthPx
        strokeCap = Paint.Cap.ROUND
    }
    private val barRect = RectF()

    private var selectionStartMs: Float = 0f
    private var selectionEndMs: Float = 0f
    private var durationMs: Float = 1f
    private var zoomFromMs: Float = 0f
    private var zoomToMs: Float = 1f
    private var playbackPositionMs: Long = -1L

    /** Album-art/player accent; null uses the theme primary. */
    private var accentColor: Int? = null

    /** When true, handle drags snap to the quietest nearby waveform window. */
    var snapEnabled: Boolean = false

    var onRangeChangedListener: ((Float, Float) -> Unit)? = null
    var onSeekListener: ((Float) -> Unit)? = null

    /** Fires while the user pans the waveform to scroll the zoomed window. */
    var onViewportChangedListener: ((Float, Float) -> Unit)? = null

    /** Fires once when a handle drag starts and when it ends (used for undo). */
    var onRangeEditStartedListener: (() -> Unit)? = null
    var onRangeEditEndedListener: (() -> Unit)? = null

    private var activeDraggingHandle: DragHandle? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downZoomFromMs = 0f
    private var panning = false

    private enum class DragHandle { START, END }

    private companion object {
        const val A11Y_SEEK_FORWARD = 10001
        const val A11Y_SEEK_BACKWARD = 10002
        const val A11Y_PAN_LEFT = 10003
        const val A11Y_PAN_RIGHT = 10004
        const val A11Y_SEEK_STEP_MS = 1000f
    }

    init {
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    /** Uses the player/accent colour derived from the current song's artwork. */
    fun setAccentColor(color: Int?) {
        accentColor = color
        invalidate()
    }

    fun setWaveform(waveformString: String?) {
        if (waveformString.isNullOrBlank()) {
            amplitudes = floatArrayOf()
        } else {
            amplitudes = waveformString.split(",").mapNotNull { it.toFloatOrNull() }.toFloatArray()
        }
        invalidate()
    }

    fun setSelectionRange(start: Float, end: Float, totalDuration: Float) {
        durationMs = totalDuration.coerceAtLeast(1f)
        selectionStartMs = start.coerceIn(0f, durationMs)
        selectionEndMs = end.coerceIn(selectionStartMs, durationMs)
        updateAccessibilityDescription()
        invalidate()
    }

    fun setZoomRange(fromMs: Float, toMs: Float, totalDuration: Float) {
        durationMs = totalDuration.coerceAtLeast(1f)
        zoomFromMs = fromMs.coerceIn(0f, durationMs)
        zoomToMs = toMs.coerceIn(zoomFromMs, durationMs).coerceAtLeast((zoomFromMs + 10f).coerceAtMost(durationMs))
        invalidate()
    }

    fun setPlaybackPosition(posMs: Long, totalDuration: Float) {
        playbackPositionMs = posMs
        durationMs = totalDuration.coerceAtLeast(1f)
        invalidate()
    }

    private fun primaryColor(): Int =
        accentColor ?: ThemeUtils.getThemeColor(context, androidx.appcompat.R.attr.colorPrimary)

    private fun onSurfaceColor(): Int =
        ThemeUtils.getThemeColor(context, com.google.android.material.R.attr.colorOnSurface)

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat()
        if (w <= 0f) return false
        val window = TrimmerMath.Window(zoomFromMs, zoomToMs)

        val xToTime: (Float) -> Float = { x ->
            TrimmerMath.timeAtX(x, w, window, durationMs)
        }
        val timeToX: (Float) -> Float = { timeMs ->
            TrimmerMath.xForTime(timeMs, w, window)
        }

        val startX = timeToX(selectionStartMs)
        val endX = timeToX(selectionEndMs)

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                val touchX = event.x
                downX = touchX
                downZoomFromMs = zoomFromMs
                panning = false
                when (TrimmerMath.nearestHandle(touchX, startX, endX, handleTouchRadiusPx)) {
                    TrimmerMath.Handle.START -> {
                        activeDraggingHandle = DragHandle.START
                        parent?.requestDisallowInterceptTouchEvent(true)
                        onRangeEditStartedListener?.invoke()
                        return true
                    }
                    TrimmerMath.Handle.END -> {
                        activeDraggingHandle = DragHandle.END
                        parent?.requestDisallowInterceptTouchEvent(true)
                        onRangeEditStartedListener?.invoke()
                        return true
                    }
                    TrimmerMath.Handle.NONE -> return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (activeDraggingHandle != null) {
                    var time = xToTime(event.x)
                    if (snapEnabled && amplitudes.isNotEmpty()) {
                        val radius = (durationMs / zoomFromMs.let { zoomToMs - zoomFromMs }.coerceAtLeast(1f)) * (36f * density / w)
                        time = TrimmerSafety.snapToQuietest(amplitudes.toList(), time, durationMs, radius)
                    }
                    when (activeDraggingHandle) {
                        DragHandle.START -> {
                            if (time < selectionEndMs - TrimmerMath.MIN_SELECTION_MS) {
                                selectionStartMs = time
                                onRangeChangedListener?.invoke(selectionStartMs, selectionEndMs)
                                updateAccessibilityDescription()
                                invalidate()
                            }
                        }
                        DragHandle.END -> {
                            if (time > selectionStartMs + TrimmerMath.MIN_SELECTION_MS) {
                                selectionEndMs = time
                                onRangeChangedListener?.invoke(selectionStartMs, selectionEndMs)
                                updateAccessibilityDescription()
                                invalidate()
                            }
                        }
                        null -> {}
                    }
                    return true
                }
                // No handle grabbed: a horizontal drag pans the zoomed window.
                // This works at every zoom level, so the user can scroll to the
                // start and the end of the song above 4x as well.
                val dx = event.x - downX
                if (!panning && abs(dx) > touchSlop) {
                    panning = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (panning) {
                    val span = (zoomToMs - zoomFromMs).coerceAtLeast(1f)
                    val deltaMs = -(dx / w) * span
                    val panned = TrimmerMath.panRange(downZoomFromMs, span, deltaMs, durationMs)
                    if (panned.fromMs != zoomFromMs || panned.toMs != zoomToMs) {
                        zoomFromMs = panned.fromMs
                        zoomToMs = panned.toMs
                        onViewportChangedListener?.invoke(zoomFromMs, zoomToMs)
                        invalidate()
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasDraggingHandle = activeDraggingHandle != null
                val wasPanning = panning
                activeDraggingHandle = null
                panning = false
                parent?.requestDisallowInterceptTouchEvent(false)
                if (wasDraggingHandle) {
                    onRangeEditEndedListener?.invoke()
                } else if (event.action == MotionEvent.ACTION_UP && !wasPanning) {
                    performClick()
                    onSeekListener?.invoke(xToTime(event.x))
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.SeekBar"
        info.contentDescription = describeState()
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(A11Y_SEEK_BACKWARD, context.getString(R.string.trim_a11y_seek_back)))
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(A11Y_SEEK_FORWARD, context.getString(R.string.trim_a11y_seek_forward)))
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(A11Y_PAN_LEFT, context.getString(R.string.trim_a11y_pan_left)))
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(A11Y_PAN_RIGHT, context.getString(R.string.trim_a11y_pan_right)))
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val span = (zoomToMs - zoomFromMs).coerceAtLeast(1f)
        return when (action) {
            A11Y_SEEK_FORWARD, A11Y_SEEK_BACKWARD -> {
                val base = if (playbackPositionMs >= 0L) playbackPositionMs.toFloat() else selectionStartMs
                val target = (base + if (action == A11Y_SEEK_FORWARD) A11Y_SEEK_STEP_MS else -A11Y_SEEK_STEP_MS)
                    .coerceIn(0f, durationMs)
                onSeekListener?.invoke(target)
                true
            }
            A11Y_PAN_LEFT, A11Y_PAN_RIGHT -> {
                val delta = if (action == A11Y_PAN_RIGHT) span / 5f else -span / 5f
                val panned = TrimmerMath.panRange(zoomFromMs, span, delta, durationMs)
                zoomFromMs = panned.fromMs
                zoomToMs = panned.toMs
                onViewportChangedListener?.invoke(zoomFromMs, zoomToMs)
                invalidate()
                true
            }
            else -> super.performAccessibilityAction(action, arguments)
        }
    }

    private fun updateAccessibilityDescription() {
        contentDescription = describeState()
    }

    private fun describeState(): String = context.getString(
        R.string.trim_waveform_desc,
        TrimmerSafety.formatTimeMs(selectionStartMs),
        TrimmerSafety.formatTimeMs(selectionEndMs),
    )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val primary = primaryColor()
        val onSurface = onSurfaceColor()
        val dimmedColor = ColorUtils.setAlphaComponent(onSurface, 70)
        val regionColor = ColorUtils.setAlphaComponent(primary, 45)

        val currentZoomSpan = (zoomToMs - zoomFromMs).coerceAtLeast(1f)
        val maxAmp = amplitudes.maxOrNull()?.coerceAtLeast(0.01f) ?: 1f

        fun timeToX(timeMs: Float): Float = ((timeMs - zoomFromMs) / currentZoomSpan) * w

        val startX = timeToX(selectionStartMs)
        val endX = timeToX(selectionEndMs)

        // Selection region overlay, clipped to the view.
        regionPaint.color = regionColor
        canvas.drawRect(startX.coerceIn(0f, w), 0f, endX.coerceIn(0f, w), h, regionPaint)

        if (amplitudes.isNotEmpty()) {
            val visibleBars = (amplitudes.size * currentZoomSpan / durationMs).coerceAtLeast(1f)
            val pitch = w / visibleBars
            val barWidth = (pitch * 0.72f).coerceAtLeast(1.5f)
            val stepMs = durationMs / amplitudes.size
            val first = ((zoomFromMs / stepMs).toInt()).coerceIn(0, amplitudes.size - 1)
            val last = ((zoomToMs / stepMs).toInt()).coerceIn(first, amplitudes.size - 1)
            for (i in first..last) {
                val timeMs = (i + 0.5f) * stepMs
                val xCenter = timeToX(timeMs)
                val amp = (amplitudes[i] / maxAmp).coerceIn(0f, 1f)
                val barHeight = (amp * h * 0.78f).coerceAtLeast(2f * density)
                val top = (h - barHeight) / 2f
                val isSelected = timeMs in selectionStartMs..selectionEndMs
                paint.color = if (isSelected) primary else dimmedColor
                barRect.set(xCenter - barWidth / 2f, top, xCenter + barWidth / 2f, top + barHeight)
                canvas.drawRoundRect(barRect, 2f * density, 2f * density, paint)
            }
        }

        // Start and end handles: line plus round grips at the top and bottom.
        handlePaint.color = primary
        canvas.drawRect(startX - handleLineWidthPx / 2f, 0f, startX + handleLineWidthPx / 2f, h, handlePaint)
        canvas.drawRect(endX - handleLineWidthPx / 2f, 0f, endX + handleLineWidthPx / 2f, h, handlePaint)
        canvas.drawCircle(startX, handleThumbY, handleThumbRadiusPx, handlePaint)
        canvas.drawCircle(startX, h - handleThumbY, handleThumbRadiusPx, handlePaint)
        canvas.drawCircle(endX, handleThumbY, handleThumbRadiusPx, handlePaint)
        canvas.drawCircle(endX, h - handleThumbY, handleThumbRadiusPx, handlePaint)
        thumbOutlinePaint.color = ColorUtils.setAlphaComponent(primary, 200)
        thumbOutlinePaint.strokeWidth = 1.5f * density
        listOf(
            startX to handleThumbY, startX to (h - handleThumbY),
            endX to handleThumbY, endX to (h - handleThumbY),
        ).forEach { (cx, cy) ->
            canvas.drawCircle(cx, cy, handleThumbRadiusPx, thumbOutlinePaint)
        }

        // Playhead progress line.
        if (playbackPositionMs >= 0L && playbackPositionMs.toFloat() in zoomFromMs..zoomToMs) {
            val playheadX = timeToX(playbackPositionMs.toFloat())
            playheadPaint.color = primary
            canvas.drawLine(playheadX, 0f, playheadX, h, playheadPaint)
        }
    }
}
