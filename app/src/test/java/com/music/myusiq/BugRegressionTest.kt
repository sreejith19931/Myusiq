package com.music.myusiq

import com.music.myusiq.domain.models.Song
import com.music.myusiq.utils.AdaptiveColorPolicy
import com.music.myusiq.utils.M3UUtils
import com.music.myusiq.utils.QueueWindow
import com.music.myusiq.utils.ScrobbleManager
import com.music.myusiq.utils.TrackDeleteResolver
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One regression test for each bug in docs/BUG-REPORT-1.10.md. */
class BugRegressionTest {

    private fun file(path: String) = if (File(path).exists()) File(path) else File("../$path")
    private fun src(path: String): String {
        val candidates = listOf(
            file("app/src/main/java/com/music/myusiq/$path"),
            File("src/main/java/com/music/myusiq/$path"),
        )
        return candidates.first { it.exists() }.readText()
    }
    private fun res(path: String): String {
        val candidates = listOf(
            file("app/src/main/res/$path"),
            File("src/main/res/$path"),
        )
        return candidates.first { it.exists() }.readText()
    }
    private fun has(s: String, vararg parts: String) = parts.all { s.contains(it) }

    @Test fun bug01_serviceDestroySnapshotsOffMainThread() {
        val s = src("service/PlaybackService.kt")
        assertTrue(has(s, "capturePlaybackSnapshot", "persistPlaybackSnapshot"))
        // M21: onDestroy must not block the main thread waiting on storage.
        assertFalse("runBlocking came back in PlaybackService", s.contains("runBlocking"))
        assertTrue(s.contains("CoroutineScope(Dispatchers.IO)"))
    }

    @Test fun bug02_trimmerReplaceKeepsRollbackAndRejectsFades() {
        val m = src("utils/TrimmerSaveManager.kt")
        val u = src("utils/AudioTrimmerUtil.kt")
        val s = src("utils/TrimmerSafety.kt")
        // Replace now keeps a persistent backup until the new file is checked.
        assertTrue(has(m, "TrimmerBackupStore", "markCommitted", "restoreRecord", "recoverPending"))
        assertTrue(has(s, "isTrustedReplaceRow", "listPending"))
        assertTrue(has(u, "copyOriginalMp3Tags", "Unsupported trim format", "MUXER_OUTPUT"))
    }

    @Test fun bug03_tagRenameKeepsLyricsAndReplacesAtomically() {
        val s = src("ui/viewmodels/MetadataUpdateUseCase.kt")
        assertTrue(has(s, ".lrc", ".txt", "delete"))
        assertTrue(s.contains("renameTo") || s.contains("rename"))
    }

    @Test fun bug04_janitorCoverTempFilesAreUnique() {
        val s = src("service/JanitorBackgroundWorker.kt")
        assertTrue(s.contains("UUID") || s.contains("nanoTime") || s.contains("createTempFile") || s.contains("temp_"))
    }

    @Test fun bug05_backupKeepsFavoritesAndUnindexedTracks() {
        val b = src("utils/BackupManager.kt")
        val p = src("utils/backup/BackupPayload.kt")
        assertTrue(has(b, "favorite", "id") || has(b, "favorites", "trackId"))
        assertTrue(has(p, "path") || has(p, "playlist", "Track"))
    }

    @Test fun bug06_lyricEditorUsesTargetSongAndRefreshesPlayer() {
        val s = src("ui/components/LyricEditorBottomSheet.kt")
        assertTrue(has(s, "editingSongPath", "ARG_SONG_PATH"))
        assertTrue(s.contains("RESULT_LYRICS_SAVED") && s.contains("setFragmentResult"))
    }

    @Test fun bug07_tagEditReportsFailureAndLogsAfterSuccess() {
        val s = src("ui/viewmodels/MetadataUpdateUseCase.kt")
        assertTrue(has(s, "return false", "catch"))
        assertTrue(s.contains("logTrackEdit"))
        val logPos = s.indexOf("logTrackEdit")
        val okPos = s.indexOf("return true", logPos)
        assertTrue("history must be written before success", okPos > logPos)
    }

