package com.music.myusiq.utils.backup

import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Reads a restore file with a size cap.
 *
 * The restore used to read the whole stream into memory, so picking a video by
 * mistake ended the app with an out-of-memory error instead of a message.
 */
object BackupLimits {

    /** 32 MB is far above a real backup and far below a video or a music file. */
    const val MAX_BYTES: Long = 32L * 1024 * 1024

    class TooLargeException(val limit: Long) :
        Exception("The file is larger than ${limit / (1024 * 1024)} MB")

    fun readAll(input: InputStream, max: Long = MAX_BYTES): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > max) throw TooLargeException(max)
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
