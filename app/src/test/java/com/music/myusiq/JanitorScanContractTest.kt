package com.music.myusiq

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source-level contracts for the scan hardening: dismissed matches are loaded
 * from the shared policy, file reads are bounded and interruptible, processed
 * tracks are skipped, auto-fix uses the original duration, the second artwork
 * pass never selects rows, and progress text is localized.
 */
class JanitorScanContractTest {

    private val scan = read("app/src/main/java/com/music/myusiq/domain/usecase/JanitorScanUseCase.kt")
    private val strings = read("app/src/main/res/values/strings_i18n.xml")

    @Test
    fun `scan loads dismissed keys once from the shared policy`() {
        assertTrue(scan.contains("val dismissed = JanitorTrackPolicy.loadDismissed(context)"))
        assertTrue(scan.contains("JanitorTrackPolicy.dismissalKey(song.id.toString(), it)"))
        assertTrue(scan.contains("matchDismissed = bestDismissKey.isNotBlank() && dismissed.contains(bestDismissKey)"))
        assertTrue(scan.contains("if (!added.get() && !matchDismissed && !fallbackDismissed)"))
        assertTrue(scan.contains("if (audioMismatch && fallbackDismissed)"))
    }

    @Test
    fun `local file reads are bounded and interruptible`() {
        assertTrue(scan.contains("withTimeoutOrNull(3000L)"))
        assertTrue(scan.contains("runInterruptible { readLocalTrackText(song) }"))
        assertTrue(scan.contains("if (e is CancellationException) throw e"))
    }

    @Test
    fun `processed tracks are skipped and per-track completion is race free`() {
        assertTrue(scan.contains("if (isTrackProcessed(song)) {"))
        assertTrue(scan.contains("return@withPermit"))
        assertTrue(scan.contains("val added = AtomicBoolean(false)"))
        assertTrue(scan.contains("added.set(true)"))
        assertTrue(scan.contains("if (!added.get() && !fallbackDismissed) {"))
        assertTrue(scan.contains("CancellationException"))
    }

    @Test
    fun `auto fix checks the original duration and complete match`() {
        assertTrue(scan.contains("sanitizedSong.copy(duration = song.duration)"))
        assertTrue(scan.contains("MatchSearchUseCase.canAutoFix("))
        assertTrue(scan.contains("MetadataMatchMerger.pickBest(suggestions)"))
        val matchesBlockStart = scan.indexOf("matchesFlow.collect {")
        assertTrue(matchesBlockStart >= 0)
        val surrounding = scan.substring(
            (matchesBlockStart - 120).coerceAtLeast(0),
            (matchesBlockStart + 260).coerceAtMost(scan.length),
        )
        assertTrue("CancellationException from the matches flow must propagate", surrounding.contains("catch (e: CancellationException)"))
    }

    @Test
    fun `audio-identified replacements are marked for review, never auto fixed`() {
        assertTrue(scan.contains("audioIdentified = bestMatch.audioReplacement"))
        assertTrue(scan.contains("preferOnline = bestMatch.audioReplacement"))
        assertTrue(scan.contains("MatchSearchUseCase.canAutoFix("))
        val sheet = read("app/src/main/java/com/music/myusiq/ui/components/JanitorReviewBottomSheet.kt")
        assertTrue(sheet.contains("item.audioIdentified -> context.getString(R.string.janitor_audio_identified_label)"))
        val baseStrings = read("app/src/main/res/values/strings_turn4_text.xml")
        assertTrue(baseStrings.contains("name=\"janitor_audio_identified_label\""))
        val items = read("app/src/main/java/com/music/myusiq/domain/models/JanitorUpdateItem.kt")
        assertTrue(items.contains("var audioIdentified: Boolean = false"))
        val cache = read("app/src/main/java/com/music/myusiq/utils/JanitorResultsCache.kt")
        assertTrue(cache.contains("put(\"audioIdentified\", item.audioIdentified)"))
        assertTrue(cache.contains("audioIdentified = e.optBoolean(\"audioIdentified\", false)"))
    }

    @Test
    fun `scan progress is localized`() {
        assertTrue(scan.contains("R.string.i18n_janitor_scanning_progress"))
        assertTrue(strings.contains("name=\"i18n_janitor_scanning_progress\""))
        assertTrue(strings.contains("Scanning %1\$d of %2\$d: %3\$s"))
    }

    @Test
    fun `second artwork pass recomputes the plan without selecting rows`() {
        val start = scan.indexOf("Second pass: Share album artwork")
        assertTrue("second pass is missing", start >= 0)
        val end = scan.indexOf("val finalResults = results.map", start)
        assertTrue(end > start)
        val block = scan.substring(start, end)
        assertTrue(block.contains("matchedAlbumArt[albumKey] = art"))
        assertFalse("sharing artwork must not auto-select", block.contains("isSelected = true"))

        val mapBlock = scan.substring(end, (end + 1400).coerceAtMost(scan.length))
        assertTrue(mapBlock.contains("val sharedArt = albumArtworkMap[originalKey] ?: matchedAlbumArt[matchedKey]"))
        assertTrue(mapBlock.contains("MetadataFixPlanner.planForEdit(item.song, item.proposedEdit, item.hasArtwork)"))
        assertFalse("second pass must not change selection", mapBlock.contains("isSelected = true"))
    }

    private fun read(path: String): String {
        val file = if (File(path).exists()) File(path) else File("../$path")
        return file.readText()
    }
}
