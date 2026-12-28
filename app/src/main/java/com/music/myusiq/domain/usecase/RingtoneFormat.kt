package com.music.myusiq.domain.usecase

/**
 * Pure rules for copying a track into the device's ringtone collection.
 *
 * The source extension is preserved (a FLAC track is never stored with an MP3
 * MIME type or name), the MIME type matches the container, and the MediaStore
 * display name always ends with the real extension exactly once.
 */
object RingtoneFormat {

    fun normalizeExtension(raw: String): String =
        raw.trim().removePrefix(".").lowercase().ifBlank { "mp3" }

    fun mimeType(extension: String): String = when (normalizeExtension(extension)) {
        "flac" -> "audio/flac"
        "m4a", "mp4", "aac" -> "audio/mp4"
        "ogg", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        "wma" -> "audio/x-ms-wma"
        else -> "audio/mpeg"
    }

    fun displayName(title: String, fallbackBaseName: String, extension: String): String {
        val ext = normalizeExtension(extension)
        val sanitized = title.replace(Regex("""[\/:*?"<>|]"""), "_").trim()
        val baseName = sanitized.ifBlank { fallbackBaseName.trim() }.ifBlank { "ringtone" }
        return if (baseName.endsWith(".$ext", ignoreCase = true)) {
            // Keep the title but normalise the existing extension suffix.
            baseName.dropLast(ext.length + 1) + ".$ext"
        } else {
            "$baseName.$ext"
        }
    }
}
