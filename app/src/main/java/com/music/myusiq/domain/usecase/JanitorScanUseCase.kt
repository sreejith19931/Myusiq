package com.music.myusiq.domain.usecase

import android.content.Context
import android.net.Uri
import com.music.myusiq.R
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.JanitorUpdateItem
import com.music.myusiq.domain.models.JanitorItemType
import com.music.myusiq.domain.models.PendingTrackEdit // CORRECT IMPORT
import com.music.myusiq.domain.models.SuggestedMetadataItem
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.CloudMetadataResolver
import com.music.myusiq.utils.YouTubeTitleCleaner
import com.music.myusiq.utils.ArtworkUtils
import com.music.myusiq.domain.usecase.MetadataSanitizerUseCase
import com.music.myusiq.domain.usecase.AudioFingerprintingUseCase
import com.music.myusiq.domain.usecase.MatchSearchUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.music.myusiq.utils.GenreNormalizer
import com.music.myusiq.utils.YearParser
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.Collections

sealed class ScanState {
    data class Progress(
        val percentage: Int,
        val message: String,
        val folder: String = "",
        val done: Int = 0,
        val total: Int = 0,
    ) : ScanState()
    data class ScanCompleted(val results: List<JanitorUpdateItem>) : ScanState()
}

/** What a track carries on its own, before any online lookup. */
private data class LocalTrackText(
    val year: String?,
    val genre: String?,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
)

/**
 * Reads the track's own year and genre. Tags come first, then the name of the
 * file, then the album folder it sits in. Nothing here touches the network, and
 * a missing or placeholder value comes back as null.
 */
private fun readLocalTrackText(song: Song): LocalTrackText {
    val file = File(song.path)
    var tagYear: String? = null
    var tagGenre: String? = null
    var tagTitle: String? = null
    var tagArtist: String? = null
    var tagAlbum: String? = null
    if (file.exists()) {
        try {
            val tag = AudioFileIO.read(file).tag
            if (tag != null) {
                tagYear = readYearFromTag(tag)
                tagGenre = runCatching { tag.getFirst(FieldKey.GENRE) }.getOrNull()
                tagTitle = runCatching { tag.getFirst(FieldKey.TITLE) }.getOrNull()
                tagArtist = runCatching { tag.getFirst(FieldKey.ARTIST) }.getOrNull()
                tagAlbum = runCatching { tag.getFirst(FieldKey.ALBUM) }.getOrNull()
            }
        } catch (_: Exception) {
            // A broken or unsupported file must not stop the scan.
        }
    }

    val year = YearParser.parse(tagYear)
        ?: YearParser.parse(song.year)
        ?: YearParser.parse(file.name)
        ?: YearParser.parse(file.parentFile?.name)
        ?: YearParser.parse(file.parentFile?.parentFile?.name)
    val genre = GenreNormalizer.normalize(tagGenre) ?: GenreNormalizer.normalize(song.genre)
    return LocalTrackText(year?.toString(), genre, tagTitle, tagArtist, tagAlbum)
}

/**
 * YEAR first (ID3 TYER/TDRC, Vorbis DATE, MP4 year), then the original year,
 * then the raw date frames some writers use instead of YEAR.
 */
private fun readYearFromTag(tag: Tag): String? {
    val dateIds = listOf("TDRC", "TYER", "TDAT", "DATE", "TOY", "TDOR", "ORIGINALDATE")
    val keys = listOf(FieldKey.YEAR, FieldKey.ORIGINAL_YEAR)
    for (key in keys) {
        val value = runCatching { tag.getFirst(key) }.getOrNull()
        if (!value.isNullOrBlank() && YearParser.parse(value) != null) return value
    }
    for (id in dateIds) {
        val value = runCatching { tag.getFirst(id) }.getOrNull()
        if (!value.isNullOrBlank() && YearParser.parse(value) != null) return value
    }
    return null
}

