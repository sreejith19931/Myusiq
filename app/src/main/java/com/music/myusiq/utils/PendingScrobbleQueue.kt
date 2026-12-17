package com.music.myusiq.utils

/** One failed scrobble kept for a later retry. Pure data, no Android types. */
data class PendingScrobble(
    val provider: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val timestampSec: Long,
)

/** Encodes the pending scrobble list for SharedPreferences. */
object PendingScrobbleQueue {
    const val MAX_ENTRIES = 500

    fun add(existing: List<PendingScrobble>, entry: PendingScrobble): List<PendingScrobble> {
        val merged = existing + entry
        return if (merged.size > MAX_ENTRIES) merged.takeLast(MAX_ENTRIES) else merged
    }

    fun encode(list: List<PendingScrobble>): String =
        list.joinToString("\n") { item ->
            listOf(
                item.provider,
                item.timestampSec.toString(),
                item.durationMs.toString(),
                item.title,
                item.artist,
                item.album,
            ).joinToString("\t") { escape(it) }
        }

    fun decode(raw: String): List<PendingScrobble> {
        if (raw.isBlank()) return emptyList()
        val out = mutableListOf<PendingScrobble>()
        for (line in raw.split('\n')) {
            val parts = splitTabs(line)
            if (parts.size < 6) continue
            val timestamp = parts[1].toLongOrNull() ?: continue
            val duration = parts[2].toLongOrNull() ?: 0L
            if (parts[0].isBlank() || parts[3].isBlank() || parts[4].isBlank()) continue
            out.add(PendingScrobble(parts[0], parts[3], parts[4], parts[5], duration, timestamp))
        }
        return out
    }

    private fun escape(text: String): String = buildString {
        text.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                else -> append(ch)
            }
        }
    }

    private fun splitTabs(line: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var escaped = false
        for (ch in line) {
            when {
                escaped -> {
                    current.append(
                        when (ch) {
                            't' -> '\t'
                            'n' -> '\n'
                            else -> ch
                        }
                    )
                    escaped = false
                }
                ch == '\\' -> escaped = true
                ch == '\t' -> {
                    out.add(current.toString())
                    current.setLength(0)
                }
                else -> current.append(ch)
            }
        }
        out.add(current.toString())
        return out
    }
}
