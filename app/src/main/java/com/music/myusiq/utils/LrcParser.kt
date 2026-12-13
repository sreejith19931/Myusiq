package com.music.myusiq.utils

/**
 * One timed word inside a line, as character offsets into [LrcLine.text].
 *
 * Enhanced LRC writes the time of every word as `<mm:ss.xx>` in front of it.
 * Offsets, not text, so the highlight needs no second string and no per-frame
 * allocation: the plain line is what the player draws.
 */
data class LrcWord(val timeMs: Long, val start: Int, val end: Int)

/**
 * One lyric line, with its start time in milliseconds, or -1 for plain text.
 * [words] is empty unless the line carries `<mm:ss.xx>` word tags.
 */
data class LrcLine(val timeMs: Long, val text: String, val words: List<LrcWord> = emptyList())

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

    /** A word stamp inside a line: `<mm:ss>`, `<mm:ss.xx>` or `<mm:ss.xxx>`. */
    private val WORD_STAMP = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")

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
            // The word stamps never show as text, whatever the line shape.
            val worded = splitWords(text, offsetMs)
            if (stamps.size == 1) {
                lines.add(LrcLine(timeOf(stamps[0], offsetMs), worded.text, worded.words))
            } else {
                // Word stamps belong to the stamp they follow. A line with two
                // stamps (a repeated chorus) would show the words of the first
                // copy on the second one, so it keeps line-level timing.
                stamps.forEach { stamp ->
                    lines.add(LrcLine(timeOf(stamp, offsetMs), worded.text))
                }
            }
        }
        return lines.sortedBy { it.timeMs }
    }

    private class WordedText(val text: String, val words: List<LrcWord>)

    /**
     * Takes the `<mm:ss.xx>` tags out of [text] and records where each word
     * sits in the plain line it leaves behind.
     */
    private fun splitWords(text: String, offsetMs: Long): WordedText {
        val matches = WORD_STAMP.findAll(text).toList()
        if (matches.isEmpty()) return WordedText(text, emptyList())

        val builder = StringBuilder(text.length)
        val words = ArrayList<LrcWord>(matches.size)
        var cursor = 0
        matches.forEachIndexed { index, match ->
            builder.append(text, cursor, match.range.first)
            val chunkEnd = if (index + 1 < matches.size) matches[index + 1].range.first else text.length
            val chunkStart = builder.length
            builder.append(text, match.range.last + 1, chunkEnd)

            // The spaces around a word belong to the layout, not to the word:
            // the offsets cover the visible characters only.
            val chunk = text.substring(match.range.last + 1, chunkEnd)
            val firstChar = chunkStart + (chunk.length - chunk.trimStart().length)
            val lastChar = chunkStart + chunk.trimEnd().length
            if (lastChar > firstChar) {
                words.add(LrcWord(timeOf(match, offsetMs), firstChar, lastChar))
            }
            cursor = chunkEnd
        }
        builder.append(text, cursor, text.length)
        return WordedText(builder.toString(), words)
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
