package com.music.myusiq

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source-level contracts for the Janitor apply/cancel pipeline hardening:
 * truthful success/failure callbacks, cooperative cancel with guaranteed
 * reporting, permission-gated snapshots, revert consent flow, awaited
 * MediaStore scans, writable-row filtering, the review sheet's apply/cancel
 * racing fixes, dismissal, online-search guards and the fragment's safety
 * guards.
 */
class JanitorPipelineContractTest {

    private val useCase = read("app/src/main/java/com/music/myusiq/ui/viewmodels/MetadataUpdateUseCase.kt")
    private val viewModel = read("app/src/main/java/com/music/myusiq/ui/viewmodels/PlaybackViewModel.kt")
    private val sheet = read("app/src/main/java/com/music/myusiq/ui/components/JanitorReviewBottomSheet.kt")
    private val fragment = read("app/src/main/java/com/music/myusiq/ui/LibraryJanitorFragment.kt")
    private val layout = read("app/src/main/res/layout/item_janitor_update_review.xml")
    private val worker = read("app/src/main/java/com/music/myusiq/service/JanitorBackgroundWorker.kt")
    private val autoImprove = read("app/src/main/java/com/music/myusiq/service/JanitorAutoImprove.kt")

    @Test
    fun `update callback reports success and failures do not touch the library`() {
        assertTrue(
            useCase.contains(
                "fun onUpdateFinished(data: PendingTrackEdit, refreshLibrary: Boolean, success: Boolean)"
            )
        )
        assertTrue("failed tag write reports failure", useCase.contains("listener.onUpdateFinished(data, refreshLibrary, false)"))
        assertTrue("successful write reports success", useCase.contains("listener.onUpdateFinished(data.copy(path = newFilePath), refreshLibrary, true)"))
        assertTrue(
            viewModel.contains(
                "override fun onUpdateFinished(data: PendingTrackEdit, refreshLibrary: Boolean, success: Boolean)"
            )
        )
        assertTrue(viewModel.contains("finishFailedMetadataUpdate(refreshLibrary)"))
        assertTrue(viewModel.contains("JanitorProcessedCache.fingerprintOfFile("))
        assertTrue(viewModel.contains("_bulkFixedEdits.value = _bulkFixedEdits.value + (data.songId to data)"))
    }

    @Test
    fun `bulk cancel is cooperative and always reports on main`() {
        assertTrue(Regex("@Volatile\\s+private var isBulkCancelled = false").containsMatchIn(useCase))
        assertTrue(useCase.contains("isBulkCancelled = true"))
        assertTrue(useCase.contains("isStopped = { isBulkCancelled }"))
        assertTrue(useCase.contains("withContext(Dispatchers.Main + NonCancellable)"))
        assertTrue(useCase.contains("listener.onBulkReport(report)"))
        assertTrue(useCase.contains("listener.onBulkFinished()"))
        assertTrue(useCase.contains("stopped = isBulkCancelled"))
    }

    @Test
    fun `snapshots are only saved after permission or when no prompt is needed`() {
        assertTrue("empty bulk write skips prompt and snapshots", useCase.contains("if (changedJobs.isEmpty())"))
        assertTrue(
            "permission checks cancellation first",
            Regex("if \\(isBulkCancelled\\) \\{\\s+runFixJobs\\(runner, jobs, listener\\)").containsMatchIn(useCase),
        )
        assertTrue("write request only asks for changed rows", useCase.contains("val uris = changedJobs.map { (edit, _) ->"))
        assertTrue(useCase.contains("MediaStore.createWriteRequest(context.contentResolver, uris)"))
        assertTrue(useCase.contains("if (!isBulkCancelled && changedJobs.isNotEmpty())"))
        assertTrue(
            "R+ revert asks for write consent before restoring",
            useCase.contains("listener.onPendingRevertWriteIntent("),
        )
        assertTrue(useCase.contains("fun executePendingRevert("))
        assertTrue(viewModel.contains("pendingRevertSnapshots = snapshots"))
        assertTrue(viewModel.contains("metadataUpdateUseCase.executePendingRevert("))
    }

