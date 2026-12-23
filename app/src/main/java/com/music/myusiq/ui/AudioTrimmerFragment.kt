package com.music.myusiq.ui

import android.app.PendingIntent
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import androidx.core.net.toUri
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.music.myusiq.R
import com.music.myusiq.domain.models.Song
import com.music.myusiq.ui.components.TrimmerMath
import com.music.myusiq.ui.components.TrimmerWaveformView
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.AudioTrimmerUtil
import com.music.myusiq.utils.ThemeUtils
import com.music.myusiq.utils.TrimmerSafety
import com.music.myusiq.utils.TrimmerSaveManager
import com.music.myusiq.utils.WaveformExtractor
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AudioTrimmerFragment : Fragment(R.layout.fragment_audio_trimmer) {
    private val viewModel: PlaybackViewModel by activityViewModels()
    private var currentSong: Song? = null
    private var localPlayer: ExoPlayer? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentStartMs = 0f
    private var currentEndMs = 0f
    private var zoomFromMs = 0f
    private var zoomToMs = 0f
    private var zoomLevel = 1f
    private var durationMs = 1f
    private var userSeeking = false
    private var mainWasPlaying = false
    private var loopPreview = false
    private var lastShownPosition = -1L
    private var waveformLoaded = false
    private var saveBusy = false
    private var outputTreeUri: String? = null
    private var pendingRetryRequest: TrimmerSaveManager.Request? = null

    private var waveformView: TrimmerWaveformView? = null
    private var seekBarTrim: Slider? = null
    private var btnPreview: FloatingActionButton? = null
    private var btnSave: MaterialButton? = null
    private var tvStart: TextView? = null
    private var tvEnd: TextView? = null
    private var tvDuration: TextView? = null
    private var tvPosition: TextView? = null
    private var tvWaveformNote: TextView? = null
    private var tvFormatNote: TextView? = null
    private var btnUndo: MaterialButton? = null
    private var btnSnap: MaterialButton? = null
    private var btnZoomReset: MaterialButton? = null
    private var switchFadeIn: MaterialSwitch? = null
    private var switchFadeOut: MaterialSwitch? = null
    private var switchLoop: MaterialSwitch? = null
    private var progressPanel: View? = null
    private var btnCancelTrim: MaterialButton? = null

    private val undoStack = ArrayDeque<Pair<Float, Float>>()

    private val progressRunnable = object : Runnable {
        override fun run() {
            localPlayer?.let { player ->
                val pos = player.currentPosition
                if (!userSeeking && seekBarTrim != null) {
                    val fraction = TrimmerMath.fractionForTime(player.currentPosition.toFloat(), durationMs)
                    if (kotlin.math.abs(seekBarTrim!!.value - fraction) > 0.0001f) {
                        seekBarTrim!!.value = fraction
                    }
                }
                if (player.isPlaying) {
                    if (pos != lastShownPosition) {
                        lastShownPosition = pos
                        waveformView?.setPlaybackPosition(pos, durationMs)
                        updatePositionLabel(pos)
                        // Keep the active position on screen while playing.
                        val span = zoomToMs - zoomFromMs
                        if (span < durationMs - 0.5f && (pos < zoomFromMs || pos > zoomToMs)) {
                            val window = TrimmerMath.ensureVisible(zoomFromMs, span, pos.toFloat(), durationMs)
                            zoomFromMs = window.fromMs
                            zoomToMs = window.toMs
                            waveformView?.setZoomRange(zoomFromMs, zoomToMs, durationMs)
                        }
                    }
                    if (pos >= currentEndMs) {
                        if (loopPreview) {
                            player.seekTo(currentStartMs.toLong())
                            lastShownPosition = -1L
                            waveformView?.setPlaybackPosition(currentStartMs.toLong(), durationMs)
                        } else {
                            player.pause()
                            player.seekTo(currentStartMs.toLong())
                            lastShownPosition = -1L
                            waveformView?.setPlaybackPosition(-1L, durationMs)
                            setPreviewIcon(playing = false)
                        }
                    }
                } else if (lastShownPosition != -1L) {
                    lastShownPosition = -1L
                    waveformView?.setPlaybackPosition(-1L, durationMs)
                }
            }
            mainHandler.postDelayed(this, 100)
        }
    }

    private val folderPicker = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            outputTreeUri = uri.toString()
            try {
                requireContext().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (_: Exception) {
                // A folder that cannot be persisted still works for this save.
            }
        }
        val retry = pendingRetryRequest
        pendingRetryRequest = null
        if (retry != null) {
            startSave((activity?.applicationContext ?: return@registerForActivityResult), retry.copy(outputTreeUri = outputTreeUri))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mainWasPlaying = viewModel.isPlaying.value
        viewModel.pausePlayback()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val songId = arguments?.getLong("songId") ?: return
        outputTreeUri = savedInstanceState?.getString(KEY_TREE_URI)

        val header = view.findViewById<View>(R.id.trimmerHeader)
        header.findViewById<TextView>(R.id.tvHeaderTitle).setText(R.string.trim_audio)
        header.findViewById<TextView>(R.id.tvHeaderSubtitle).visibility = View.GONE
        header.findViewById<View>(R.id.btnBack).setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }

        val tvTitle = view.findViewById<TextView>(R.id.tvTrimTrackTitle)
        val tvArtist = view.findViewById<TextView>(R.id.tvTrimTrackArtist)
        tvStart = view.findViewById(R.id.tvTrimStart)
        tvEnd = view.findViewById(R.id.tvTrimEnd)
        tvDuration = view.findViewById(R.id.tvSelectionDuration)
        tvPosition = view.findViewById(R.id.tvTrimPosition)
        tvWaveformNote = view.findViewById(R.id.tvTrimWaveformNote)
        tvFormatNote = view.findViewById(R.id.tvTrimFormatNote)
        btnPreview = view.findViewById(R.id.btnPreviewTrim)
        btnSave = view.findViewById(R.id.btnSaveTrim)
        btnUndo = view.findViewById(R.id.btnUndoTrim)
        btnSnap = view.findViewById(R.id.btnSnapTrim)
        btnZoomReset = view.findViewById(R.id.btnZoomReset)
        waveformView = view.findViewById(R.id.trimmerWaveformView)
        seekBarTrim = view.findViewById(R.id.seekBarTrim)
        // The seek bar now lives inside the waveform view (drag the playhead).
        seekBarTrim?.visibility = View.GONE
        switchFadeIn = view.findViewById(R.id.switchFadeIn)
        switchFadeOut = view.findViewById(R.id.switchFadeOut)
        switchLoop = view.findViewById(R.id.switchLoopPreview)
        progressPanel = view.findViewById(R.id.trimProgressPanel)
        btnCancelTrim = view.findViewById(R.id.btnCancelTrim)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        localPlayer = ExoPlayer.Builder(requireContext())
            .setAudioAttributes(audioAttributes, true)
            .build()
        localPlayer?.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (isAdded) Toast.makeText(requireContext(), R.string.trim_original_missing, Toast.LENGTH_LONG).show()
            }
        })

        setupStaticControls()

        viewLifecycleOwner.lifecycleScope.launch {
            val songs = viewModel.songsLibrary.first()
            currentSong = songs.find { it.id == songId }
            val song = currentSong
            if (song == null) {
                Toast.makeText(requireContext(), R.string.trim_original_missing, Toast.LENGTH_LONG).show()
                return@launch
            }
            tvTitle.text = song.title
            tvArtist.text = song.artist
            tvFormatNote?.text = getString(R.string.trim_wav_note)
            tvFormatNote?.visibility = View.GONE

            val mediaItem = MediaItem.fromUri(File(song.path).toUri())
            localPlayer?.setMediaItem(mediaItem)
            localPlayer?.prepare()

            val originalFile = File(song.path)
            val restored = withContext(Dispatchers.IO) {
                TrimmerSaveManager.recoverPending(requireContext().applicationContext)
            }
            if (restored > 0 && isAdded) {
                Toast.makeText(requireContext(), R.string.trim_restored, Toast.LENGTH_LONG).show()
            }

            val realDurationMs = withContext(Dispatchers.IO) { readRealDurationMs(song, originalFile) }
            durationMs = if (realDurationMs > 0L) realDurationMs.toFloat() else song.duration.toFloat().coerceAtLeast(1f)

            val sourceExt = TrimmerSafety.extensionOf(originalFile.name).ifBlank { "mp3" }
            val info = withContext(Dispatchers.IO) { AudioTrimmerUtil.sourceInfo(song.path) }
            if (info == null) {
                tvWaveformNote?.setText(R.string.trim_unsupported_format)
                tvWaveformNote?.visibility = View.VISIBLE
                btnSave?.isEnabled = false
                btnPreview?.isEnabled = false
            }

            val savedState = readSessionState(savedInstanceState)
            val initial = savedState?.clamped(durationMs) ?: TrimmerMath.SessionState(
                selectionStartMs = 0f,
                selectionEndMs = durationMs,
                zoomFromMs = 0f,
                zoomToMs = durationMs,
                zoomLevel = 1f,
                playheadMs = 0f,
            )
            currentStartMs = initial.selectionStartMs
            currentEndMs = initial.selectionEndMs
            zoomFromMs = initial.zoomFromMs
            zoomToMs = initial.zoomToMs
            zoomLevel = initial.zoomLevel

            applySelectionToViews()
            btnZoomReset?.text = "${zoomLevel.toInt()}x"
            waveformView?.setSelectionRange(currentStartMs, currentEndMs, durationMs)
            waveformView?.setZoomRange(zoomFromMs, zoomToMs, durationMs)
            waveformView?.setAccentColor(computeReadableAccent())
            updateSelectionLabels()
            if (initial.playheadMs > 0f) {
                localPlayer?.seekTo(initial.playheadMs.toLong())
                waveformView?.setPlaybackPosition(initial.playheadMs.toLong(), durationMs)
                lastShownPosition = initial.playheadMs.toLong()
                updatePositionLabel(initial.playheadMs.toLong())
            } else {
                updatePositionLabel(0L)
            }
            seekBarTrim?.value = TrimmerMath.fractionForTime(currentStartMs, durationMs)
            loadWaveform(song, originalFile, savedInstanceState != null)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.currentVibrantColor.collect {
                        waveformView?.setAccentColor(computeReadableAccent())
                    }
                }
                launch {
                    TrimmerSaveManager.status.collectLatest { status -> onSaveStatus(status) }
                }
            }
        }
        mainHandler.post(progressRunnable)
    }

    private fun computeReadableAccent(): Int? {
        val ctx = context ?: return null
        val accent = viewModel.currentVibrantColor.value ?: return null
        val surface = ThemeUtils.getThemeColor(ctx, com.google.android.material.R.attr.colorSurface)
        val contrast = ColorUtils.calculateContrast(accent, surface)
        return if (contrast >= 3.0) accent else null
    }

    private fun setupStaticControls() {
        waveformView?.onRangeChangedListener = { start, end ->
            currentStartMs = start
            currentEndMs = end
            updateSelectionLabels()
        }
        waveformView?.onRangeEditStartedListener = {
            pushUndo()
            pausePreview()
        }
        waveformView?.onRangeEditEndedListener = { updateUndoButton() }
        waveformView?.onSeekListener = { seekTime ->
            pausePreview()
            localPlayer?.seekTo(seekTime.toLong())
            waveformView?.setPlaybackPosition(seekTime.toLong(), durationMs)
            lastShownPosition = seekTime.toLong()
            updatePositionLabel(seekTime.toLong())
        }
        waveformView?.onPlayheadDragListener = { seekTime ->
            localPlayer?.seekTo(seekTime.toLong())
            waveformView?.setPlaybackPosition(seekTime.toLong(), durationMs)
            lastShownPosition = seekTime.toLong()
            updatePositionLabel(seekTime.toLong())
        }
        waveformView?.onViewportChangedListener = { from, to ->
            zoomFromMs = from
            zoomToMs = to
        }

        seekBarTrim?.valueFrom = 0f
        seekBarTrim?.valueTo = 1f
        seekBarTrim?.value = 0f
        seekBarTrim?.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val seekTime = TrimmerMath.timeForSeekFraction(value, durationMs)
            localPlayer?.pause()
            localPlayer?.seekTo(seekTime.toLong())
            setPreviewIcon(playing = false)
            followSeek(seekTime)
            updatePositionLabel(seekTime.toLong())
        }
        seekBarTrim?.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                userSeeking = true
                localPlayer?.pause()
                setPreviewIcon(playing = false)
            }

            override fun onStopTrackingTouch(slider: Slider) {
                val seekTime = TrimmerMath.timeForSeekFraction(slider.value, durationMs)
                userSeeking = false
                localPlayer?.seekTo(seekTime.toLong())
                followSeek(seekTime)
                if (currentSong != null && durationMs > 0f) {
                    localPlayer?.play()
                    setPreviewIcon(playing = true)
                }
            }
        })

        val btnZoomIn = view?.findViewById<MaterialButton>(R.id.btnZoomIn)
        val btnZoomOut = view?.findViewById<MaterialButton>(R.id.btnZoomOut)
        btnZoomIn?.setOnClickListener {
            if (zoomLevel < TrimmerMath.MAX_ZOOM) {
                zoomLevel = TrimmerMath.clampZoomLevel(zoomLevel * 2f)
                applyZoom()
            }
        }
        btnZoomOut?.setOnClickListener {
            if (zoomLevel > TrimmerMath.MIN_ZOOM) {
                zoomLevel = TrimmerMath.clampZoomLevel(zoomLevel / 2f)
                applyZoom()
            }
        }
        btnZoomReset?.setOnClickListener {
            zoomLevel = TrimmerMath.MIN_ZOOM
            zoomFromMs = 0f
            zoomToMs = durationMs
            btnZoomReset?.text = "1x"
            btnZoomReset?.contentDescription = getString(R.string.trim_reset_zoom)
            waveformView?.setZoomRange(zoomFromMs, zoomToMs, durationMs)
        }

        btnPreview?.setOnClickListener {
            val player = localPlayer ?: return@setOnClickListener
            if (player.isPlaying) {
                player.pause()
                setPreviewIcon(playing = false)
            } else {
                val startMs = currentStartMs.toLong()
                if (player.currentPosition < startMs || player.currentPosition >= currentEndMs.toLong()) {
                    player.seekTo(startMs)
                }
                player.play()
                setPreviewIcon(playing = true)
            }
        }
        switchLoop?.setOnCheckedChangeListener { _, checked -> loopPreview = checked }

        btnUndo?.setOnClickListener { undoSelection() }
        view?.findViewById<MaterialButton>(R.id.btnResetSelection)?.setOnClickListener {
            if (currentStartMs != 0f || currentEndMs != durationMs) {
                pushUndo()
                currentStartMs = 0f
                currentEndMs = durationMs
                waveformView?.setSelectionRange(currentStartMs, currentEndMs, durationMs)
                updateSelectionLabels()
            }
        }
        btnSnap?.setOnClickListener {
            // MaterialButton with checkable=true toggles isChecked before onClick.
            waveformView?.snapEnabled = btnSnap?.isChecked == true
        }
        view?.findViewById<View>(R.id.rowTrimStart)?.setOnClickListener { showTimeEntryDialog(start = true) }
        view?.findViewById<View>(R.id.rowTrimEnd)?.setOnClickListener { showTimeEntryDialog(start = false) }
        listOfNotNull(switchFadeIn, switchFadeOut).forEach { sw ->
            sw.setOnCheckedChangeListener { _, _ -> updateFadeNote() }
        }
        btnSave?.setOnClickListener { showSaveOptionsDialog() }
        btnCancelTrim?.setOnClickListener { TrimmerSaveManager.cancel() }
    }

    private fun updateFadeNote() {
        val fadeOn = (switchFadeIn?.isChecked == true) || (switchFadeOut?.isChecked == true)
        tvFormatNote?.visibility = if (fadeOn) View.VISIBLE else View.GONE
    }

    private fun applySelectionToViews() {
        waveformView?.setSelectionRange(currentStartMs, currentEndMs, durationMs)
        updateSelectionLabels()
    }

    private fun loadWaveform(song: Song, file: File, restoring: Boolean) {
        val appContext = requireContext().applicationContext
        val uri = file.toUri()
        viewLifecycleOwner.lifecycleScope.launch {
            val (cached, fresh) = withContext(Dispatchers.IO) {
                val cache = TrimmerSafety.TrimmerWaveformCache(File(appContext.filesDir, "trimmer_waveforms"))
                val key = TrimmerSafety.waveformCacheKey(file.absolutePath, file.length(), file.lastModified())
                val hit = cache.read(key)
                if (hit != null) {
                    hit to false
                } else {
                    val extracted = WaveformExtractor.extractWaveform(
                        appContext,
                        uri,
                        windowCount = WaveformExtractor.TRIMMER_WINDOW_COUNT,
                        allowSyntheticFallback = false,
                    )
                    if (!extracted.isNullOrBlank()) cache.write(key, extracted)
                    extracted to true
                }
            }
            val wf = cached
            if (!isAdded) return@launch
            waveformLoaded = !wf.isNullOrBlank()
            if (waveformLoaded) {
                waveformView?.setWaveform(wf)
                waveformView?.setSelectionRange(currentStartMs, currentEndMs, durationMs)
                waveformView?.setZoomRange(zoomFromMs, zoomToMs, durationMs)
            } else {
                tvWaveformNote?.setText(R.string.trim_waveform_missing)
                tvWaveformNote?.visibility = View.VISIBLE
            }
            if (fresh) {
                com.music.myusiq.utils.AppLog.d("AudioTrimmer", "waveform decoded fresh for ${song.id}")
            }
        }
    }

    private fun readRealDurationMs(song: Song, file: File): Long {
        if (!file.isFile) return 0L
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (ms > 0L) ms else AudioTrimmerUtil.sourceInfo(file.absolutePath)?.durationMs ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun followSeek(timeMs: Float) {
        val span = zoomToMs - zoomFromMs
        if (span < durationMs - 0.5f) {
            val window = TrimmerMath.ensureVisible(zoomFromMs, span, timeMs, durationMs)
            zoomFromMs = window.fromMs
            zoomToMs = window.toMs
            waveformView?.setZoomRange(zoomFromMs, zoomToMs, durationMs)
        }
        waveformView?.setPlaybackPosition(timeMs.toLong(), durationMs)
        lastShownPosition = timeMs.toLong()
        seekBarTrim?.let { if (!userSeeking) it.value = TrimmerMath.fractionForTime(timeMs, durationMs) }
    }

    private fun applyZoom() {
        zoomLevel = TrimmerMath.clampZoomLevel(zoomLevel)
        val span = TrimmerMath.zoomSpan(durationMs, zoomLevel)
        val player = localPlayer
        val center = if (player != null && player.isPlaying) {
            player.currentPosition.toFloat()
        } else {
            val selectionCenter = (currentStartMs + currentEndMs) / 2f
            if (selectionCenter in zoomFromMs..zoomToMs) selectionCenter else (zoomFromMs + zoomToMs) / 2f
        }
        val window = TrimmerMath.zoomRangeAround(center, span, durationMs)
        zoomFromMs = window.fromMs
        zoomToMs = window.toMs
        btnZoomReset?.text = "${zoomLevel.toInt()}x"
        waveformView?.setZoomRange(zoomFromMs, zoomToMs, durationMs)
        if (player != null && player.isPlaying) {
            waveformView?.setPlaybackPosition(player.currentPosition, durationMs)
        }
    }

    private fun setPreviewIcon(playing: Boolean) {
        btnPreview?.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        btnPreview?.contentDescription = getString(
            if (playing) R.string.cd_pause else R.string.cd_play
        ) + " - " + getString(R.string.preview_selection)
    }

    private fun pausePreview() {
        localPlayer?.let { if (it.isPlaying) { it.pause(); setPreviewIcon(false) } }
    }

    private fun pushUndo() {
        undoStack.addLast(currentStartMs to currentEndMs)
        while (undoStack.size > 20) undoStack.removeFirst()
        updateUndoButton()
    }

    private fun undoSelection() {
        val prev = undoStack.removeLastOrNull() ?: return
        currentStartMs = prev.first
        currentEndMs = prev.second
        waveformView?.setSelectionRange(currentStartMs, currentEndMs, durationMs)
        updateSelectionLabels()
        updateUndoButton()
    }

    private fun updateUndoButton() {
        btnUndo?.isEnabled = undoStack.isNotEmpty()
    }

    private fun showTimeEntryDialog(start: Boolean) {
        val ctx = context ?: return
        val input = TextInputEditText(ctx).apply {
            hint = getString(R.string.trim_time_dialog_hint)
            setText(
                TrimmerSafety.formatTimeMs(if (start) currentStartMs else currentEndMs)
            )
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(if (start) R.string.trim_time_dialog_start_title else R.string.trim_time_dialog_end_title)
            .setView(input)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                val parsed = TrimmerSafety.parseTimeInput(input.text?.toString().orEmpty(), durationMs)
                if (parsed == null || !TrimmerSafety.validSelection(
                        if (start) parsed else currentStartMs,
                        if (start) currentEndMs else parsed,
                        durationMs,
                    )
                ) {
                    Toast.makeText(ctx, R.string.trim_time_invalid, Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                pushUndo()
                if (start) currentStartMs = parsed else currentEndMs = parsed
                applySelectionToViews()
            }
            .show()
    }

    private fun showSaveOptionsDialog() {
        val song = currentSong ?: return
        if (durationMs <= 1f) return
        if (!TrimmerSafety.validSelection(currentStartMs, currentEndMs, durationMs)) {
            Toast.makeText(requireContext(), R.string.trim_empty_selection, Toast.LENGTH_LONG).show()
            return
        }
        val startMs = currentStartMs.toLong().coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        val endMs = currentEndMs.toLong().coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        val fadeIn = switchFadeIn?.isChecked == true
        val fadeOut = switchFadeOut?.isChecked == true
        val ctx = requireContext()
        val plan = TrimmerSaveManager.plan(ctx, song.id, song.path, startMs, endMs, fadeIn, fadeOut, replace = true)
        val originalFile = File(song.path)
        val defaultBase = "trimmed_${originalFile.nameWithoutExtension}"

        val container = FrameLayout(ctx)
        val editText = TextInputEditText(ctx)
        val lp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        lp.setMargins((24 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (24 * resources.displayMetrics.density).toInt(), 0)
        editText.layoutParams = lp
        editText.hint = getString(R.string.trim_file_name_hint)
        editText.setText(defaultBase)
        container.addView(editText)

        val infoText = getString(
            R.string.trim_save_info,
            plan.extension.uppercase(Locale.ROOT),
            plan.bitrate / 1000,
            formatSize(plan.estimatedBytes),
        )
        val message = buildString {
            append(getString(R.string.trim_save_message))
            append("\n")
            append(infoText)
            if (!plan.replaceAllowed) {
                append("\n")
                append(getString(R.string.trim_invalid_target))
            }
        }

        val builder = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.trim_save_title)
            .setMessage(message)
            .setView(container)
            .setNeutralButton(R.string.cancel, null)
            .setPositiveButton(R.string.trim_save_new) { _, _ ->
                val entered = editText.text?.toString()?.ifBlank { defaultBase } ?: defaultBase
                startSave(ctx.applicationContext, TrimmerSaveManager.Request(
                    songId = song.id, songPath = song.path, songTitle = song.title,
                    startMs = startMs, endMs = endMs, replace = false, newName = entered,
                    fadeIn = fadeIn, fadeOut = fadeOut, outputTreeUri = outputTreeUri,
                ))
            }
        if (plan.replaceAllowed) {
            builder.setNegativeButton(R.string.trim_replace_current) { _, _ ->
                confirmReplace(song, startMs, endMs, fadeIn, fadeOut, plan)
            }
        }
        builder.show()
    }

    private fun confirmReplace(
        song: Song,
        startMs: Int,
        endMs: Int,
        fadeIn: Boolean,
        fadeOut: Boolean,
        plan: TrimmerSaveManager.SavePlan,
    ) {
        val ctx = context ?: return
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.trim_replace_title)
            .setMessage(R.string.trim_replace_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.trim_replace_confirm) { _, _ ->
                startSave(ctx.applicationContext, TrimmerSaveManager.Request(
                    songId = song.id, songPath = song.path, songTitle = song.title,
                    startMs = startMs, endMs = endMs, replace = true, newName = File(song.path).nameWithoutExtension,
                    fadeIn = fadeIn, fadeOut = fadeOut,
                ))
            }
            .show()
    }

    private fun startSave(appContext: android.content.Context, request: TrimmerSaveManager.Request) {
        if (saveBusy) return
        pendingRetryRequest = null
        // Activity-scoped ViewModel survives the trimmer screen when a save is still running.
        val vm = viewModel
        TrimmerSaveManager.start(appContext, request) { grant ->
            handleWriteGrant(appContext, vm, grant, request)
        }
    }

    private fun handleWriteGrant(
        appContext: android.content.Context,
        vm: PlaybackViewModel,
        grant: TrimmerSaveManager.WriteGrant,
        request: TrimmerSaveManager.Request,
    ) {
        val main = Handler(Looper.getMainLooper())
        main.post {
            val uri = Uri.parse(grant.mediaUri)
            val pending: PendingIntent? = when {
                grant.recoverableIntent != null -> grant.recoverableIntent
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    runCatching { MediaStore.createWriteRequest(appContext.contentResolver, listOf(uri)) }.getOrNull()
                else -> null
            }
            if (pending == null) {
                if (isAdded) showErrorDialog(TrimmerSaveManager.ErrorKind.PERMISSION, request)
                return@post
            }
            vm.requestTrimmerWriteRetry(pending) {
                TrimmerSaveManager.start(appContext, request) { grant2 -> handleWriteGrant(appContext, vm, grant2, request) }
            }
        }
    }

    private fun onSaveStatus(status: TrimmerSaveManager.Status) {
        when (status) {
            is TrimmerSaveManager.Status.Idle -> Unit
            is TrimmerSaveManager.Status.Running -> {
                saveBusy = true
                progressPanel?.visibility = View.VISIBLE
                btnSave?.isEnabled = false
                btnCancelTrim?.isEnabled = true
            }
            is TrimmerSaveManager.Status.Success -> {
                saveBusy = false
                progressPanel?.visibility = View.GONE
                btnSave?.isEnabled = true
                TrimmerSaveManager.clearStatus()
                if (!isAdded) return
                val savedUri = status.uri?.takeIf { it.isNotBlank() }
                val savedFile = status.filePath?.takeIf { it.isNotBlank() }
                if (savedFile != null) {
                    MediaScannerConnection.scanFile(requireContext(), arrayOf(savedFile), null) { _, _ ->
                        viewModel.loadSongs(force = true)
                    }
                }
                viewModel.loadSongs(force = true)
                if (status.replace) {
                    Toast.makeText(requireContext(), R.string.trim_success_message, Toast.LENGTH_SHORT).show()
                    requireActivity().onBackPressedDispatcher.onBackPressed()
                } else {
                    showTrimSuccessDialog(savedUri, savedFile, status.displayName, status.mime)
                }
            }
            is TrimmerSaveManager.Status.Failed -> {
                saveBusy = false
                progressPanel?.visibility = View.GONE
                btnSave?.isEnabled = true
                TrimmerSaveManager.clearStatus()
                if (status.kind == TrimmerSaveManager.ErrorKind.CANCELLED) {
                    if (isAdded) Toast.makeText(requireContext(), R.string.trim_cancelled, Toast.LENGTH_SHORT).show()
                } else if (isAdded) {
                    showErrorDialog(status.kind, status.retry)
                }
            }
        }
    }

    private fun showErrorDialog(kind: TrimmerSaveManager.ErrorKind, retry: TrimmerSaveManager.Request?) {
        if (!isAdded) return
        val ctx = requireContext()
        val reason = when (kind) {
            TrimmerSaveManager.ErrorKind.NO_SPACE -> R.string.trim_error_no_space
            TrimmerSaveManager.ErrorKind.PERMISSION -> R.string.trim_error_no_permission
            TrimmerSaveManager.ErrorKind.FILE_IN_USE -> R.string.trim_error_file_in_use
            TrimmerSaveManager.ErrorKind.BAD_TARGET -> R.string.trim_invalid_target
            TrimmerSaveManager.ErrorKind.UNSUPPORTED -> R.string.trim_unsupported_format
            else -> R.string.trim_error_unknown
        }
        val builder = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.trim_error_title)
            .setMessage(reason)
            .setNegativeButton(R.string.cancel, null)
        if (retry != null && kind != TrimmerSaveManager.ErrorKind.BAD_TARGET && kind != TrimmerSaveManager.ErrorKind.UNSUPPORTED) {
            builder.setPositiveButton(R.string.trim_retry) { _, _ ->
                startSave(ctx.applicationContext, retry)
            }
        }
        if (retry != null && !retry.replace) {
            builder.setNeutralButton(R.string.trim_choose_folder) { _, _ ->
                pendingRetryRequest = retry
                folderPicker.launch(null)
            }
        } else if (retry != null && retry.replace &&
            (kind == TrimmerSaveManager.ErrorKind.BAD_TARGET || kind == TrimmerSaveManager.ErrorKind.PERMISSION)
        ) {
            builder.setNeutralButton(R.string.trim_save_copy_instead) { _, _ ->
                startSave(ctx.applicationContext, retry.copy(replace = false, newName = "trimmed_${File(retry.songPath).nameWithoutExtension}"))
            }
        }
        builder.show()
    }

    private fun showTrimSuccessDialog(savedUri: String?, savedFile: String?, displayName: String, mime: String) {
        val ctx = context ?: return
        val builder = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.trim_success_title)
            .setMessage(getString(R.string.trim_success_named, displayName))
            .setPositiveButton(R.string.done) { _, _ ->
                if (isAdded) requireActivity().onBackPressedDispatcher.onBackPressed()
            }
        if (savedUri != null || savedFile != null) {
            builder.setNeutralButton(R.string.trim_share) { _, _ -> shareSaved(ctx, savedUri, savedFile, mime) }
            builder.setNegativeButton(R.string.trim_set_ringtone) { _, _ ->
                setSavedAsRingtone(ctx, savedUri, savedFile, mime, displayName)
            }
        }
        builder.show()
    }

    private fun shareSaved(ctx: android.content.Context, savedUri: String?, savedFile: String?, mime: String) {
        try {
            val uri = if (savedUri != null) {
                Uri.parse(savedUri)
            } else {
                val file = File(savedFile ?: return)
                FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            }
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(shareIntent, ctx.getString(R.string.trim_share_title)))
        } catch (e: Exception) {
            Toast.makeText(ctx, R.string.trim_share_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun setSavedAsRingtone(ctx: android.content.Context, savedUri: String?, savedFile: String?, mime: String, displayName: String) {
        val app = ctx.applicationContext
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                TrimmerSaveManager.setAsRingtone(app, savedUri, savedFile, mime, displayName)
            }
            if (!isAdded) return@launch
            when (result) {
                TrimmerSaveManager.RingtoneResult.Ok ->
                    Toast.makeText(requireContext(), R.string.trim_ringtone_ok, Toast.LENGTH_SHORT).show()
                TrimmerSaveManager.RingtoneResult.NeedsWriteSettings -> {
                    Toast.makeText(requireContext(), R.string.trim_ringtone_need_settings, Toast.LENGTH_LONG).show()
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${requireContext().packageName}")))
                    } catch (_: Exception) {
                        Toast.makeText(requireContext(), R.string.trim_ringtone_failed, Toast.LENGTH_SHORT).show()
                    }
                }
                TrimmerSaveManager.RingtoneResult.Failed ->
                    Toast.makeText(requireContext(), R.string.trim_ringtone_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateSelectionLabels() {
        tvStart?.text = TrimmerSafety.formatTimeMs(currentStartMs)
        tvEnd?.text = TrimmerSafety.formatTimeMs(currentEndMs)
        tvDuration?.text = TrimmerSafety.formatTimeMs((currentEndMs - currentStartMs).coerceAtLeast(0f))
    }

    private fun updatePositionLabel(positionMs: Long) {
        tvPosition?.text = getString(
            R.string.trim_position_format,
            TrimmerSafety.formatTimeMs(positionMs.toFloat()),
            TrimmerSafety.formatTimeMs(durationMs),
        )
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val mb = bytes / (1024f * 1024f)
        return if (mb >= 1f) String.format(Locale.US, "%.1f MB", mb)
        else String.format(Locale.US, "%d KB", (bytes / 1024L).coerceAtLeast(1L))
    }

    private fun writeSessionState(out: Bundle) {
        val state = TrimmerMath.SessionState(
            currentStartMs, currentEndMs, zoomFromMs, zoomToMs, zoomLevel,
            localPlayer?.currentPosition?.toFloat()?.coerceAtLeast(0f) ?: 0f,
        )
        out.putFloat(KEY_START, state.selectionStartMs)
        out.putFloat(KEY_END, state.selectionEndMs)
        out.putFloat(KEY_ZOOM_FROM, state.zoomFromMs)
        out.putFloat(KEY_ZOOM_TO, state.zoomToMs)
        out.putFloat(KEY_ZOOM_LEVEL, state.zoomLevel)
        out.putFloat(KEY_PLAYHEAD, state.playheadMs)
        out.putString(KEY_TREE_URI, outputTreeUri)
    }

    private fun readSessionState(saved: Bundle?): TrimmerMath.SessionState? {
        if (saved == null || !saved.containsKey(KEY_START)) return null
        return TrimmerMath.SessionState(
            saved.getFloat(KEY_START, 0f),
            saved.getFloat(KEY_END, durationMs),
            saved.getFloat(KEY_ZOOM_FROM, 0f),
            saved.getFloat(KEY_ZOOM_TO, durationMs),
            saved.getFloat(KEY_ZOOM_LEVEL, 1f),
            saved.getFloat(KEY_PLAYHEAD, 0f),
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        writeSessionState(outState)
    }

    override fun onStop() {
        super.onStop()
        pausePreview()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        mainHandler.removeCallbacks(progressRunnable)
        localPlayer?.release()
        localPlayer = null
        waveformView = null
        seekBarTrim = null
        btnPreview = null
        btnSave = null
        val activity = activity
        if (mainWasPlaying && activity != null && !activity.isChangingConfigurations && !TrimmerSaveManager.isRunning()) {
            viewModel.resumePlayback()
        }
    }

    private companion object {
        const val KEY_START = "trim_start_ms"
        const val KEY_END = "trim_end_ms"
        const val KEY_ZOOM_FROM = "trim_zoom_from_ms"
        const val KEY_ZOOM_TO = "trim_zoom_to_ms"
        const val KEY_ZOOM_LEVEL = "trim_zoom_level"
        const val KEY_PLAYHEAD = "trim_playhead_ms"
        const val KEY_TREE_URI = "trim_tree_uri"
    }
}
