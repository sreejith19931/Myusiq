package com.music.myusiq.utils

/**
 * Builds the JSON file shared by the Equalizer export button. Jetpack's
 * Map.toString wrote `{0=100}`, which is not JSON and no reader could open it.
 */
object EqualizerPresetJson {

    fun build(
        profileName: String,
        bands: Map<Int, Short>,
        bassBoost: Int,
        virtualizer: Int,
    ): String {
        val bandsJson = bands.toSortedMap().entries.joinToString(separator = ",", prefix = "{", postfix = "}") { (index, level) ->
            "\"${escape(index.toString())}\":${level.toInt()}"
        }
        return "{\"profile\":\"${escape(profileName)}\",\"bands\":$bandsJson," +
            "\"bassBoost\":$bassBoost,\"virtualizer\":$virtualizer}"
    }

    private fun escape(value: String): String {
        val out = StringBuilder(value.length)
        for (ch in value) {
            when (ch) {
                '\\' -> out.append("\\\\")
                '"' -> out.append("\\\"")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        out.append(String.format(java.util.Locale.US, "\\u%04x", ch.code))
                    } else {
                        out.append(ch)
                    }
                }
            }
        }
        return out.toString()
    }
}
