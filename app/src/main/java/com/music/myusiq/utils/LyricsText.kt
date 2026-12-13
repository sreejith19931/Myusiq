package com.music.myusiq.utils

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Reads a lyric file with the right character set.
 *
 * `readText()` guessed UTF-8, so an old Windows-1252 or Shift-JIS lyric showed
 * a page of `�` with no way for the user to fix it. A byte-order mark is
 * trusted first, then a real UTF-8 check, then the system character set.
 */
object LyricsText {

    fun decode(bytes: ByteArray, fallback: Charset = Charset.defaultCharset()): String {
        val bom = bomCharset(bytes)
        if (bom != null) {
            val start = if (bom == Charsets.UTF_32LE || bom == Charsets.UTF_32BE) 4 else bomLength(bom)
            return String(bytes, start, (bytes.size - start).coerceAtLeast(0), bom)
        }
        if (isValidUtf8(bytes)) return String(bytes, Charsets.UTF_8)
        return String(bytes, fallback)
    }

    fun read(file: File): String = decode(file.readBytes())

    private fun bomCharset(bytes: ByteArray): Charset? = when {
        bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
            Charsets.UTF_8
        bytes.size >= 4 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() &&
            bytes[2] == 0x00.toByte() && bytes[3] == 0x00.toByte() -> Charsets.UTF_32LE
        bytes.size >= 4 && bytes[0] == 0x00.toByte() && bytes[1] == 0x00.toByte() &&
            bytes[2] == 0xFE.toByte() && bytes[3] == 0xFF.toByte() -> Charsets.UTF_32BE
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE
        else -> null
    }

    private fun bomLength(charset: Charset): Int = when (charset) {
        Charsets.UTF_8 -> 3
        else -> 2
    }

    private fun isValidUtf8(bytes: ByteArray): Boolean = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
        true
    } catch (e: CharacterCodingException) {
        false
    }
}