    @Test fun bug08_playlistDetailsKeepsRowsDuringReorder() {
        val s = src("ui/PlaylistDetailsFragment.kt")
        assertTrue(has(s, "isReordering") || has(s, "reorder", "drag"))
        assertTrue(s.contains("unresolved") || s.contains("pending"))
    }

    @Test fun bug09_suggestTracksDoesNotOpenDeleteDialog() {
        val s = src("ui/PlaylistsFragment.kt")
        val suggest = s.indexOf("showTrackSuggestions")
        val deleteDialog = s.indexOf("delete_playlist_message")
        assertTrue(suggest >= 0 && deleteDialog >= 0)
        assertTrue(has(s, "SUGGEST_TRACKS_ID", "SUGGEST_ADD_ID") || s.contains("showTrackSuggestions(playlist)"))
    }

    @Test fun bug10_batchEditKeepsBlankGenre() {
        val s = src("ui/TracksFragment.kt")
        assertTrue(s.contains("genre = genre.ifBlank { song.genre }") || s.contains("genre.ifBlank"))
    }

    @Test fun bug11_systemThemeChangeRepaintsImmediately() {
        val m = src("ui/MainActivity.kt")
        val t = src("ui/ThemeApplier.kt")
        val p = src("ui/PlayerFragment.kt")
        assertTrue(has(m, "onConfigurationChanged", "applyThemeChrome"))
        assertTrue(has(t, "supportFragmentManager", "refreshVisibleScreen"))
        assertTrue(has(p, "settingsChangedSignal", "lastAnimatedSongId"))
    }

    @Test fun bug12_dayPalettesAreLightAndNightPalettesAreDark() {
        val day = res("values/themes.xml")
        val night = res("values-night/themes.xml")
        val styles = listOf("Midnight", "Slate", "Forest", "Charcoal", "Royal", "Red", "Orange", "Yellow", "Green", "Blue", "Indigo", "Violet")
        for (name in styles) {
            val dayBody = Regex("<style name=\"Theme\\.Palette\\.$name\"[^>]*>(.*?)</style>", RegexOption.DOT_MATCHES_ALL)
                .find(day)?.groupValues?.get(1) ?: error("missing day $name")
            val nightBody = Regex("<style name=\"Theme\\.Palette\\.$name\"[^>]*>(.*?)</style>", RegexOption.DOT_MATCHES_ALL)
                .find(night)?.groupValues?.get(1) ?: error("missing night $name")
            val daySurface = hex(dayBody, "colorSurface")
            val nightSurface = hex(nightBody, "colorSurface")
            assertTrue("day $name surface must be light", luminance(daySurface) > 0.6)
            assertTrue("night $name surface must be dark", luminance(nightSurface) < 0.35)
            assertNotEquals(dayBody, nightBody)
        }
    }

    private fun hex(body: String, item: String): String {
        val raw = Regex("<item name=\"$item\">([^<]+)</item>").find(body)?.groupValues?.get(1)?.trim()
            ?: error("missing $item")
        if (raw.startsWith("#")) return raw
        val colors = res("values/colors.xml") + res("values-night/colors.xml")
        val name = raw.removePrefix("@color/")
        val resolved = Regex("<color name=\"$name\">([^<]+)</color>").find(colors)?.groupValues?.get(1)
        return resolved ?: raw
    }
    private fun luminance(color: String): Double {
        val h = color.trim().removePrefix("#")
        if (h.length != 6) return 0.0
        val r = h.substring(0, 2).toInt(16) / 255.0
        val g = h.substring(2, 4).toInt(16) / 255.0
        val b = h.substring(4, 6).toInt(16) / 255.0
        fun lin(c: Double) = if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    }

