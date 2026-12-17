package com.music.myusiq.utils

import java.util.Locale

/**
 * Pure line editing helpers for the LRC editor, so line stamps can be set at
 * the cursor and edited line by line without a device test.
 */
object LyricEditorOps {

    private val STAMP = Regex("""^\s*\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?]\s*""")

    /** "[mm:ss.cc]" for [ms], clamped at zero. Independent of the phone locale. */
    fun formatTimestamp(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val minutes = safe / 60_000L
        val seconds = (safe / 1000L) % 60L
        val hundredths = (safe % 1000L) / 10L
        return String.format(Locale.US, "[%02d:%02d.%02d]", minutes, seconds, hundredths)
    }

    /** Text of one line with any leading LRC timestamp removed. */
    fun stripTimestamp(line: String): String = STAMP.replaceFirst(line, "").trim()

    /** Zero-based line index that holds [selection] in [text]. */
    fun lineIndexAt(text: String, selection: Int): Int {
        val safe = selection.coerceIn(0, text.length)
        var index = 0
        for (i in 0 until safe) if (text[i] == '\n') index++
        return index
    }

    /** Character offset where line [index] starts in [text]. */
    fun lineStartOffset(text: String, index: Int): Int {
        if (index <= 0) return 0
        var seen = 0
        for (i in text.indices) {
            if (text[i] == '\n') {
                seen++
                if (seen == index) return i + 1
            }
        }
        return text.length
    }

    /**
     * Stamps line [index] with [ms]. An existing timestamp on that line is
     * replaced, so re-stamping a line never stacks two timestamps.
     */
    fun stampLine(text: String, index: Int, ms: Long): String {
        val lines = text.split("\n").toMutableList()
        if (index !in lines.indices) return text
        lines[index] = formatTimestamp(ms) + " " + stripTimestamp(lines[index])
        return lines.joinToString("\n")
    }

    /** Removes the timestamp from line [index], leaving plain text. */
    fun clearLineTimestamp(text: String, index: Int): String {
        val lines = text.split("\n").toMutableList()
        if (index !in lines.indices) return text
        lines[index] = stripTimestamp(lines[index])
        return lines.joinToString("\n")
    }

    /** True when the line starts with a timestamp. */
    fun hasTimestamp(line: String): Boolean = STAMP.containsMatchIn(line)
}