    @Test
    fun `declined write request clears pending state and reports a result`() {
        assertTrue(viewModel.contains("fun clearPendingWriteIntent()"))
        assertTrue(viewModel.contains("_pendingWriteIntent.value = null"))
        assertTrue(viewModel.contains("FixReport(skipped = bulkPendingCount)"))
        assertTrue(viewModel.contains("_bulkFixReport.value = com.music.myusiq.domain.usecase.FixReport()"))
        val start = viewModel.indexOf("fun clearPendingWriteIntent()")
        val end = viewModel.indexOf("fun clearPlaybackHistory()", start)
        assertTrue("clearPendingWriteIntent block is missing", start >= 0 && end > start)
        assertFalse(
            "declining a write must keep snapshots from an earlier successful fix",
            viewModel.substring(start, end).contains("clearPreEditSnapshots"),
        )
    }

    @Test
    fun `media scan waits for its callback before finishing`() {
        assertTrue(useCase.contains("withTimeoutOrNull(2000L)"))
        assertTrue(useCase.contains("suspendCancellableCoroutine<Unit>"))
        assertTrue(useCase.contains("MediaScannerConnection.scanFile(context, scanPaths, null)"))
    }

    @Test
    fun `legacy repair paths go through the gated audio matcher`() {
        assertTrue(useCase.contains("AudioMatcherUseCase"))
        assertTrue(useCase.contains("matcher.matchAndHealSong(song, currentPlayingId)"))
        assertTrue(autoImprove.contains("if (!isEnabled(context)) return"))
        assertTrue(worker.contains("if (!JanitorAutoImprove.isEnabled(context))"))
        val matcher = read("app/src/main/java/com/music/myusiq/domain/usecase/AudioMatcherUseCase.kt")
        assertTrue(matcher.contains("if (!OfflineGate.networkAllowed()) return false"))
        assertTrue(matcher.contains("if (currentlyPlayingSongId == song.id) return false"))
        assertTrue(matcher.contains("fingerprintOfFile("))
    }

    @Test
    fun `apply cancel stops work, clears state and closes the sheet`() {
        val start = sheet.indexOf("var isCancelledByUser = false")
        assertTrue("apply flow is missing", start >= 0)
        val listenerStart = sheet.indexOf("btnCancel.setOnClickListener {", start)
        val listenerEnd = sheet.indexOf("\n            }", listenerStart)
        assertTrue("apply cancel listener is missing", listenerStart >= 0 && listenerEnd > listenerStart)
        val block = sheet.substring(listenerStart, listenerEnd)
        assertTrue(block.contains("viewModel.cancelBulkUpdate()"))
        assertTrue(block.contains("viewModel.clearPendingWriteIntent()"))
        assertTrue(block.contains("R.string.i18n_janitor_stopped_partial"))
        assertTrue(block.contains("viewModel.clearJanitorScanState()"))
        assertTrue(block.contains("dismiss()"))
    }

    @Test
    fun `sheet waits for report and timeout does not mark rows reviewed`() {
        assertTrue(sheet.contains("withTimeoutOrNull(15.minutes)"))
        assertTrue(sheet.contains("val report = viewModel.bulkFixReport.value"))
        assertTrue(sheet.contains("val idle = !viewModel.isBulkUpdating.value && viewModel.pendingWriteIntent.value == null"))
        assertTrue(sheet.contains("if (report != null && idle) return@withTimeoutOrNull true"))

        val timeoutStart = sheet.indexOf("if (finished != true) {")
        assertTrue("timeout branch is missing", timeoutStart >= 0)
        val timeoutEnd = sheet.indexOf("return@launch", timeoutStart)
        assertTrue(timeoutEnd > timeoutStart)
        val timeoutBlock = sheet.substring(timeoutStart, timeoutEnd)
        assertFalse("timeout must not hide rows", timeoutBlock.contains("markAllReviewed"))
        assertTrue(timeoutBlock.contains("viewModel.cancelBulkUpdate()"))
        assertTrue(timeoutBlock.contains("viewModel.clearPendingWriteIntent()"))
        assertTrue(timeoutBlock.contains("R.string.i18n_janitor_stopped_partial"))
        assertTrue(timeoutBlock.contains("R.string.done"))

        val markIndex = sheet.indexOf("markAllReviewed()", timeoutStart)
        assertTrue("normal completion still marks rows reviewed", markIndex > timeoutEnd)
    }

