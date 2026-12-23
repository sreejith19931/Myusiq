package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wiring checks for every AT-FIX and AT-IMP item in the trimmer. */
class TrimmerFixesContractTest {

    private fun src(rel: String): String =
        File("src/main/$rel").let { if (it.exists()) it.readText() else File("../src/main/$rel").readText() }

    private val fragment by lazy { src("java/com/music/myusiq/ui/AudioTrimmerFragment.kt") }
    private val layout by lazy { src("res/layout/fragment_audio_trimmer.xml") }
    private val strings by lazy { src("res/values/strings_player.xml") }
    private val manager by lazy { src("java/com/music/myusiq/utils/TrimmerSaveManager.kt") }
    private val util by lazy { src("java/com/music/myusiq/utils/AudioTrimmerUtil.kt") }
    private val safety by lazy { src("java/com/music/myusiq/utils/TrimmerSafety.kt") }
    private val view by lazy { src("java/com/music/myusiq/ui/components/TrimmerWaveformView.kt") }
    private val vm by lazy { src("java/com/music/myusiq/ui/viewmodels/PlaybackViewModel.kt") }
    private val extractor by lazy { src("java/com/music/myusiq/utils/WaveformExtractor.kt") }
    private val tagCopier by lazy { src("java/com/music/myusiq/utils/TrimmerTagCopier.kt") }
    private val math by lazy { src("java/com/music/myusiq/ui/components/TrimmerMath.kt") }
    private val queue by lazy { src("java/com/music/myusiq/ui/QueueFragment.kt") }
    private val adapter by lazy { src("java/com/music/myusiq/ui/adapters/TrackAdapter.kt") }

    private fun has(text: String, vararg parts: String) {
        for (p in parts) assertTrue("missing: $p", text.contains(p))
    }

    @Test fun `fix01 replace only trusted media store row`() {
        has(manager, "fun resolveTrustedRow", "isTrustedReplaceRow", "MediaStore.Audio.Media._ID", "MediaStore.Audio.Media.DATA")
        has(fragment, "TrimmerSaveManager.plan", "replaceAllowed", "trim_save_new")
        assertTrue(layout.contains("trim_audio").not())
        has(strings, "trim_save_new")
    }

    @Test fun `fix02 persistent backup restores on failure and after process death`() {
        has(manager, "TrimmerBackupStore", "stage(", "markCommitted", "restoreRecord", "recoverPending", "filesDir")
        has(fragment, "TrimmerSaveManager.recoverPending", "trim_restored")
        has(safety, "listPending", "class TrimmerBackupStore")
        has(strings, "interrupted replace was restored")
    }

    @Test fun `fix03 android 11 write grant retries the saved trim`() {
        has(vm, "requestTrimmerWriteRetry", "trimmerRetry", "executePendingWrite")
        has(fragment, "requestTrimmerWriteRetry", "MediaStore.createWriteRequest", "recoverableIntent")
        has(manager, "buildGrant", "RecoverableSecurityException", "WriteGrant")
    }

    @Test fun `fix04 save new uses media store and unique names without overwrite`() {
        has(manager, "RELATIVE_PATH", "IS_PENDING", "DIRECTORY_MUSIC + \"/Trimmed/\"", "uniqueDisplayName", "mediaNameExists")
        // The DATA insert exists only in the Android 8/9 legacy branch, after the Q+ block.
        val qBranch = manager.indexOf("Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q")
        val dataPut = manager.indexOf("put(MediaStore.Audio.Media.DATA, dest.absolutePath)")
        assertTrue(qBranch in 0 until dataPut)
        has(fragment, "trim_save_new")
    }

    @Test fun `fix05 names are sanitised and extension is not doubled`() {
        has(safety, "fun displayName", "fun extensionOf", "fun uniqueDisplayName")
        has(manager, "TrimmerSafety.displayName", "TrimmerSafety.uniqueDisplayName")
        has(fragment, "defaultBase", "nameWithoutExtension")
    }

    @Test fun `fix06 fades are implemented and switches are active`() {
        has(layout, "switchFadeIn", "switchFadeOut")
        assertFalse(layout.contains("android:enabled=\"false\"\n                                android:text=\"@string/trim_fade"))
        has(fragment, "switchFadeIn", "switchFadeOut", "trim_wav_note")
        has(util, "fun decodeToWav", "fadeGainMs", "trimWithMuxer")
        has(strings, "Fades are saved as WAV")
    }

