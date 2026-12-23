package com.music.myusiq.utils

import com.music.myusiq.utils.AppLog as Log
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.images.Artwork
import java.io.File

/**
 * Copies tags and cover art from a source audio file to a trimmed output
 * (MP4/M4A, WebM, WAV, or the re-encoded WAV). MP3 keeps its ID3v2 block in
 * [AudioTrimmerUtil] instead; this class handles the containers whose tags
 * MediaMuxer drops.
 */
object TrimmerTagCopier {

    private val fields = listOf(
        FieldKey.TITLE,
        FieldKey.ARTIST,
        FieldKey.ALBUM,
        FieldKey.ALBUM_ARTIST,
        FieldKey.GENRE,
        FieldKey.YEAR,
        FieldKey.TRACK,
        FieldKey.DISC_NO,
        FieldKey.COMPOSER,
        FieldKey.LYRICS,
    )

    /** Returns true when the output now carries the source tags. */
    fun copyTags(source: File, output: File, newTitle: String?): Boolean {
        return try {
            if (!source.isFile || !output.isFile) return false
            if (output.extension.equals("mp3", true)) {
                return applyTitleAndStripTlen(source, output, newTitle)
            }
            val sourceAudio = AudioFileIO.read(source)
            val sourceTag: Tag = sourceAudio.tag ?: return newTitle == null
            val destAudio = AudioFileIO.read(output)
            val destTag = destAudio.tag ?: destAudio.createDefaultTag().also { destAudio.tag = it }

            fields.forEach { key ->
                val value = runCatching { sourceTag.getFirst(key) }.getOrNull()
                if (!value.isNullOrEmpty()) {
                    runCatching { destTag.setField(key, value) }
                }
            }
            copyArtwork(sourceTag, destTag)
            if (!newTitle.isNullOrBlank()) {
                runCatching { destTag.setField(FieldKey.TITLE, newTitle) }
            }
            destAudio.commit()
            true
        } catch (e: Exception) {
            Log.w("TrimmerTagCopier", "Tag copy failed for ${output.name}: ${e.message}")
            false
        }
    }

    private fun applyTitleAndStripTlen(source: File, output: File, newTitle: String?): Boolean {
        return try {
            val destAudio = AudioFileIO.read(output)
            val destTag = destAudio.tag ?: destAudio.createDefaultTag().also { destAudio.tag = it }
            val sourceTag = runCatching { AudioFileIO.read(source).tag }.getOrNull()
            if (sourceTag != null && destTag.getFirst(FieldKey.ARTIST).isNullOrEmpty()) {
                fields.forEach { key ->
                    val value = runCatching { sourceTag.getFirst(key) }.getOrNull()
                    if (!value.isNullOrEmpty()) runCatching { destTag.setField(key, value) }
                }
                copyArtwork(sourceTag, destTag)
            }
            if (!newTitle.isNullOrBlank()) {
                runCatching { destTag.setField(FieldKey.TITLE, newTitle) }
            }
            destAudio.commit()
            true
        } catch (e: Exception) {
            Log.w("TrimmerTagCopier", "MP3 tag update failed for ${output.name}: ${e.message}")
            false
        }
    }

    private fun copyArtwork(sourceTag: Tag, destTag: Tag) {
        val artworks: List<Artwork> = runCatching { sourceTag.artworkList }.getOrNull() ?: return
        if (artworks.isEmpty()) return
        runCatching {
            destTag.deleteArtworkField()
            artworks.forEach { art ->
                if (art.binaryData != null && art.binaryData.isNotEmpty()) {
                    runCatching { destTag.setField(art) }
                }
            }
        }
    }
}