class JanitorScanUseCase(
    private val downloadImage: suspend (Context, String) -> Uri?,
    private val metadataSanitizerUseCase: MetadataSanitizerUseCase,
    private val fingerprintingUseCase: AudioFingerprintingUseCase,
    private val matchSearchUseCase: MatchSearchUseCase,
    private val waveformProvider: suspend () -> Map<String, String> = { emptyMap() },
    private val isTrackProcessed: (Song) -> Boolean = { false },
) {
    fun scanTracks(tracks: List<Song>, context: Context): Flow<ScanState> = channelFlow {
        val totalTracks = tracks.size
        val results = Collections.synchronizedList(mutableListOf<JanitorUpdateItem>())
        val albumArtworkMap = Collections.synchronizedMap(mutableMapOf<String, Uri>())
        // One download per unique artwork URL, shared across an album's tracks
        val downloadedArtMap = Collections.synchronizedMap(mutableMapOf<String, Uri>())

        if (totalTracks == 0) {
            try {
                send(ScanState.Progress(100, context.getString(R.string.janitor_no_tracks)))
                send(ScanState.ScanCompleted(emptyList()))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {}
            return@channelFlow
        }

        withContext(Dispatchers.IO) {
            // Reuse the Mood Engine's stored waveforms (avoids a second full
            // audio decode per track) and load the user's dismissed matches.
            val waveformCache = try {
                waveformProvider()
            } catch (_: Exception) {
                emptyMap<String, String>()
            }
            val dismissed = JanitorTrackPolicy.loadDismissed(context)

            // Pre-scan for album artwork
            tracks.forEach { song ->
                if (!ArtworkUtils.isGenericAlbum(song.album)) {
                    val artFile = ArtworkUtils.getArtworkFile(context, song.id, song.path, song.album, song.albumArtist)
                    if (artFile != null && artFile.exists() && artFile.length() > 0) {
                        val albumKey = song.album.trim().lowercase()
                        if (!albumArtworkMap.containsKey(albumKey)) {
                            albumArtworkMap[albumKey] = Uri.fromFile(artFile)
                        }
                    }
                }
            }

            val completedCount = AtomicInteger(0)
            val semaphore = Semaphore(2)

            val jobList = tracks.map { song ->
                launch {
                    semaphore.withPermit {
                        // Track whether THIS track ends up in the review list;
                        // counting the shared results list was a race. Declared
                        // outside the try so the failure fallback can check it.
                        val added = AtomicBoolean(false)
                        var matchDismissed = false
                        var audioMismatch = false
                        // Stable per-track identity used for fallback/mismatch
                        // rows and for their dismissals, so a dismissed
                        // manual-search row stays dismissed on the next scan.
                        val trackIdentityKey = JanitorTrackPolicy.dismissalKey(
                            song.id.toString(), song.title, song.artist,
                        )
                        val fallbackDismissed = trackIdentityKey.isNotBlank() && dismissed.contains(trackIdentityKey)
                        try {
                            // 0. Already reviewed/fixed in a previous install or
                            // session, and the file is still healthy? Skip the
                            // network round-trip and proposal entirely.
                            val preArt = ArtworkUtils.getArtworkFile(context, song.id, song.path, song.album, song.albumArtist)
                            val hasOwnArtNow = preArt != null && preArt.exists() && preArt.length() > 0
                            val albumKey = song.album.trim().lowercase()
                            val currentArtUri: Uri? = if (hasOwnArtNow) {
                                Uri.fromFile(preArt)
                            } else {
                                albumArtworkMap[albumKey]
                            }
                            val hasArtNow = hasOwnArtNow || currentArtUri != null
                            // A processed fingerprint means the user already
                            // reviewed/fixed this exact file state. Skip it even
                            // if the stored tags still look messy or artless:
                            // otherwise a reviewed decision would come back.
                            if (isTrackProcessed(song)) {
                                return@withPermit
                            }
                            // What the file itself says, before any network call.
                            val localText = runCatching {
                                withTimeoutOrNull(3000L) {
                                    runInterruptible { readLocalTrackText(song) }
                                } ?: LocalTrackText(null, null)
                            }.getOrElse { e ->
                                if (e is CancellationException) throw e
                                LocalTrackText(null, null)
                            }
                            // The file and folder names, cleaned, as the second source.
                            val fallbackMeta = CloudMetadataResolver.extractOfflineFallbackMetadata(
                                song.path, song.title, song.artist, song.album
                            )
                            kotlinx.coroutines.withTimeoutOrNull(30000L) {
                                // 1. Sanitize metadata using song properties, with
                                // the year the tags or the folder names gave us.
                                val sanitizedSong = metadataSanitizerUseCase.sanitize(
                                    song,
                                    localText.year ?: song.year,
                                    song.path,
                                    song.duration.toString(),
                                    song.albumId
                                )

                                // 2. Resolve the waveform once (stored Mood waveform
                                // or a real decode) so candidates can be verified
                                // against the local audio.
                                val trackWaveform = fingerprintingUseCase.resolveWaveform(
                                    sanitizedSong,
                                    context,
                                    waveformCache[song.id.toString()]
                                )

                                // 3. Find matches using sanitized metadata and song context
                                val matchesFlow = matchSearchUseCase.findMatches(
                                    sanitizedSong,
                                    localText.year ?: song.year,
                                    localText.genre ?: song.genre,
                                    context,
                                    trackWaveform = trackWaveform,
                                    onAudioMismatch = { audioMismatch = true },
                                )

                                val suggestions = mutableListOf<SuggestedMetadataItem>()
                                try {
                                    matchesFlow.collect { suggestions.add(it) }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {}

                                val bestMatch: SuggestedMetadataItem? = MetadataMatchMerger.pickBest(suggestions)
                                // Auto-fix is only allowed when the match is complete,
                                // high-confidence, the recording length matches and the
                                // title names the same version (Unplugged vs original).
                                val autoFixEligible = bestMatch != null &&
                                    MatchSearchUseCase.canAutoFix(
                                        sanitizedSong.copy(duration = song.duration),
                                        bestMatch,
                                    )
                                val bestDismissKey = bestMatch?.let {
                                    JanitorTrackPolicy.dismissalKey(song.id.toString(), it)
                                }.orEmpty()
                                matchDismissed = bestDismissKey.isNotBlank() && dismissed.contains(bestDismissKey)
                                // A manual-search mismatch row uses the track's
                                // own identity as its dismissal key; fallback
                                // rows (no usable match) use the same key.
                                if (audioMismatch && fallbackDismissed) {
                                    matchDismissed = true
                                }

                                if (bestMatch != null && !matchDismissed) {
                                    val artworkUri: Uri? = if (!bestMatch.suggestedArtUri.isNullOrBlank()) {
                                        if (bestMatch.suggestedArtUri.startsWith("http://") || bestMatch.suggestedArtUri.startsWith("https://")) {
                                            val cached = downloadedArtMap[bestMatch.suggestedArtUri]
                                            cached ?: try {
                                                val downloaded = kotlinx.coroutines.withTimeoutOrNull(2500L) {
                                                    downloadImage(context, bestMatch.suggestedArtUri)
                                                }
                                                if (downloaded != null) downloadedArtMap[bestMatch.suggestedArtUri] = downloaded
                                                downloaded
                                            } catch (_: Exception) { null }
                                        } else {
                                            try { Uri.parse(bestMatch.suggestedArtUri) } catch (_: Exception) { null }
                                        }
                                    } else {
                                        currentArtUri
                                    }

                                    // One pass over every field: the file's own tags
                                    // first, then the file and folder names, then the
                                    // online match. A placeholder is never written.
                                    val cloudYear = YearParser.parse(bestMatch.suggestedYear)?.toString()
                                    val cloudGenre = GenreNormalizer.normalize(bestMatch.suggestedGenre)
                                    val fixPlan = MetadataFixPlanner.plan(
                                        TrackFixInput(
                                            currentTitle = song.title,
                                            currentArtist = song.artist,
                                            currentAlbum = song.album,
                                            currentYear = song.year,
                                            currentGenre = song.genre,
                                            tagTitle = localText.title,
                                            tagArtist = localText.artist,
                                            tagAlbum = localText.album,
                                            tagYear = localText.year,
                                            tagGenre = localText.genre,
                                            fileNameTitle = fallbackMeta.foundTitle,
                                            fileNameArtist = fallbackMeta.foundArtist,
                                            folderAlbum = fallbackMeta.album,
                                            folderYear = YearParser.fromPath(song.path)?.toString(),
                                            onlineTitle = bestMatch.suggestedTitle,
                                            onlineArtist = bestMatch.suggestedArtist,
                                            onlineAlbum = bestMatch.suggestedAlbum,
                                            onlineYear = cloudYear,
                                            onlineGenre = cloudGenre,
                                            hasArtwork = hasArtNow,
                                            onlineArtwork = artworkUri != null,
                                            preferOnline = bestMatch.audioReplacement,
                                        )
                                    )
                                    val pendingEdit = PendingTrackEdit(
                                        songId = song.id,
                                        title = fixPlan.title.value ?: song.title,
                                        artist = fixPlan.artist.value ?: song.artist,
                                        album = fixPlan.album.value ?: song.album,
                                        year = fixPlan.year.value.orEmpty(),
                                        genre = fixPlan.genre.value.orEmpty(),
                                        artworkUri = artworkUri,
                                        path = song.path,
                                        matchConfidence = (bestMatch.confidenceScore * 100).toInt()
                                    )

                                    val itemType = if (autoFixEligible) JanitorItemType.AUTO_FIX else JanitorItemType.SUGGESTION

                                    val item = JanitorUpdateItem(
                                        songId = song.id.toString(),
                                        song = song,
                                        currentArtworkUri = currentArtUri,
                                        itemType = itemType,
                                        rawMetadata = mapOf(
                                            "title" to pendingEdit.title,
                                            "artist" to pendingEdit.artist,
                                            "album" to pendingEdit.album,
                                            "year" to pendingEdit.year,
                                            "genre" to pendingEdit.genre
                                        ),
                                        proposedEdit = pendingEdit,
                                        isSelected = autoFixEligible && fixPlan.hasChanges,
                                        suggestedMatches = suggestions,
                                        fixPlan = fixPlan,
                                        genreGuessed = fixPlan.genre.source == MetadataSource.ONLINE,
                                        hasArtwork = hasArtNow,
                                        audioIdentified = bestMatch.audioReplacement,
                                        dismissKey = bestDismissKey,
                                    )
                                    results.add(item)
                                    added.set(true)
                                }
                            } ?: run {
                                if (!fallbackDismissed) {
                                    val item = buildFallbackItem(song, context, albumArtworkMap, localText, audioMismatch)
                                    results.add(item)
                                    added.set(true)
                                }
                            }
                            // No online match at all (fast network response
                            // with zero suggestions)? Still surface the track
                            // as a manual-search item — otherwise the review
                            // sheet reports "all pristine" even though the
                            // scan was started because this track needed help.
                            // A match the user previously dismissed stays
                            // silenced.
                            if (!added.get() && !matchDismissed && !fallbackDismissed) {
                                val item = buildFallbackItem(song, context, albumArtworkMap, localText, audioMismatch)
                                results.add(item)
                                added.set(true)
                            }
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            if (!added.get() && !fallbackDismissed) {
                                runCatching {
                                    val item = buildFallbackItem(song, context, albumArtworkMap, null)
                                    results.add(item)
                                    added.set(true)
                                }
                            }
                        } finally {
                            val count = completedCount.incrementAndGet()
                            val progressPct = (count * 100 / totalTracks).coerceAtMost(99)
                            val folderName = File(song.path).parentFile?.name.orEmpty()
                            try {
                                send(
                                    ScanState.Progress(
                                        percentage = progressPct,
                                        message = context.getString(
                                            R.string.i18n_janitor_scanning_progress,
                                            count,
                                            totalTracks,
                                            song.title.take(30),
                                        ),
                                        folder = folderName,
                                        done = count,
                                        total = totalTracks,
                                    ),
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {}
                        }
                    }
                }
            }

            // Wait for all jobs to complete
            jobList.joinAll()
        }

        // Second pass: Share album artwork — from the track's ORIGINAL album
        // (embedded art found on a sibling file) and from the MATCHED album
        // (one track of a matched album usually carries the cover).
        val matchedAlbumArt = Collections.synchronizedMap(mutableMapOf<String, Uri>())
        results.forEach { item ->
            val art = item.proposedEdit.artworkUri ?: return@forEach
            val albumKey = item.proposedEdit.album.trim().lowercase()
            if (albumKey.isNotBlank() && !matchedAlbumArt.containsKey(albumKey)) {
                matchedAlbumArt[albumKey] = art
            }
        }
        val finalResults = results.map { item ->
            val originalKey = item.song.album.trim().lowercase()
            val matchedKey = item.proposedEdit.album.trim().lowercase()
            if (item.proposedEdit.artworkUri == null) {
                val sharedArt = albumArtworkMap[originalKey] ?: matchedAlbumArt[matchedKey]
                if (sharedArt != null) {
                    item.proposedEdit = item.proposedEdit.copy(artworkUri = sharedArt)
                    // Sharing a cover is only a suggestion: it must not turn
                    // an unverified match into a selected/auto-fix item.
                    item.fixPlan = MetadataFixPlanner.planForEdit(item.song, item.proposedEdit, item.hasArtwork)
                }
            }
            item
        }

        try {
            send(ScanState.ScanCompleted(finalResults))
        } catch (_: Exception) {
            // Channel closed or flow cancelled
        }
    }



    /**
     * True when the stored metadata is clearly broken (unknown artist/album,
     * filename-as-title, URL clutter, YouTube leftovers).
     */
    fun isMessyOrUnknownTrack(song: Song): Boolean =
        JanitorTrackPolicy.isMessyOrUnknownTrack(song)

    private fun buildFallbackItem(
        song: Song,
        context: Context,
        albumArtworkMap: Map<String, Uri>,
        localText: LocalTrackText?,
        audioMismatch: Boolean = false,
    ): JanitorUpdateItem {
        val fallbackMeta = CloudMetadataResolver.extractOfflineFallbackMetadata(song.path, song.title, song.artist, song.album)
        val albumKey = song.album.trim().lowercase()
        val artFile = ArtworkUtils.getArtworkFile(context, song.id, song.path, song.album, song.albumArtist)
        val ownArt = artFile != null && artFile.exists() && artFile.length() > 0
        val ownArtUri = if (ownArt) artFile?.let { Uri.fromFile(it) } else null
        val artworkUri = ownArtUri ?: albumArtworkMap[albumKey]
        val hasOwnArtwork = artworkUri != null

        val fallbackYear = YearParser.parse(fallbackMeta.year)?.toString()
        val fallbackGenre = GenreNormalizer.normalize(fallbackMeta.genre)
        val fixPlan = MetadataFixPlanner.plan(
            TrackFixInput(
                currentTitle = song.title,
                currentArtist = song.artist,
                currentAlbum = song.album,
                currentYear = song.year,
                currentGenre = song.genre,
                tagTitle = localText?.title,
                tagArtist = localText?.artist,
                tagAlbum = localText?.album,
                tagYear = localText?.year,
                tagGenre = localText?.genre,
                fileNameTitle = fallbackMeta.foundTitle,
                fileNameArtist = fallbackMeta.foundArtist,
                folderAlbum = fallbackMeta.album,
                folderYear = YearParser.fromPath(song.path)?.toString(),
                hasArtwork = hasOwnArtwork,
            )
        )
        val pendingEdit = PendingTrackEdit(
            songId = song.id,
            title = fixPlan.title.value ?: song.title,
            artist = fixPlan.artist.value ?: song.artist,
            album = fixPlan.album.value ?: song.album,
            year = fixPlan.year.value ?: fallbackYear.orEmpty(),
            genre = fixPlan.genre.value ?: fallbackGenre.orEmpty(),
            artworkUri = artworkUri,
            path = song.path,
            // A mismatch row is a manual-search prompt, not a matched suggestion.
            matchConfidence = if (audioMismatch) 0 else 50
        )
        val item = JanitorUpdateItem(
            songId = song.id.toString(),
            song = song,
            currentArtworkUri = artworkUri,
            itemType = JanitorItemType.SUGGESTION,
            rawMetadata = mapOf(
                "title" to pendingEdit.title,
                "artist" to pendingEdit.artist,
                "album" to pendingEdit.album
            ),
            proposedEdit = pendingEdit,
            isSelected = false,
            suggestedMatches = emptyList(),
            fixPlan = fixPlan,
            genreGuessed = fixPlan.genre.source == MetadataSource.ONLINE,
            hasArtwork = hasOwnArtwork,
            audioMismatch = audioMismatch,
            dismissKey = JanitorTrackPolicy.dismissalKey(song.id.toString(), song.title, song.artist),
        )
        return item
    }
}