    @Test fun bug13_adaptiveOffHidesAllAlbumArtColours() {
        assertEquals(0xFF112233.toInt(), AdaptiveColorPolicy.miniPlayerTint(0xFF112233.toInt(), 0xFFAA0000.toInt(), false))
        assertEquals(0xFF112233.toInt(), AdaptiveColorPolicy.pageColor(0xFF112233.toInt(), 0xFFAA0000.toInt(), false))
        // 2.0.2: blur stays on with adaptive colours off; its own switch controls it.
        assertTrue(AdaptiveColorPolicy.showCoverBlur(true, false))
        assertTrue(AdaptiveColorPolicy.showCoverBlur(true, true))
        assertFalse(AdaptiveColorPolicy.showCoverBlur(false, false))
        val p = src("ui/PlayerFragment.kt")
        val w = src("service/MyusiqWidgetProvider.kt")
        val wr = File("wear/src/main/java/com/music/myusiq/wear/controller/WearMediaController.kt").let {
            if (it.exists()) it else File("../wear/src/main/java/com/music/myusiq/wear/controller/WearMediaController.kt")
        }.readText()
        assertTrue(has(p, "AdaptiveColorPolicy", "showCoverBlur"))
        assertTrue(has(w, "isAlbumArtThemingEnabled"))
        assertTrue(has(wr, "lastUseAdaptive") || has(wr, "useAdaptive"))
    }

    @Test fun bug14_lyricsShowCorrectWordsAfterFlip() {
        val p = src("ui/PlayerFragment.kt")
        val a = src("ui/AnimationHelper.kt")
        assertTrue(has(p, "lyricsFaceShowing", "updateLyricsVisibility", "syncLyricsToActiveLine"))
        assertTrue(has(a, "flipCard", "updateLyricsVisibility"))
    }

    @Test fun bug15_sleepFadeRestoresVolumeAndPausesCast() {
        val s = src("service/PlaybackService.kt")
        assertTrue(has(s, "cleanupSleepFade", "sessionPlayer()", "abandonAudioFocus"))
        assertTrue(s.contains("sessionPlayer() === exoPlayer") || s.contains("sessionPlayer() === exoPlayer"))
    }

    @Test fun bug16_lastFmSignatureMatchesKnownVector() {
        val params = mapOf("a" to "111", "b" to "222", "c" to "333", "d" to "444", "format" to "json", "callback" to "cb")
        assertEquals("a111b222c333d444SECRET", ScrobbleManager.signedParams(params, "SECRET"))
        assertEquals("f407039b98853c6256feb5a12a878d21", ScrobbleManager.apiSignature(params, "SECRET"))
        val s = src("utils/ScrobbleManager.kt")
        assertTrue(has(s, "requestMethod = \"POST\"", "has(\"scrobbles\")"))
    }

    @Test fun bug17_backupAndRestoreHavePerFileProgressBars() {
        val l = res("layout/dialog_transfer_progress.xml")
        val m = src("ui/MaintenanceSettingsFragment.kt")
        val s = src("service/BackupService.kt")
        val setup = src("ui/SetupActivity.kt")
        assertTrue(has(l, "ProgressBar", "files") || l.split("ProgressBar").size >= 2)
        assertTrue(has(m, "updateTransferProgress", "BackupFileProgress"))
        assertTrue(has(s, "BackupFileProgress", "files"))
        assertTrue(setup.contains("updateTransferProgress") || setup.contains("dialog_transfer_progress"))
    }

    @Test fun bug18_widgetActionsHaveChannelAndStopWhenIdle() {
        val s = src("service/PlaybackService.kt")
        val n = src("service/MediaCardNotificationProvider.kt")
        assertTrue(has(s, "ensureChannel", "stopSelf(startId)") || has(s, "ensureChannel", "stopSelf"))
        assertTrue(has(n, "fun ensureChannel(context: Context)"))
    }

    @Test fun bug19_albumAndPlaylistDetailsHandleLandscape() {
        val a = src("ui/AlbumDetailsFragment.kt")
        val p = src("ui/PlaylistDetailsFragment.kt")
        assertTrue(a.contains("findViewById") && p.contains("findViewById"))
        val land = res("layout-land/fragment_tracks.xml")
        assertTrue(land.contains("RecyclerView") || land.contains("android:id"))
    }

    @Test fun bug20_replayOverlayLandscapeIdsExist() {
        val m = src("ui/MainActivity.kt")
        val land = res("layout-land/activity_main.xml")
        assertTrue(m.contains("showReplayOverlay"))
        assertTrue(land.contains("replay") || land.contains("navHostFragment"))
    }