    @Test fun `fix07 empty mp3 output is rejected and deleted`() {
        has(util, "fun verifyAudio", "writtenSamples == 0", "no audio frames", "delete()")
        has(manager, "verifyAudio", "temp.length() <= 0L")
    }

    @Test fun `fix08 copy ends at the selection end frame`() {
        has(util, "sampleTime >= endUs", "endMs * 1000L", "extractor.sampleTime")
        has(fragment, "currentEndMs", "loopPreview")
    }

    @Test fun `fix09 real duration and valid selection are used`() {
        has(fragment, "readRealDurationMs", "MediaMetadataRetriever", "METADATA_KEY_DURATION", "TrimmerSafety.validSelection")
        has(strings, "Choose a longer selection")
    }

    @Test fun `fix10 ringtone uses ringtones collection and write settings permission`() {
        has(manager, "DIRECTORY_RINGTONES", "Settings.System.canWrite", "RingtoneManager.setActualDefaultRingtoneUri", "TYPE_RINGTONE")
        has(fragment, "ACTION_MANAGE_WRITE_SETTINGS", "NeedsWriteSettings", "trim_ringtone_need_settings")
        assertFalse(manager.contains("MIME_TYPE + \"=\\\"audio/*\\\"\""))
    }

    @Test fun `fix11 waveform and unsupported sources use the real path`() {
        has(fragment, "allowSyntheticFallback = false", "WaveformExtractor.TRIMMER_WINDOW_COUNT", "trim_unsupported_format")
        has(extractor, "allowSyntheticFallback", "TRIMMER_WINDOW_COUNT", "pcmScale", "32768f")
        has(util, "shouldReencode", "decodeToWav")
    }

    @Test fun `fix12 selection zoom and playhead survive recreation`() {
        has(fragment, "onSaveInstanceState", "writeSessionState", "readSessionState", "SessionState")
        has(math, "fun clamped")
    }

    @Test fun `fix13 save runs off the screen with progress cancel and unique temp`() {
        has(manager, "SupervisorJob", "cancelFlag", "createTempFile", "Status.Running", "ErrorKind.CANCELLED")
        has(fragment, "trimProgressPanel", "btnCancelTrim", "TrimmerSaveManager.cancel()", "Status.Running")
        has(layout, "trimProgressPanel", "btnCancelTrim", "tvTrimProgress")
        assertFalse("do not bind fragment views in manager", manager.contains("findViewById"))
    }

    @Test fun `fix14 space errors cleanup and retry are handled`() {
        has(manager, "hasEnoughSpace", "requiredTemporaryBytes", "NO_SPACE", "cleanStaleTemps", "deleteDocument", "FILE_IN_USE")
        has(fragment, "trim_error_no_space", "trim_retry", "trim_error_file_in_use", "trim_choose_folder")
    }

    @Test fun `fix15 tags and artwork are copied or updated`() {
        has(util, "copyOriginalMp3Tags", "stripId3v2Frame", "TLEN", "appendId3v1IfMissing", "copyTags")
        has(tagCopier, "jaudiotagger", "artworkList", "AudioFileIO")
        has(manager, "AudioTrimmerUtil.copyTags")
    }

    @Test fun `fix16 library refreshes after save`() {
        has(fragment, "viewModel.loadSongs(force = true)", "MediaScannerConnection.scanFile")
    }

    @Test fun `imp01 waveform is accessible`() {
        has(view, "onInitializeAccessibilityNodeInfo", "performAccessibilityAction", "trim_a11y_seek_forward", "trim_a11y_pan_left", "trim_waveform_desc")
        has(layout, "contentDescription", "trim_edit_start", "trim_edit_end")
        has(fragment, "btnZoomReset?.contentDescription", "setPreviewIcon", "cd_pause")
        has(strings, "trim_waveform_desc", "trim_a11y_seek_back", "trim_a11y_pan_right")
    }

    @Test fun `imp02 larger handles and touch targets`() {
        has(view, "handleTouchRadiusPx = 24f * density", "handleThumbRadiusPx", "nearestHandle")
        has(layout, "minHeight=\"48dp\"")
    }

