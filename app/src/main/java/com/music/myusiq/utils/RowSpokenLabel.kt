package com.music.myusiq.utils

/**
 * What a track row says to a screen reader: the title, the artist and the
 * row's state. A ticked row and the playing row used to sound the same as any
 * other row.
 */
object RowSpokenLabel {

    fun of(
        title: String,
        artist: String,
        playing: Boolean,
        selected: Boolean,
        playingLabel: String,
        selectedLabel: String,
    ): String {
        val parts = mutableListOf<String>()
        if (title.isNotBlank()) parts += title.trim()
        if (artist.isNotBlank()) parts += artist.trim()
        if (playing) parts += playingLabel
        if (selected) parts += selectedLabel
        return parts.joinToString(", ")
    }
}
