package com.music.myusiq.utils

/** One lyric line, with its start time in milliseconds, or -1 for plain text. */
data class LrcLine(val timeMs: Long, val text: String)

/**
 * Reads an `.lrc` file.
 *
 * Found in the wild: `[mm:ss]`, `[mm:ss.xx]` and `[mm:ss.xxx]` stamps, two or
 * more stamps on the same line (a repeated chorus), and an `[offset:]` tag that
 * moves every line. The player used to match `[mm:ss.xx]` only, so a plain
 * `[00:12]` line showed its raw stamp in the lyric and a repeated line lost its
 * second copy.
 */
object LrcParser {

    private val STAMP = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")

    private val OFFSET = Regex("""\[offset:\s*([+-]?\d+)]""", RegexOption.IGNORE_CASE)

    /** Tags that carry no lyric text, so they never become a line. */
    private val METADATA = Regex(
        """^\[(ar|ti|al|au|by|re|ve|length|offset|tool|encoding):.*]$""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(raw: String): List<LrcLine> {
        if (raw.isBlank()) return emptyList()
        val offsetMs = OFFSET.find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val lines = mutableListOf<LrcLine>()

        raw.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            val stamps = STAMP.findAll(line).toList()
            if (stamps.isEmpty()) {
                if (!METADATA.matches(line)) lines.add(LrcLine(-1, line))
                return@forEach
            }
            val text = line.substring(stamps.last().range.last + 1).trim()
            stamps.forEach { stamp ->
                lines.add(LrcLine(timeOf(stamp, offsetMs), text))
            }
        }
        return lines.sortedBy { it.timeMs }
    }

    private fun timeOf(stamp: MatchResult, offsetMs: Long): Long {
        val minutes = stamp.groupValues[1].toLong()
        val seconds = stamp.groupValues[2].toLong()
        val fraction = stamp.groupValues[3]
        val millis = when (fraction.length) {
            0 -> 0L
            1 -> fraction.toLong() * 100
            2 -> fraction.toLong() * 10
            else -> fraction.toLong()
        }
        return ((minutes * 60 + seconds) * 1000 + millis + offsetMs).coerceAtLeast(0L)
    }
}
