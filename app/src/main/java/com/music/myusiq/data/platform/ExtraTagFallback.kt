package com.music.myusiq.data.platform

import android.media.MediaMetadataRetriever
import com.music.myusiq.utils.TagValues
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

/** Richer tag fields that MediaStore does not always index. */
data class ExtraTagFields(
    val albumArtist: String = "",
    val composer: String = "",
    val trackNumber: Int = 0,
    val discNumber: Int = 0,
    val extraArtists: String = "",
    val extraGenres: String = "",
) {
    val isEmpty: Boolean
        get() = albumArtist.isEmpty() && composer.isEmpty() && trackNumber <= 0 &&
            discNumber <= 0 && extraArtists.isEmpty() && extraGenres.isEmpty()
}

/** Plain-text cache format for [ExtraTagStore]; one entry per line. */
object ExtraTagCacheCodec {

    fun encode(entries: Map<String, ExtraTagFields>): String = buildString {
        entries.forEach { (key, value) ->
            if (key.isBlank()) return@forEach
            append(enc(key)).append('\t')
            append(enc(value.albumArtist)).append('\t')
            append(enc(value.composer)).append('\t')
            append(value.trackNumber).append('\t')
            append(value.discNumber).append('\t')
            append(enc(value.extraArtists)).append('\t')
            append(enc(value.extraGenres)).append('\n')
        }
    }

    fun decode(raw: String): LinkedHashMap<String, ExtraTagFields> {
        val out = LinkedHashMap<String, ExtraTagFields>()
        if (raw.isBlank()) return out
        for (line in raw.split('\n')) {
            if (line.isBlank()) continue
            val parts = line.split('\t')
            if (parts.size < 7) continue
            val key = dec(parts[0])
            if (key.isBlank()) continue
            out[key] = ExtraTagFields(
                albumArtist = dec(parts[1]),
                composer = dec(parts[2]),
                trackNumber = parts[3].toIntOrNull()?.coerceAtLeast(0) ?: 0,
                discNumber = parts[4].toIntOrNull()?.coerceAtLeast(0) ?: 0,
                extraArtists = dec(parts[5]),
                extraGenres = dec(parts[6]),
            )
        }
        return out
    }

    private fun enc(text: String): String = URLEncoder.encode(text, "UTF-8")

    private fun dec(text: String): String =
        runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault("")
}

/**
 * Small bounded disk cache for [ExtraTagFields], keyed by path, size and
 * modification time, so repeated scans do not open every file again.
 */
class ExtraTagStore(
    private val cacheFile: File,
    private val maxEntries: Int = 4000,
) {
    private val entries = LinkedHashMap<String, ExtraTagFields>()
    private var dirty = false

    init {
        runCatching {
            if (cacheFile.exists() && cacheFile.length() > 0L) {
                entries.putAll(ExtraTagCacheCodec.decode(cacheFile.readText()))
            }
        }
    }

    @Synchronized
    fun get(key: String): ExtraTagFields? = entries[key]

    @Synchronized
    fun put(key: String, fields: ExtraTagFields) {
        if (key.isBlank()) return
        entries.remove(key)
        entries[key] = fields
        while (entries.size > maxEntries) {
            val eldest = entries.keys.firstOrNull() ?: break
            entries.remove(eldest)
        }
        dirty = true
    }

    @Synchronized
    fun save() {
        if (!dirty) return
        runCatching {
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(ExtraTagCacheCodec.encode(entries))
            dirty = false
        }
    }
}

/** Reads album artist, composer, track/disc numbers and multi-value names. */
object ExtraTagReader {

    fun cacheKey(path: String, size: Long, lastModified: Long): String =
        path.lowercase() + "|" + size + "|" + lastModified

    fun readCached(
        path: String,
        size: Long,
        lastModified: Long,
        primaryArtist: String,
        primaryGenre: String,
        store: ExtraTagStore?,
    ): ExtraTagFields {
        val key = cacheKey(path, size, lastModified)
        store?.get(key)?.let { return it }
        val file = File(path)
        if (!file.exists() || !file.canRead()) return ExtraTagFields()
        val fields = read(file, primaryArtist, primaryGenre)
        store?.put(key, fields)
        return fields
    }

    /** JAudioTagger first (it sees multi-value tags), then MediaMetadataRetriever. */
    fun read(file: File, primaryArtist: String, primaryGenre: String): ExtraTagFields {
        val fromTag = runCatching {
            val tag = AudioFileIO.read(file).tag ?: return@runCatching null
            val artists = runCatching { tag.getAll(FieldKey.ARTIST) }.getOrDefault(emptyList())
            val genres = runCatching { tag.getAll(FieldKey.GENRE) }.getOrDefault(emptyList())
            ExtraTagFields(
                albumArtist = firstOf(tag, FieldKey.ALBUM_ARTIST),
                composer = firstOf(tag, FieldKey.COMPOSER),
                trackNumber = TagValues.parseNumber(firstOf(tag, FieldKey.TRACK)),
                discNumber = TagValues.parseNumber(firstOf(tag, FieldKey.DISC_NO)),
                extraArtists = TagValues.extras(
                    artists.flatMap { it.split(';') },
                    primaryArtist,
                ),
                extraGenres = TagValues.extras(
                    genres.flatMap { it.split(';') },
                    primaryGenre,
                ),
            )
        }.getOrNull()

        if (fromTag != null && !fromTag.isEmpty) return fromTag

        val fromRetriever = runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                fun meta(key: Int): String = retriever.extractMetadata(key)?.trim().orEmpty()
                ExtraTagFields(
                    albumArtist = meta(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                    composer = meta(MediaMetadataRetriever.METADATA_KEY_COMPOSER),
                    trackNumber = TagValues.parseNumber(
                        meta(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER),
                    ),
                    discNumber = TagValues.parseNumber(
                        meta(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER),
                    ),
                    extraArtists = TagValues.extras(
                        listOf(meta(MediaMetadataRetriever.METADATA_KEY_ARTIST)),
                        primaryArtist,
                    ),
                    extraGenres = TagValues.extras(
                        listOf(meta(MediaMetadataRetriever.METADATA_KEY_GENRE)),
                        primaryGenre,
                    ),
                )
            } finally {
                runCatching { retriever.release() }
            }
        }.getOrNull()

        return if (fromTag != null) {
            // Tag had a few fields but was not completely empty: fill the holes.
            val second = fromRetriever ?: ExtraTagFields()
            ExtraTagFields(
                albumArtist = fromTag.albumArtist.ifEmpty { second.albumArtist },
                composer = fromTag.composer.ifEmpty { second.composer },
                trackNumber = fromTag.trackNumber.takeIf { it > 0 } ?: second.trackNumber,
                discNumber = fromTag.discNumber.takeIf { it > 0 } ?: second.discNumber,
                extraArtists = fromTag.extraArtists.ifEmpty { second.extraArtists },
                extraGenres = fromTag.extraGenres.ifEmpty { second.extraGenres },
            )
        } else {
            fromRetriever ?: ExtraTagFields()
        }
    }

    private fun firstOf(tag: org.jaudiotagger.tag.Tag, key: FieldKey): String =
        runCatching { tag.getFirst(key) }.getOrNull()?.trim().orEmpty()
}
