package com.music.myusiq.utils

/** Label shown on the player's equalizer button. */
object EqPlayerLabel {

    /**
     * The active preset when the equalizer is on, or [offText] when it is off
     * or no preset name is known. Turning the equalizer off keeps the preset.
     */
    fun text(enabled: Boolean, preset: String, offText: String): String {
        val name = preset.trim()
        return if (!enabled || name.isEmpty()) offText else name
    }
}
