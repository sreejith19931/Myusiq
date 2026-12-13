package com.music.myusiq.ui.viewmodels

/**
 * What the player page must keep when the phone turns: which face is shown, the
 * lyric offset, the transliteration and the remaining-time toggle.
 *
 * The view model holds one of these, so a rotation cannot lose it. The saved
 * Bundle is only the fallback for a process restart. Plain text, so a unit test
 * covers it without a device.
 */
data class PlayerUiState(
    val lyricsFace: Boolean = false,
    val offsetMs: Long = 0L,
    val transliterated: Boolean = false,
    val remainingTime: Boolean = false,
) {
    fun encode(): String = listOf(
        if (lyricsFace) "1" else "0",
        offsetMs.toString(),
        if (transliterated) "1" else "0",
        if (remainingTime) "1" else "0",
    ).joinToString(SEPARATOR)

    companion object {
        private const val SEPARATOR = "|"

        val EMPTY = PlayerUiState()

        fun decode(raw: String?): PlayerUiState {
            if (raw.isNullOrBlank()) return EMPTY
            val parts = raw.split(SEPARATOR)
            if (parts.size < 4) return EMPTY
            return PlayerUiState(
                lyricsFace = parts[0] == "1",
                offsetMs = parts[1].toLongOrNull() ?: 0L,
                transliterated = parts[2] == "1",
                remainingTime = parts[3] == "1",
            )
        }
    }
}
