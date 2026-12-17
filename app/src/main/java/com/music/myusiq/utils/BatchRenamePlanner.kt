package com.music.myusiq.utils

import com.music.myusiq.domain.models.Song
import java.util.Base64
import java.util.Locale

/**
 * Pure naming, conflict and undo rules for batch file rename from tags (F3).
 *
 * A rename only proposes safe file names and never touches disk. The caller
 * gets one plan item per file whose name would change, plus the entries it
 * needs to undo the rename later.
 */
object BatchRenamePlanner {

    /** How a new file name is built from the tags. */
    enum class Template {
        TITLE,
        TRACK_TITLE,
        TITLE_ARTIST,
        TRACK_TITLE_ARTIST,
    }

    data class Candidate(
        val songId: Long,
        val title: String,
        val artist: String,
        val album: String,
        val path: String,
    ) {
        val extension: String
            get() = path.substringAfterLast('.', "").lowercase().takeIf { it.length in 1..5 } ?: ""

        val folder: String
            get() = path.substringBeforeLast('/', "")

        val fileName: String
            get() = path.substringAfterLast('/')
    }

    data class PlanItem(
        val songId: Long,
        val oldPath: String,
        val newPath: String,
        val oldName: String,
        val newName: String,
        val title: String,
        val artist: String,
    )

    data class UndoEntry(
        val songId: Long,
        val oldPath: String,
        val newPath: String,
        val oldName: String,
        val newName: String,
        val timestamp: Long,
    )

    fun candidateOf(song: Song) = Candidate(
        songId = song.id,
        title = song.title,
        artist = song.artist,
        album = song.album,
        path = song.path,
    )

    /** Replaces characters Windows/Android reject in a file name and trims edges. */
    fun safeComponent(raw: String, maxLength: Int = 90): String {
        val cleaned = raw
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
            .trim()
            .ifBlank { "Unknown" }
        val limited = if (cleaned.length > maxLength) cleaned.substring(0, maxLength).trim() else cleaned
        return limited.trimEnd('.', ' ')
    }

    /** Track number at the start of a file name, e.g. "01 - Song.mp3" or "3. Song.mp3". */
    fun trackNumberFromFileName(fileName: String): Int {
        val match = Regex("^(\\d{1,3})(?:\\s*[-._]\\s*|\\s+)").find(fileName) ?: return 0
        return match.groupValues[1].toIntOrNull()?.takeIf { it in 1..999 } ?: 0
    }

    fun proposedName(candidate: Candidate, template: Template = Template.TRACK_TITLE): String {
        val title = safeComponent(candidate.title.ifBlank {
            candidate.fileName.substringBeforeLast('.', candidate.fileName)
        })
        val artist = safeComponent(candidate.artist)
        val track = trackNumberFromFileName(candidate.fileName)
        val base = when (template) {
            Template.TITLE -> title
            Template.TRACK_TITLE ->
                if (track > 0) String.format(Locale.US, "%02d - %s", track, title) else title
            Template.TITLE_ARTIST -> "$title - $artist"
            Template.TRACK_TITLE_ARTIST ->
                if (track > 0) String.format(Locale.US, "%02d - %s - %s", track, title, artist)
                else "$title - $artist"
        }
        val ext = candidate.extension
        return if (ext.isNotEmpty()) "$base.$ext" else base
    }

    /**
     * Plans the renames: skips songs with no file path, URI paths, files whose
     * name would not change, and adds " (2)", " (3)" when a target file already
     * exists or another planned rename uses it.
     */
    fun plan(
        candidates: List<Candidate>,
        template: Template = Template.TRACK_TITLE,
    ): List<PlanItem> {
        val occupied = candidates
            .map { it.path.lowercase() }
            .toMutableSet()
        val items = ArrayList<PlanItem>(candidates.size)
        for (candidate in candidates) {
            val path = candidate.path
            if (path.isBlank() || PathNormalizer.isUri(path)) continue
            val folder = candidate.folder
            if (folder.isBlank()) continue

            val wanted = proposedName(candidate, template)
            val oldLower = candidate.fileName.lowercase()
            if (wanted.lowercase() == oldLower) continue

            var newName = wanted
            var targetPath = "$folder/$newName"
            var suffix = 2
            while (targetPath.lowercase() in occupied) {
                val base = wanted.substringBeforeLast('.', wanted)
                val ext = wanted.substringAfterLast('.', "")
                newName = if (wanted.contains('.')) "$base ($suffix).$ext" else "$base ($suffix)"
                targetPath = "$folder/$newName"
                suffix++
            }
            occupied.add(targetPath.lowercase())
            items.add(
                PlanItem(
                    songId = candidate.songId,
                    oldPath = path,
                    newPath = targetPath,
                    oldName = candidate.fileName,
                    newName = newName,
                    title = candidate.title,
                    artist = candidate.artist,
                )
            )
        }
        return items
    }

    // ------------------------------------------------------------ undo codec
    // Simple line format, Base64 makes paths with tabs/newlines safe.

    fun encodeUndo(entries: List<UndoEntry>): String = entries.joinToString("\n") { e ->
        listOf(
            e.songId.toString(),
            e.timestamp.toString(),
            b64(e.oldPath),
            b64(e.newPath),
            b64(e.oldName),
            b64(e.newName),
        ).joinToString("\t")
    }

    fun decodeUndo(raw: String): List<UndoEntry> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            val p = line.split("\t")
            if (p.size != 6) return@mapNotNull null
            val id = p[0].toLongOrNull() ?: return@mapNotNull null
            val ts = p[1].toLongOrNull() ?: return@mapNotNull null
            UndoEntry(id, unb64(p[2]), unb64(p[3]), unb64(p[4]), unb64(p[5]), ts)
        }.toList()
    }

    private fun b64(text: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray(Charsets.UTF_8))

    private fun unb64(text: String): String =
        try {
            String(Base64.getUrlDecoder().decode(text), Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
}