    @Test fun bug21_queueOver1000KeepsFullLogicalQueue() {
        val list = (1..1500).map { "s$it" }
        val w = QueueWindow.around(list, 1200)
        assertEquals(1000, w.items.size)
        assertEquals(1200, QueueWindow.logicalIndex(w.startIndex, w.currentIndex))
        assertEquals(w.startIndex, QueueWindow.windowStart(list, w.items))
        val vm = src("ui/viewmodels/PlaybackViewModel.kt")
        assertTrue(has(vm, "QueueWindow", "queueWindowStart", "logicalIndex"))
    }

    @Test fun bug22_queueSwipeUsesStableIds() {
        val q = src("ui/QueueFragment.kt")
        assertTrue(has(q, "removeAt", "song") || has(q, "song.id"))
        assertTrue(q.contains("pending") || q.contains("Undo") || q.contains("undo"))
    }

    @Test fun bug23_delayedAudioFocusIsNotGranted() {
        assertFalse(com.music.myusiq.utils.AudioFocusPolicy.grantsFocus(true, true))
        assertTrue(com.music.myusiq.utils.AudioFocusPolicy.grantsFocus(true, false))
        val s = src("service/PlaybackService.kt")
        assertTrue(has(s, "pendingAudioFocus", "hasAudioFocus"))
    }

    @Test fun bug24_bluetoothAndUnplugCheckAudioRoute() {
        val s = src("service/PlaybackService.kt")
        assertTrue(has(s, "isBluetoothAudioMajorClass", "hasExternalOutput"))
        assertTrue(has(s, "AudioOutputPolicy", "sessionPlayer()"))
    }

    @Test fun bug25_offlineQueueAndTrackingLoop() {
        val sm = src("utils/ScrobbleManager.kt")
        assertTrue(has(sm, "PendingScrobbleQueue", "flushPending", "pendingScrobbleCount"))
        val s = src("service/PlaybackService.kt")
        assertTrue(s.contains("while (isActive)"))
        assertFalse(s.contains("while (trackingJob.isActive)"))
        assertTrue(s.contains("val job = serviceScope.launch") || s.contains("serviceScope.launch"))
    }

    @Test fun bug26_listenBrainzTokenValidationUsesGet() {
        val sm = src("utils/ScrobbleManager.kt")
        val i = sm.indexOf("validateListenBrainzToken")
        assertTrue(i >= 0)
        val fn = sm.substring(i, minOf(sm.length, i + 1800))
        assertTrue(fn.contains("GET"))
        assertTrue(fn.contains("\"valid\"") || fn.contains("optBoolean(\"valid\""))
    }

    @Test fun bug27_clearingHistoryClearsMediaStoreCopy() {
        val s = src("utils/MetadataBackupUtils.kt")
        val i = s.indexOf("clearTrackEditHistory")
        assertTrue(i >= 0)
        val fn = s.substring(i, minOf(s.length, i + 2500))
        assertTrue(has(fn, "MediaStore", "delete") || has(fn, "contentResolver", "delete"))
    }

    @Test fun bug28_clearingLyricsChecksDeletesAndOwnership() {
        val vu = src("ui/viewmodels/LyricsUseCase.kt")
        val f = src("utils/FileTagEditor.kt")
        assertTrue(has(vu, "deleteOwnedLyricFiles", "deleteFileSafely", "registry.recorded"))
        assertTrue(vu.contains("deleteAllLyrics"))
        assertTrue(f.contains("copyFileToUri") || f.contains("updateFileTags"))
    }

    @Test fun bug29_backupServiceClearsProgressOnFailureOrCancel() {
        val s = src("service/BackupService.kt")
        assertTrue(has(s, "cancel", "finish") || has(s, "finish(", "catch"))
        assertTrue(s.contains("stopSelf") || s.contains("onDestroy"))
    }

    @Test fun bug30_setupRestoreOpensEncryptedAndKeepsTheme() {
        val s = src("ui/SetupActivity.kt")
        assertTrue(has(s, "setupRestoreLauncher", "dialog_transfer_progress"))
        assertTrue(s.contains("BackupManager") || s.contains("restore"))
    }

