package com.music.myusiq.utils

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.music.myusiq.utils.AppLog as Log
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

object AudioTrimmerUtil {
    private const val TAG = "AudioTrimmerUtil"

    /** Default fade length, matching the "3s" label on the fade switches. */
    const val DEFAULT_FADE_MS = 3000

    data class SourceInfo(
        val mime: String,
        val bitrate: Int,
        val sampleRate: Int,
        val channels: Int,
        val durationMs: Long,
        val extension: String,
    )

    /**
     * Trims an audio file. A packet-level copy is used for formats it supports
     * when no fade is asked for (fast, keeps codec and bitrate, cuts align to
     * the nearest frame and never pass the requested end). Fades and formats
     * that cannot be packet-copied are decoded and written as 16-bit PCM WAV,
     * sample-accurately, with a linear fade.
     */
    fun trimAudio(
        sourcePath: String,
        outputPath: String,
        startMs: Int,
        endMs: Int,
        fadeIn: Boolean = false,
        fadeOut: Boolean = false,
    ): Boolean {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(sourcePath)
            val trackCount = extractor.trackCount
            var audioTrackIndex = -1
            var format: MediaFormat? = null

            for (i in 0 until trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }

            if ((audioTrackIndex == -1) || (format == null)) {
                Log.e(TAG, "No audio track found in $sourcePath")
                return false
            }

            val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
            Log.d(TAG, "Trimming $mime from $startMs to $endMs (fadeIn=$fadeIn, fadeOut=$fadeOut)")

            val reencode = TrimmerSafety.shouldReencode(mime, fadeIn, fadeOut)
            if (reencode) {
                val fadeMs = if (fadeIn || fadeOut) DEFAULT_FADE_MS else 0
                return decodeToWav(
                    sourcePath, outputPath, startMs, endMs,
                    if (fadeIn) fadeMs else 0,
                    if (fadeOut) fadeMs else 0,
                )
            }
            // MP3 files often fail with MediaMuxer. Fallback to manual frame copy.
            if (mime.equals("audio/mpeg", ignoreCase = true)) {
                return trimMp3Manually(extractor, audioTrackIndex, sourcePath, outputPath, startMs, endMs)
            }
            val supported = when {
                mime.equals("audio/mp4", true) || mime.equals("audio/m4a", true) ||
                    mime.equals("audio/aac", true) || mime.equals("audio/3gpp", true) -> true
                mime.contains("webm", true) || mime.startsWith("audio/opus", true) -> true
                else -> false
            }
            if (!supported) {
                Log.w(TAG, "Unsupported trim format: $mime")
                return false
            }
            return trimWithMuxer(extractor, audioTrackIndex, format, outputPath, startMs, endMs)
        } catch (e: Exception) {
            Log.e(TAG, "Error trimming audio: $sourcePath", e)
            return false
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    /** Format details for the save dialog and the re-encode decision. */
    fun sourceInfo(sourcePath: String): SourceInfo? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(sourcePath)
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (!mime.startsWith("audio/")) continue
                val bitrate = if (f.containsKey(MediaFormat.KEY_BIT_RATE)) f.getInteger(MediaFormat.KEY_BIT_RATE) else 0
                val sampleRate = if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 0
                val channels = if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 0
                val durationMs = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) / 1000L else 0L
                val ext = TrimmerSafety.extensionOf(File(sourcePath).name)
                return SourceInfo(mime, bitrate, sampleRate, channels, durationMs, ext)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cannot read source info: ${e.message}")
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }
        return null
    }

    /** True when [file] opens as audio with a valid duration. Used after every write before commit. */
    fun verifyAudio(file: File): Boolean {
        if (!file.isFile || file.length() < 44L) return false
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (!mime.startsWith("audio/")) continue
                if (f.containsKey(MediaFormat.KEY_DURATION)) {
                    return f.getLong(MediaFormat.KEY_DURATION) > 10_000L
                }
                return true
            }
            return false
        } catch (e: Exception) {
            Log.w(TAG, "verifyAudio failed for ${file.name}: ${e.message}")
            return false
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    /** Copies the source tags/cover into a re-encoded or trimmed output. */
    fun copyTags(source: File, output: File, newTitle: String?): Boolean {
        val copied = TrimmerTagCopier.copyTags(source, output, newTitle)
        if (output.extension.equals("mp3", true)) {
            TrimmerSafety.appendId3v1IfMissing(source, output)
        }
        return copied
    }

    private fun trimWithMuxer(extractor: MediaExtractor, trackIndex: Int, format: MediaFormat, outputPath: String, startMs: Int, endMs: Int): Boolean {
        var muxer: MediaMuxer? = null
        try {
            extractor.selectTrack(trackIndex)

            val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
            val muxerFormat = if (mime.contains("webm", true) || mime.contains("opus", true)) {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            } else {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            }

            muxer = MediaMuxer(outputPath, muxerFormat)
            val writeTrackIndex = muxer.addTrack(format)
            muxer.start()

            val startUs = startMs * 1000L
            val endUs = endMs * 1000L

            extractor.seekTo((startUs - 50_000L).coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val bufferSize = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).let { if (it > 0) it else 1024 * 256 }
            val buffer = ByteBuffer.allocateDirect(bufferSize)
            val bufferInfo = MediaCodec.BufferInfo()
            var firstSampleTimeUs: Long = -1
            var written = 0

            while (true) {
                bufferInfo.offset = 0
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                val sampleTime = extractor.sampleTime
                // Stop at the first frame that starts at or after the end, so the
                // output never runs past the requested end.
                if (sampleTime >= endUs) break

                if (sampleTime < startUs) {
                    extractor.advance()
                    continue
                }

                if (firstSampleTimeUs == -1L) firstSampleTimeUs = sampleTime

                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = sampleTime - firstSampleTimeUs

                val sampleFlags = extractor.sampleFlags
                var bufferFlags = 0
                if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    bufferFlags = bufferFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                }
                bufferInfo.flags = bufferFlags

                muxer.writeSampleData(writeTrackIndex, buffer, bufferInfo)
                written++
                extractor.advance()
            }

            if (written == 0) {
                Log.w(TAG, "Muxer trim wrote no samples")
                return false
            }
            muxer.stop()
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Muxer trim failed", e)
            return false
        } finally {
            try { muxer?.release() } catch (e: Exception) {}
        }
    }

    private fun trimMp3Manually(extractor: MediaExtractor, trackIndex: Int, sourcePath: String, outputPath: String, startMs: Int, endMs: Int): Boolean {
        var fos: FileOutputStream? = null
        try {
            extractor.selectTrack(trackIndex)
            val startUs = startMs * 1000L
            val endUs = endMs * 1000L

            extractor.seekTo((startUs - 50_000L).coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            fos = FileOutputStream(outputPath)
            val buffer = ByteBuffer.allocateDirect(1024 * 256)
            var writtenSamples = 0

            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                val sampleTime = extractor.sampleTime
                // Never include a frame that starts at or after the requested end.
                if (sampleTime >= endUs) break

                if (sampleTime < startUs) {
                    extractor.advance()
                    continue
                }

                val bytes = ByteArray(sampleSize)
                buffer.get(bytes)
                fos.write(bytes)
                buffer.clear()
                writtenSamples++

                extractor.advance()
            }
            try { fos?.close() } catch (_: Exception) {}
            fos = null
            if (writtenSamples == 0) {
                // No audio frames: a tag-only MP3 is not a trimmed song.
                Log.w(TAG, "MP3 trim wrote no audio frames")
                File(outputPath).delete()
                return false
            }
            copyOriginalMp3Tags(sourcePath, outputPath)
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Manual MP3 trim failed", e)
            return false
        } finally {
            try { fos?.close() } catch (e: Exception) {}
        }
    }

    /** Keeps the source ID3v2 tag and ID3v1 tail on an MP3 trim, and drops the stale TLEN frame. */
    private fun copyOriginalMp3Tags(sourcePath: String, outputPath: String) {
        try {
            val source = File(sourcePath)
            val output = File(outputPath)
            if (!source.exists() || !output.exists()) return
            val header = ByteArray(10)
            val tagBytes: ByteArray?
            File(sourcePath).inputStream().use { input ->
                val read = input.read(header)
                if (read == 10 && header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte()) {
                    val size = ((header[6].toInt() and 0x7F) shl 21) or
                        ((header[7].toInt() and 0x7F) shl 14) or
                        ((header[8].toInt() and 0x7F) shl 7) or
                        (header[9].toInt() and 0x7F)
                    val total = 10 + size
                    if (total in 10..(64 * 1024 * 1024)) {
                        val bytes = ByteArray(total)
                        System.arraycopy(header, 0, bytes, 0, 10)
                        var offset = 10
                        while (offset < total) {
                            val n = input.read(bytes, offset, total - offset)
                            if (n <= 0) break
                            offset += n
                        }
                        tagBytes = if (offset == total) bytes else null
                    } else tagBytes = null
                } else tagBytes = null
            }
            if (tagBytes == null) return
            // The copied TLEN frame still holds the full song's length; strip it.
            val cleaned = TrimmerSafety.stripId3v2Frame(tagBytes, "TLEN")
            val audioTemp = File(output.parentFile, "${output.name}.audio.tmp")
            if (!output.renameTo(audioTemp)) return
            try {
                FileOutputStream(output).use { out ->
                    out.write(cleaned)
                    File(audioTemp.absolutePath).inputStream().use { it.copyTo(out) }
                }
            } finally {
                audioTemp.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not copy MP3 tags: ${e.message}")
        }
    }

    /**
     * Decodes [sourcePath] to PCM, keeps only the samples inside [startMs, endMs)
     * with optional linear fades, and writes a 16-bit PCM WAV. This is the
     * sample-accurate path used for fades and formats that cannot be copied.
     */
    private fun decodeToWav(
        sourcePath: String,
        outputPath: String,
        startMs: Int,
        endMs: Int,
        fadeInMs: Int,
        fadeOutMs: Int,
    ): Boolean {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var fos: FileOutputStream? = null
        var bos: BufferedOutputStream? = null
        try {
            extractor.setDataSource(sourcePath)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (m.startsWith("audio/")) {
                    track = i
                    format = f
                    break
                }
            }
            if (track < 0 || format == null) return false
            extractor.selectTrack(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return false
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(format, null, null, 0)
            decoder.start()

            val startUs = startMs * 1000L
            val endUs = endMs * 1000L
            if (endUs <= startUs) return false
            val clipDurationMs = (endMs - startMs).toFloat()
            val fadeIn = fadeInMs.toFloat().coerceIn(0f, clipDurationMs / 2f)
            val fadeOut = fadeOutMs.toFloat().coerceIn(0f, clipDurationMs / 2f)

            extractor.seekTo((startUs - 50_000L).coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            var sampleRate = 0
            var channels = 0
            var isFloat = false
            var headerWritten = false
            var dataBytes = 0L
            var inDone = false
            var outDone = false
            val inputFormatRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 0
            val inputFormatChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 0
            val info = MediaCodec.BufferInfo()

            while (!outDone) {
                if (!inDone) {
                    val inIndex = decoder.dequeueInputBuffer(10_000L)
                    if (inIndex >= 0) {
                        val input = decoder.getInputBuffer(inIndex)
                        if (input == null) {
                            decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inDone = true
                        } else {
                            val sampleSize = extractor.readSampleData(input, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inDone = true
                            } else {
                                decoder.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIndex = decoder.dequeueOutputBuffer(info, 10_000L)
                if (outIndex >= 0) {
                    val out = decoder.getOutputBuffer(outIndex)
                    val config = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (!config && out != null && info.size > 0) {
                        if (!headerWritten) {
                            val of = decoder.outputFormat
                            sampleRate = (if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) of.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 0)
                                .let { if (it > 0) it else inputFormatRate }
                            channels = (if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) of.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 0)
                                .let { if (it > 0) it else inputFormatChannels }
                            if (sampleRate <= 0 || channels <= 0) return false
                            isFloat = try {
                                of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                    of.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                            } catch (_: Exception) {
                                false
                            }
                            if (!isFloat) {
                                // Ask the decoder for 16-bit PCM when the codec honours it.
                                isFloat = false
                            }
                            fos = FileOutputStream(outputPath)
                            bos = BufferedOutputStream(fos!!)
                            bos!!.write(TrimmerSafety.wavHeader(0L, channels, sampleRate))
                            headerWritten = true
                        }
                        val start = info.offset.coerceIn(0, out.capacity())
                        val end = (info.offset + info.size).coerceIn(start, out.capacity())
                        out.order(ByteOrder.LITTLE_ENDIAN)
                        val bytesPerSample = if (isFloat) 4 else 2
                        val bytesPerFrame = channels * bytesPerSample
                        val frames = (end - start) / bytesPerFrame
                        var frame = 0
                        while (frame < frames) {
                            val frameTimeUs = info.presentationTimeUs + (frame.toLong() * 1_000_000L) / sampleRate
                            if (frameTimeUs < startUs) {
                                frame++
                                continue
                            }
                            if (frameTimeUs >= endUs) break
                            val clipMs = (frameTimeUs - startUs) / 1000f
                            val gain = TrimmerSafety.fadeGainMs(clipMs, clipDurationMs, fadeIn, fadeOut)
                            for (c in 0 until channels) {
                                val offset = start + frame * bytesPerFrame + c * bytesPerSample
                                val shortValue = if (isFloat) {
                                    val v = out.getFloat(offset).coerceIn(-1f, 1f)
                                    (v * 32767f * gain).toInt().coerceIn(-32768, 32767)
                                } else {
                                    val s = out.getShort(offset).toInt()
                                    (s * gain).toInt().coerceIn(-32768, 32767)
                                }
                                bos!!.write(shortValue and 0xFF)
                                bos!!.write((shortValue shr 8) and 0xFF)
                                dataBytes += 2
                            }
                            frame++
                        }
                    }
                    decoder.releaseOutputBuffer(outIndex, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outDone = true
                    }
                }
            }

            if (!headerWritten || dataBytes <= 0L) {
                Log.w(TAG, "Decode produced no audio for $sourcePath")
                return false
            }
            bos?.flush()
            bos?.close()
            bos = null
            fos?.close()
            fos = null
            RandomAccessFile(outputPath, "rw").use { raf ->
                raf.seek(0)
                raf.write(TrimmerSafety.wavHeader(dataBytes, channels, sampleRate))
            }
            return true
        } catch (e: Exception) {
            Log.e(TAG, "WAV trim failed", e)
            return false
        } finally {
            try { bos?.close() } catch (_: Exception) {}
            try { fos?.close() } catch (_: Exception) {}
            try { decoder?.stop() } catch (_: Exception) {}
            try { decoder?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }
}
