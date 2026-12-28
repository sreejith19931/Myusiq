package com.music.myusiq.domain.usecase

import android.content.Context
import android.net.Uri
import com.music.myusiq.DatabaseProvider
import com.music.myusiq.domain.models.PendingTrackEdit
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.SongOverride
import com.music.myusiq.utils.AppLog as Log
import com.music.myusiq.utils.ArtworkUtils
import com.music.myusiq.utils.FileTagEditor
import com.music.myusiq.utils.JanitorProcessedCache
import com.music.myusiq.utils.MetadataBackupUtils
import com.music.myusiq.utils.OfflineGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Heals a single track's tags in the background. Runs the same metadata
 * pipeline and the same safety gates as the interactive Library Janitor:
 * sanitize, provider search, duration/version/waveform validation, and
 * [MatchSearchUseCase.canAutoFix]. It snapshots the original tags first so
 * the user can revert, and only writes after every gate passed.
 */
class AudioMatcherUseCase(
    private val context: Context,
    private val onArtworkUpdated: ((path: String, songId: Long) -> Unit)? = null,
) {
    private val sanitizer = MetadataSanitizerUseCase()
    private val matchSearch = MatchSearchUseCase()

    suspend fun matchAndHealSong(song: Song, currentlyPlayingSongId: Long? = null): Boolean {
        if (!OfflineGate.networkAllowed()) return false
        if (currentlyPlayingSongId == song.id) return false
        return withContext(Dispatchers.IO) {
            try {
                val file = File(song.path)
                if (!file.exists()) return@withContext false
                if (song.duration <= 0) return@withContext false

                // 1. Sanitize metadata the same way the Janitor does.
                val sanitized = sanitizer.sanitize(
                    song,
                    song.year,
                    song.path,
                    song.duration.toString(),
                    song.albumId
                )

                // 2. Find online matches (waveform-verified and duration-validated).
                val trackWaveform = AudioFingerprintingUseCase().resolveWaveform(sanitized, context)
                val candidates = mutableListOf<com.music.myusiq.domain.models.SuggestedMetadataItem>()
                try {
                    matchSearch.findMatches(
                        sanitized, song.year, song.genre, context, trackWaveform = trackWaveform
                    ).collect { candidates.add(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }

                val best = MetadataMatchMerger.pickBest(candidates) ?: return@withContext false

                // 3. Only auto-write through the same gate as the Janitor:
                // confidence, duration, recording version, completeness, and
                // verified preview when one was available.
                if (!MatchSearchUseCase.canAutoFix(song, best)) return@withContext false

                // 4. Artwork from the accepted candidate only.
                val artworkUri: Uri? = best.suggestedArtUri
                    ?.takeIf { it.isNotBlank() }
                    ?.let { url ->
                        if (url.startsWith("https://", ignoreCase = true)) {
                            try {
                                ArtworkDownloader.download(context, url)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                        } else null
                    }

                val title = best.suggestedTitle
                val artist = best.suggestedArtist
                val album = best.suggestedAlbum
                val year = best.suggestedYear ?: song.year.orEmpty()
                val genre = best.suggestedGenre ?: song.genre
                val newPathCandidate: String

                // 5. Snapshot the original state before touching the file.
                val existingArt = ArtworkUtils.getArtworkFile(context, song.id, song.path, song.album, song.albumArtist)
                val snapshot = PendingTrackEdit(
                    songId = song.id,
                    title = song.title,
                    artist = song.artist,
                    album = song.album,
                    year = song.year.orEmpty(),
                    genre = song.genre,
                    artworkUri = existingArt?.takeIf { it.exists() && it.length() > 0 }?.let { Uri.fromFile(it) },
                    path = song.path,
                    lyrics = runCatching { FileTagEditor.extractLyrics(File(song.path)) }.getOrNull(),
                    albumArtist = song.albumArtist,
                    extraArtists = song.extraArtists,
                    extraGenres = song.extraGenres,
                    trackNumber = song.trackNumber,
                    discNumber = song.discNumber,
                    composer = song.composer,
                )
                MetadataBackupUtils.savePreEditSnapshots(context, listOf(snapshot))

                // 6. Write tags.
                val uri = Uri.fromFile(file)
                val tagResult = FileTagEditor.updateFileTags(
                    context = context,
                    filePath = song.path,
                    trackUri = uri,
                    title = title,
                    artist = artist,
                    album = album,
                    year = year,
                    genre = genre,
                    newArtworkUri = artworkUri
                )
                if (!tagResult.saved) {
                    // No override or history entry is written for a file whose
                    // tags did not reach the disk.
                    Log.w("AudioMatcherUseCase", "Tags did not save for ${song.title} (${tagResult.failure})")
                    return@withContext false
                }
                newPathCandidate = tagResult.filePath.ifBlank { song.path }
                val edit = PendingTrackEdit(
                    songId = song.id,
                    title = title,
                    artist = artist,
                    album = album,
                    year = year,
                    genre = genre,
                    artworkUri = artworkUri,
                    path = newPathCandidate,
                )

                if (album != song.album) {
                    // The old album key must stop showing its cover to the
                    // rest of the album after this track moves to a new one.
                    ArtworkUtils.clearAlbumArtworkCache(context, song.album, song.albumArtist)
                }
                if (artworkUri != null) {
                    runCatching {
                        ArtworkUtils.saveArtworkCache(context, song.id, newPathCandidate, artworkUri, album, song.albumArtist)
                        if (newPathCandidate != song.path) {
                            ArtworkUtils.saveArtworkCache(context, song.id, song.path, artworkUri, album, song.albumArtist)
                        }
                    }
                }
                // Let every artwork surface refresh at once (player, lists,
                // albums, lyrics, widget) instead of waiting for a track change.
                val notifyPath = newPathCandidate.ifBlank { song.path }
                ArtworkUtils.recordArtworkRefresh(notifyPath, song.id)
                if (notifyPath != song.path) {
                    ArtworkUtils.recordArtworkRefresh(song.path, song.id)
                }
                onArtworkUpdated?.invoke(notifyPath, song.id)

                // History is written only after the tags reached the disk.
                try {
                    MetadataBackupUtils.logTrackEdit(context, song, edit)
                } catch (_: Exception) {}

                // 7. Persist override so the library reflects the fix.
                val db = DatabaseProvider.getDatabase(context)
                db.songDao().upsertOverride(
                    SongOverride(
                        path = newPathCandidate,
                        title = title,
                        artist = artist,
                        album = album,
                        year = year,
                        genre = genre
                    )
                )
                // Persist the repaired fingerprint so a reinstall skips it.
                try {
                    JanitorProcessedCache.markProcessedFingerprints(
                        context,
                        listOf(
                            JanitorProcessedCache.fingerprintOfFile(
                                newPathCandidate, title, artist, album, year, genre
                            )
                        )
                    )
                } catch (_: Exception) {}
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("AudioMatcherUseCase", "Error matching/healing song: ${song.title}", e)
                false
            }
        }
    }
}