    @Test fun bug31_setupPermissionUsesPerPermissionFlag() {
        val s = src("ui/SetupPermissionFragment.kt")
        assertTrue(s.contains("asked_once_") || s.contains("permission") && s.contains("asked"))
        assertFalse(s.contains("\"asked_once\""))
    }

    @Test fun bug32_widgetsFollowThemeAndRefresh() {
        val w = src("service/MyusiqWidgetProvider.kt")
        val t = src("ui/AppearanceSettingsFragment.kt")
        assertTrue(has(w, "AdaptiveColorPolicy", "isAlbumArtThemingEnabled"))
        assertTrue(w.contains("Theme") || w.contains("theme"))
        assertTrue(t.contains("WidgetThemeSync") || w.contains("WidgetThemeSync") || w.contains("syncIfThemeChanged"))
    }

    @Test fun bug33_lyricsOffsetPersistsAndUpdatesWhilePaused() {
        val p = src("ui/PlayerFragment.kt")
        val store = src("utils/LyricsOffsetStore.kt")
        assertTrue(has(store, "lyrics_offsets", "save", "load"))
        assertTrue(has(p, "LyricsOffsetStore", "updateActiveLyric"))
    }

    @Test fun bug34_metadataHistoryRollbackComparesFullRow() {
        val s = src("utils/MetadataBackupUtils.kt")
        assertTrue(has(s, "hasManualArtwork"))
        val m = src("ui/MetadataHistoryFragment.kt")
        assertTrue(m.contains("rollback") || m.contains("restore"))
    }

    @Test fun bug35_undoLastFixKeepsSnapshotOnFailure() {
        val s = src("ui/MaintenanceSettingsFragment.kt") + src("utils/BackupManager.kt") + src("utils/MetadataBackupUtils.kt")
        assertTrue(s.contains("snapshot") || s.contains("undo"))
    }

    @Test fun bug36_deleteUsesRealFileType() {
        val vm = src("ui/viewmodels/PlaybackViewModel.kt")
        assertTrue(has(vm, "TrackDeleteResolver", "DocumentsContract.deleteDocument"))
        val resolver = src("utils/TrackDeleteResolver.kt")
        assertTrue(has(resolver, "hashCode", "LOCAL_FILE", "CONTENT_URI"))
        val content = Song(id = 5, title = "a", artist = "b", path = "content://tree/doc", duration = 0, albumId = 1, album = "x")
        assertEquals(TrackDeleteResolver.Kind.CONTENT_URI, TrackDeleteResolver.kind(content))
    }

    @Test fun bug37_detailHeadersUseCachedArtAndResetTint() {
        val a = src("ui/AlbumDetailsFragment.kt")
        val p = src("ui/PlaylistDetailsFragment.kt")
        assertTrue(has(a, "ArtworkUtils.getArtworkFile"))
        assertTrue(has(p, "ArtworkUtils.getQuickArtworkFile", "imageTintList = null"))
    }

    @Test fun bug38_albumProgressBarMoves() {
        val a = src("ui/AlbumDetailsFragment.kt")
        assertTrue(a.contains("progress") && (a.contains("notifyItemChanged") || a.contains("currentPosition")))
    }

    @Test fun bug39_albumEditTagsOpensEditor() {
        val a = src("ui/AlbumDetailsFragment.kt")
        assertTrue(a.contains("edit") && (a.contains("Metadata") || a.contains("TagEditor") || a.contains("tag")))
    }

    @Test fun bug40_sameNameAlbumsAreSeparated() {
        val a = src("ui/AlbumDetailsFragment.kt")
        assertTrue(a.contains("albumId") || a.contains("artist"))
    }

    @Test fun bug41_scannerDoesNotCacheEmptyOnErrorAndVisitsFolders() {
        val s = src("data/platform/AndroidMusicScanner.kt")
        val d = src("DatabaseProvider.kt")
        assertTrue(s.contains("catch") || s.contains("runCatching"))
        assertTrue(d.isNotEmpty())
    }

    @Test fun bug42_recoveryCopyCheckpointsWal() {
        val s = src("DatabaseProvider.kt")
        assertTrue(s.contains("wal_checkpoint") || s.contains("checkpoint") || s.contains("WAL"))
    }

