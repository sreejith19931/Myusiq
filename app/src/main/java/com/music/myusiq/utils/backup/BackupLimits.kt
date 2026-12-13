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

    /** The user pressed Cancel while the file was being read or written. */
    class CancelledException : Exception("Cancelled by the user")

    /**
     * Reads the whole stream.
     *
     * [total] is the size the picker reported, when it did. [onProgress] gets a
     * fraction from 0 to 1 so the screen can show a real bar instead of a
     * spinner that says nothing. [shouldContinue] is checked between chunks so
     * Cancel stops the read instead of running to the end.
     */
    fun readAll(
        input: InputStream,
        max: Long = MAX_BYTES,
        total: Long? = null,
        onProgress: ((Float) -> Unit)? = null,
        shouldContinue: () -> Boolean = { true },
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var readTotal = 0L
        val expected = total?.takeIf { it > 0L }
        onProgress?.invoke(0f)
        while (true) {
            if (!shouldContinue()) throw CancelledException()
            val read = input.read(buffer)
            if (read < 0) break
            readTotal += read
            if (readTotal > max) throw TooLargeException(max)
            out.write(buffer, 0, read)
            if (expected != null) {
                onProgress?.invoke((readTotal.toFloat() / expected).coerceIn(0f, 1f))
            }
        }
        onProgress?.invoke(1f)
        return out.toByteArray()
    }
}
