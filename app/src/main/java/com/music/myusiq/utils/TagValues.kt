package com.music.myusiq.utils

/**
 * Pure helpers for the richer tag fields. Multi-value tags are stored as one
 * string with "; " between the names (a literal ";" or "\" inside a value is
 * escaped as "\;" / "\\"), and numbers can arrive as "3/12".
 */
object TagValues {

    /** "3/12" → 3, "03" → 3, blank or junk → 0. Never negative. */
    fun parseNumber(raw: String?): Int {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return 0
        val head = text.substringBefore('/').trim()
        val value = head.toIntOrNull()
            ?: head.takeWhile { it.isDigit() }.toIntOrNull()
            ?: 0
        return value.coerceAtLeast(0)
    }

    /**
     * Splits a multi-value string on ";" only. A backslash escapes the next
     * character, so a value that itself contains ";" or "\" can be stored and
     * read back unchanged. Trims and drops repeats.
     */
    fun splitMulti(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                current.append(raw[i + 1])
                i += 2
                continue
            }
            if (c == ';') {
                parts.add(current.toString())
                current.setLength(0)
            } else {
                current.append(c)
            }
            i++
        }
        parts.add(current.toString())
        return parts
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
    }

    fun joinMulti(values: List<String>): String =
        values.map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .joinToString("; ") { value ->
                value.replace("\\", "\\\\").replace(";", "\\;")
            }

    /** Every value in [values] except the one that matches [primary]. */
    fun extras(values: List<String>, primary: String): String {
        val cleanPrimary = primary.trim()
        return joinMulti(
            values.filter { !it.trim().equals(cleanPrimary, ignoreCase = true) },
        )
    }

    /** Primary value first, then the stored extras. */
    fun allValues(primary: String, extra: String): List<String> {
        val out = mutableListOf<String>()
        val p = primary.trim()
        if (p.isNotEmpty()) out.add(p)
        splitMulti(extra).forEach { value ->
            if (out.none { it.equals(value, ignoreCase = true) }) out.add(value)
        }
        return out
    }
}