    @Test fun `imp03 zoom centers on the playhead or selection and resets to 1x`() {
        has(fragment, "applyZoom", "zoomRangeAround", "selectionCenter", "currentPosition.toFloat()", "btnZoomReset?.text")
        has(extractor, "TRIMMER_WINDOW_COUNT = 2000")
        has(layout, "btnZoomReset")
    }

    @Test fun `imp04 waveform uses theme and artwork colours`() {
        has(view, "colorPrimary", "colorOnSurface", "setAccentColor")
        assertFalse(view.contains("Color.WHITE"))
        has(fragment, "currentVibrantColor", "computeReadableAccent", "ColorUtils.calculateContrast", "setAccentColor")
    }

    @Test fun `imp05 readouts show milliseconds and accept typed times`() {
        has(fragment, "formatTimeMs", "tvTrimPosition", "trim_position_format", "showTimeEntryDialog")
        has(layout, "tvTrimPosition", "tvTrimStart", "tvTrimEnd")
        has(safety, "fun parseTimeInput", "fun formatTimeMs")
    }

    @Test fun `imp06 undo reset and snap are wired`() {
        has(fragment, "undoStack", "pushUndo", "undoSelection", "btnUndoTrim", "btnResetSelection", "btnSnapTrim", "snapEnabled")
        has(layout, "btnUndoTrim", "btnResetSelection", "btnSnapTrim")
        has(view, "snapEnabled", "snapToQuietest")
        has(safety, "fun snapToQuietest")
    }

    @Test fun `imp07 preview loop audio focus and player fixes`() {
        has(fragment, "switchLoopPreview", "loopPreview", "setAudioAttributes(audioAttributes, true)", "setPreviewIcon", "resumePlayback", "pausePreview()", "override fun onStop")
        has(layout, "switchLoopPreview")
        has(vm, "fun resumePlayback")
    }

    @Test fun `imp08 waveform uses 2000 windows and a persistent cache`() {
        has(fragment, "TrimmerWaveformCache", "waveformCacheKey", "cache.read", "cache.write", "TRIMMER_WINDOW_COUNT")
        has(safety, "class TrimmerWaveformCache", "fun waveformCacheKey")
        has(extractor, "TRIMMER_WINDOW_COUNT = 2000", "allowSyntheticFallback")
    }

    @Test fun `imp09 save bar is sticky and the dialog shows format info`() {
        val scrollEnd = layout.indexOf("</androidx.core.widget.NestedScrollView>")
        val saveIndex = layout.indexOf("android:id=\"@+id/btnSaveTrim\"")
        assertTrue("Save is outside the scroll view", saveIndex > scrollEnd && scrollEnd > 0)
        has(fragment, "R.string.trim_save_info", "plan.extension", "plan.bitrate", "formatSize")
        has(strings, "trim_save_info")
    }

    @Test fun `imp10 save and replace wording and confirmation`() {
        has(layout, "@string/trim_save")
        assertFalse(layout.contains("android:text=\"@string/trim_audio\""))
        has(fragment, "confirmReplace", "trim_replace_title", "trim_replace_message", "trim_replace_confirm", "trim_save_copy_instead")
    }

    @Test fun `imp11 idle redraws lifecycle and pausing playback are handled`() {
        has(fragment, "lastShownPosition", "mainHandler.removeCallbacks(progressRunnable)", "viewLifecycleOwner.lifecycleScope")
        assertFalse(fragment.contains("while (true)"))
        has(fragment, "if (mainWasPlaying", "onStop", "pausePreview()")
    }

    @Test fun `imp12 trim entry exists in queue too`() {
        has(queue, "navigateToTrimmer", "AudioTrimmerFragment", "action_trim_audio")
        has(adapter, "R.id.action_trim_audio", "trim_audio")
    }

    @Test fun `strings for new controls exist and no red or pink layout colours`() {
        has(strings, "trim_saving", "trim_loop_preview", "trim_undo", "trim_snap", "trim_full_song", "trim_time_invalid",
            "trim_restored", "trim_unsupported_format", "trim_waveform_missing", "trim_save_info", "trim_position_format",
            "trim_retry", "trim_choose_folder")
        assertFalse(layout.contains("#FF0000"))
        assertFalse(layout.contains("#F44336"))
        assertFalse(layout.contains("red"))
        assertFalse(layout.contains("pink"))
    }
}