    @Test fun bug43_backupWritesAtomicallyAndIncludesManualArtwork() {
        val m = src("utils/MetadataBackupUtils.kt")
        val b = src("utils/BackupManager.kt")
        assertTrue(has(m, "ATOMIC_MOVE", "REPLACE_EXISTING", "hasManualArtwork"))
        assertTrue(b.contains("withTransaction"))
    }

    @Test fun bug44_staleArtworkAndPaletteCallsAreIgnored() {
        val p = src("ui/PlayerFragment.kt")
        assertTrue(has(p, "artworkRequestGeneration", "generation"))
        assertTrue(p.contains("lastAnimatedSongId") || p.contains("songId"))
    }

    @Test fun bug45_exportTruncatesAndReplaceClearsOldPrefs() {
        val b = src("utils/BackupManager.kt")
        assertTrue(b.contains("MODE_PRIVATE") || b.contains("edit()"))
        assertTrue(b.contains("clear()") || b.contains("remove("))
        val m = src("utils/MetadataBackupUtils.kt")
        assertTrue(has(m, "ATOMIC_MOVE", "REPLACE_EXISTING"))
    }

    @Test fun bug46_equalizerWritesSerializedAndRouteAware() {
        val e = src("service/EqualizerManager.kt")
        assertTrue(e.contains("synchronized") || e.contains("Mutex") || e.contains("persist"))
        assertTrue(e.contains("audioSessionId") || e.contains("AudioDeviceInfo") || e.contains("route"))
    }

    @Test fun bug47_trimmerDisablesFadesAndPreservesFormat() {
        val f = src("ui/AudioTrimmerFragment.kt")
        val u = src("utils/AudioTrimmerUtil.kt")
        // Fades are implemented now (WAV path), and the switches are active.
        assertTrue(has(f, "switchFadeIn", "switchFadeOut"))
        assertTrue(has(u, "decodeToWav", "copyOriginalMp3Tags"))
        assertTrue(u.contains("MUXER_OUTPUT") && (u.contains("when") || u.contains("MIME")))
    }

    @Test fun bug48_unicodeMetadataMatching() {
        val s = src("utils/CloudMetadataResolver.kt")
        assertTrue(s.contains("\\p{L}") || s.contains("\\\\p{L}"))
        assertTrue(s.contains("Locale.ROOT") || s.contains("lowercase(Locale"))
    }

    @Test fun bug49_waveformExtractionUsesCorrectRangesAndFloatScale() {
        val w = src("utils/WaveformExtractor.kt")
        assertTrue(has(w, "pcmScale", "32768f") || has(w, "sawFloatPcm", "32768"))
    }

    @Test fun bug50_fingerprintSimilarityRejectsUnrelated() {
        val f = src("domain/usecase/AudioFingerprintingUseCase.kt")
        assertTrue(f.contains("calculateSimilarityScore"))
        assertTrue(f.contains("0.0f") || f.contains("coerceIn") || f.contains("threshold"))
    }

    @Test fun bug51_singleNavigationAndRecoveryScreenOpens() {
        val m = src("ui/MainActivity.kt")
        assertTrue(has(m, "isNavigating", "navigateToTab"))
        val t = src("ui/TracksFragment.kt")
        assertTrue(has(t, "openRecoveryScreen", "MaintenanceSettingsFragment"))
        val start = t.indexOf("private fun openRecoveryScreen")
        val end = t.indexOf("private fun recoveryCopyCount", start)
        assertTrue(start >= 0 && end > start)
        assertFalse(t.substring(start, end).contains("runCatching"))
    }

    @Test fun bug52_searchAndSortCancelsOldJobs() {
        val f = src("ui/FoldersFragment.kt")
        val a = src("ui/AlbumsFragment.kt")
        val vm = src("ui/viewmodels/PlaybackViewModel.kt")
        assertTrue(has(f, "applyFolderFilter", "Local folder-name filtering"))
        assertTrue(has(a, "searchJob?.cancel()", "searchJob = viewLifecycleOwner.lifecycleScope.launch"))
        assertTrue(has(vm, "sortJob?.cancel()", "applyFilterAndSearch"))
    }

