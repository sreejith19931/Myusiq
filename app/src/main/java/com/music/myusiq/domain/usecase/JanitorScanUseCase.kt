package com.music.myusiq.domain.usecase

import android.content.Context
import android.net.Uri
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.music.myusiq.utils.GenreNormalizer
import com.music.myusiq.utils.YearParser
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import java.io.File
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
                send(ScanState.Progress(100, "No tracks provided for scanning."))
                send(ScanState.ScanCompleted(emptyList()))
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
            val dismissed = loadDismissedMatches(context)

            // Pre-scan for album artwork
            tracks.forEach { song ->
                if (!ArtworkUtils.isGenericAlbum(song.album)) {
                    val artFile = ArtworkUtils.getArtworkFile(context, song.id, song.path, song.album)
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
                        try {
                            // 0. Already reviewed/fixed in a previous install or
                            // session, and the file is still healthy? Skip the
                            // network round-trip and proposal entirely.
                            val preArt = ArtworkUtils.getArtworkFile(context, song.id, song.path, song.album)
                            val hasOwnArtNow = preArt != null && preArt.exists() && preArt.length() > 0
                            val albumKey = song.album.trim().lowercase()
                            val currentArtUri: Uri? = if (hasOwnArtNow) {
                                Uri.fromFile(preArt)
                            } else {
                                albumArtworkMap[albumKey]
                            }
                            val hasArtNow = hasOwnArtNow || currentArtUri != null
                            if (isTrackProcessed(song) && !isMessyOrUnknownTrack(song) && hasArtNow) {
                                return@withPermit
                            }
                            // Track whether this track ends up in the review
                            // list; the Janitor screen promised it would be
                            // reviewed (it was listed as messy or missing
                            // artwork), so it must never silently vanish.
                            val resultsBefore = results.size
                            var matchDismissed = false
                            // What the file itself says, before any network call.
                            val localText = readLocalTrackText(song)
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

                                // 2. Generate fingerprint using sanitized metadata and stored waveform
                                val fingerprint = fingerprintingUseCase.generateFingerprint(
                                    sanitizedSong,
                                    context,
                                    waveformCache[song.id.toString()]
                                )

                                // 3. Find matches using sanitized metadata and song context
                                val matchesFlow = matchSearchUseCase.findMatches(
                                    sanitizedSong,
                                    localText.year ?: song.year,
                                    localText.genre ?: song.genre,
                                    context
                                )

                                val suggestions = mutableListOf<SuggestedMetadataItem>()
                                try {
                                    matchesFlow.collect { suggestions.add(it) }
                                } catch (_: Exception) {}

                                val bestMatch: SuggestedMetadataItem? = MetadataMatchMerger.pickBest(suggestions)
                                // Auto-fix is only allowed when the match is complete,
                                // high-confidence, the recording length matches and the
                                // title names the same version (Unplugged vs original).
                                val autoFixEligible = bestMatch != null && MatchSearchUseCase.canAutoFix(song, bestMatch)
                                matchDismissed = bestMatch != null && dismissed.contains(dismissKey(song.id.toString(), bestMatch))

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
                                        hasArtwork = hasArtNow
                                    )
                                    results.add(item)
                                }
                            } ?: run {
                                addFallbackItem(song, context, albumArtworkMap, results, localText)
                            }
                            // No online match at all (fast network response
                            // with zero suggestions)? Still surface the track
                            // as a manual-search item — otherwise the review
                            // sheet reports "all pristine" even though the
                            // scan was started because this track needed help.
                            // A match the user previously dismissed stays
                            // silenced.
                            if (results.size == resultsBefore && !matchDismissed) {
                                addFallbackItem(song, context, albumArtworkMap, results, localText)
                            }
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            addFallbackItem(song, context, albumArtworkMap, results, null)
                        } finally {
                            val count = completedCount.incrementAndGet()
                            val progressPct = (count * 100 / totalTracks).coerceAtMost(99)
                            val folderName = File(song.path).parentFile?.name.orEmpty()
                            try {
                                send(
                                    ScanState.Progress(
                                        percentage = progressPct,
                                        message = "Scanning $count of $totalTracks: ${song.title.take(30)}...",
                                        folder = folderName,
                                        done = count,
                                        total = totalTracks,
                                    ),
                                )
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
    fun isMessyOrUnknownTrack(song: Song): Boolean {
        val title = song.title.trim().lowercase()
        val artist = song.artist.trim().lowercase()
        val album = song.album.trim().lowercase()

        val isUnknownArtist = artist.isBlank() || artist == "<unknown>" || artist == "unknown artist" || artist == "unknown"
        val isUnknownAlbum = album.isBlank() || album == "<unknown>" || album == "unknown album" || album == "unknown"
        val hasFileExtension = title.endsWith(".mp3") || title.endsWith(".flac") || title.endsWith(".m4a") || title.endsWith(".wav") || title.endsWith(".aac")
        val isGenericTitle = Regex("(?i)^(track|audio|sound|recording|song)[_\\s\\-]*\\d*$").matches(title) || title.isBlank()

        val hasClutter = title.contains("_") ||
                         Regex("(?i)\\b(www\\.|https?://)?[a-z0-9\\-]+\\.(com|net|org|io|me|co|info|biz)\\b").containsMatchIn(title) ||
                         Regex("(?i)[(\\[{].*?(official|music\\s+video|official\\s+audio|lyric\\s+video|hd\\s+1080p|4k|visualizer|y2mate|ytmp3).*?[)\\]}]").containsMatchIn(title)

        return isUnknownArtist || isUnknownAlbum || hasFileExtension || isGenericTitle || hasClutter
    }

    private fun dismissKey(songId: String, match: SuggestedMetadataItem): String =
        "$songId|${match.suggestedTitle.trim().lowercase()}|${match.suggestedArtist.trim().lowercase()}"

    private fun loadDismissedMatches(context: Context): Set<String> {
        return try {
            context.getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE)
                .getStringSet("janitor_dismissed_matches", emptySet()) ?: emptySet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    private fun addFallbackItem(
        song: Song,
        context: Context,
        albumArtworkMap: Map<String, Uri>,
        results: MutableList<JanitorUpdateItem>,
        localText: LocalTrackText?,
    ) {
        val fallbackMeta = CloudMetadataResolver.extractOfflineFallbackMetadata(song.path, song.title, song.artist, song.album)
        val albumKey = song.album.trim().lowercase()
        val artFile = ArtworkUtils.getArtworkFile(context, song.id, song.path, song.album)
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
            matchConfidence = 50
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
            hasArtwork = hasOwnArtwork
        )
        results.add(item)
    }
}