    @Test
    fun `review sheet can dismiss a row and remembers the match`() {
        assertTrue(layout.contains("@+id/btnDismissTrack"))
        assertTrue(sheet.contains("btnDismissTrack"))
        assertTrue(sheet.contains("onItemDismissed = { dismissed ->"))
        assertTrue(sheet.contains("JanitorResultsCache.recordDismissed("))
        assertTrue(sheet.contains("candidateItems = candidateItems.filterNot { it.songId == dismissed.songId }"))
        assertTrue(sheet.contains("R.string.janitor_sheet_no_updates_title"))
    }

    @Test
    fun `online and manual search are offline gated and generation guarded`() {
        assertTrue(sheet.contains("val generation = ++onlineSearchGeneration"))
        assertTrue(sheet.contains("onlineSearchJob?.cancel()"))
        assertTrue(sheet.contains("if (generation != onlineSearchGeneration) return@withContext"))
        assertTrue(sheet.contains("if (top.foundTitle.isNullOrBlank())"))
        assertTrue(sheet.contains("MatchSearchUseCase.durationMatches("))
        assertTrue(sheet.contains("item.isSelected = true"))
        assertTrue(sheet.contains("manualSearchJob?.cancel()"))
        assertTrue(sheet.contains("R.string.field_title"))
        assertTrue(sheet.contains("R.string.field_genre"))
    }

    @Test
    fun `fragment guards background work and uses safe duplicate handling`() {
        assertTrue(fragment.contains("if (!OfflineGate.networkAllowed() ||"))
        assertTrue(fragment.contains("JanitorAutoImprove.isEnabled(ctx)"))
        assertTrue(fragment.contains("if (autoFixJob?.isActive == true) return"))
        assertFalse("stale candidate cache must be gone", fragment.contains("allFixCandidates"))
        assertTrue(fragment.contains("findFragmentByTag(JanitorReviewBottomSheet.TAG) != null"))
        assertTrue(fragment.contains("Formatter.formatFileSize("))
        assertTrue(fragment.contains("}.distinct()"))
        assertTrue(fragment.contains("if (!deleted && Build.VERSION.SDK_INT < Build.VERSION_CODES.R)"))
        assertTrue(fragment.contains("JanitorTrackPolicy.isMessyOrUnknownTrack(song)"))
        assertTrue(fragment.contains("file.length().takeIf { it > 0L } ?: song.size"))
    }

    @Test
    fun `card and rescan agree with the processed cache`() {
        assertTrue(fragment.contains("!com.music.myusiq.utils.JanitorProcessedCache.isProcessed(appContext, song)"))
        assertTrue(fragment.contains("return@filter false"))
        assertTrue(fragment.contains("com.music.myusiq.utils.JanitorProcessedCache.clear(appContext)"))
        val rescanStart = fragment.indexOf("private fun startRescanAllTracks()")
        val rescanEnd = fragment.indexOf("private fun startAcousticAutoId()", rescanStart)
        val rescan = fragment.substring(rescanStart, rescanEnd)
        assertTrue(
            "full rescan must clear the processed cache before opening the review",
            rescan.indexOf("JanitorProcessedCache.clear(appContext)") <
                rescan.indexOf("showUnifiedJanitorDialog(allSongs)"),
        )
        assertTrue(sheet.contains("parentFragmentManager.setFragmentResult(RESULT_REFRESH"))
        assertTrue(fragment.contains("JanitorReviewBottomSheet.RESULT_REFRESH"))
        assertTrue(fragment.contains("{ _, _ -> performScan() }"))
    }

    @Test
    fun `ringtone path uses the shared format helper`() {
        assertTrue(useCase.contains("RingtoneFormat.normalizeExtension("))
        assertTrue(useCase.contains("RingtoneFormat.mimeType("))
        assertTrue(useCase.contains("RingtoneFormat.displayName("))
    }

    private fun read(path: String): String {
        val file = if (File(path).exists()) File(path) else File("../$path")
        return file.readText()
    }
}