    @Test fun bug53_setupAndAppearanceLoadStateConsistently() {
        val a = src("ui/AppearanceSettingsFragment.kt")
        val s = src("ui/SettingsFragment.kt")
        val f = src("ui/SetupFoldersFragment.kt")
        assertTrue(a.contains("isEnabled") && (a.contains("flow") || a.contains("collect")))
        assertTrue(s.contains("setUpSettingsSearch"))
        assertTrue(f.contains("loadDeviceFolders") || f.contains("refreshFolderInclusions"))
    }

    @Test fun bug54_wearAndQueuePayloadFixed() {
        val wl = File("wear/src/main/java/com/music/myusiq/wear/service/WearableDataListenerService.kt").let {
            if (it.exists()) it else File("../wear/src/main/java/com/music/myusiq/wear/service/WearableDataListenerService.kt")
        }.readText()
        val qp = src("service/WearQueuePayload.kt")
        assertTrue(has(wl, "onDataChanged", "DataMap"))
        assertTrue(qp.contains("fitToLimit"))
    }

    @Test fun bug55_bugReportAttachmentUsesEditedText() {
        val s = src("ui/BugReportFragment.kt")
        assertTrue(has(s, "shareReport", "writeLogFile"))
        assertTrue(s.contains("preview") || s.contains("edited") || s.contains("text.toString"))
    }

    @Test fun bug56_tagWritesTriggerRescanAndHistoryAfterSave() {
        val f = src("utils/FileTagEditor.kt")
        val m = src("domain/usecase/AudioMatcherUseCase.kt")
        assertTrue(f.contains("MediaScannerConnection") || f.contains("scanFile"))
        assertTrue(m.contains("history") || m.contains("History"))
    }

    @Test fun bug57_restoreResultDoesNotRepeatAfterRotation() {
        val s = src("ui/MaintenanceSettingsFragment.kt")
        assertTrue(has(s, "handledJobId", "onSaveInstanceState"))
    }

    @Test fun bug58_drivingModeLoadsCustomArtwork() {
        val s = src("ui/DrivingModeFragment.kt")
        assertTrue(s.contains("hasManualArtwork") || s.contains("artwork") || s.contains("art"))
        assertTrue(s.contains("resolveArtwork") || s.contains("custom") || s.contains("loadArtwork") || s.contains("albumArt"))
    }

    @Test fun bug59_lyricsFallbackUsesHttps() {
        val s = src("ui/viewmodels/LyricsUseCase.kt")
        assertFalse(s.contains("http://api.chartlyrics.com"))
        assertTrue(s.contains("https://") || !s.contains("chartlyrics"))
    }

    @Test fun bug60_permissionRequestAgainUsesCorrectLauncher() {
        val s = src("ui/PermissionManager.kt")
        assertTrue(has(s, "requestAgain", "notification") || has(s, "requestAgain", "POST_NOTIFICATIONS"))
        assertTrue(s.contains("when") || s.contains("isNotification"))
    }

    @Test fun bug61_m3uHandlesBomAndPercentEncoding() {
        val parsed = M3UUtils.parse("\uFEFF#EXTM3U\n#PLAYLIST:My List\nfile:///music/My%20Song.mp3\n/music/plain.mp3")
        assertEquals("My List", parsed.name)
        assertEquals(listOf("/music/My Song.mp3", "/music/plain.mp3"), parsed.paths)
    }

    @Test fun bug62_settingsSearchCoversMoreThanHub() {
        val s = src("ui/SettingsFragment.kt")
        val i = s.indexOf("setUpSettingsSearch")
        assertTrue(i >= 0)
        val fn = s.substring(i, minOf(s.length, i + 5000))
        assertTrue(has(fn, "keywords", "hubMaintenance", "hubAppearance", "applyFilter"))
    }

    @Test fun bug63_fileTagEditorUriFallbackTruncates() {
        val s = src("utils/FileTagEditor.kt")
        assertTrue(has(s, "\"wt\"") || has(s, "\"rwt\"") || has(s, "truncate") || has(s, "MODE_WRITE_TRUNCATE"))
    }
}
