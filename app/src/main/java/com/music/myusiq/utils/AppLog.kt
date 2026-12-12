package com.music.myusiq.utils

import android.util.Log as AndroidLog
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * The app's own log buffer: the last [MAX_ENTRIES] lines, kept in memory so the
 * bug report screen can show them. Every call also goes to the system log, so
 * Logcat looks the same. Nothing is written to disk and nothing is sent.
 *
 * App code calls this class as `Log`, through the import alias used across the
 * project; the API mirrors android.util.Log on purpose.
 */
object AppLog {

    const val MAX_ENTRIES = 300

    // Same values as android.util.Log, for code that passes a priority.
    const val VERBOSE = AndroidLog.VERBOSE
    const val DEBUG = AndroidLog.DEBUG
    const val INFO = AndroidLog.INFO
    const val WARN = AndroidLog.WARN
    const val ERROR = AndroidLog.ERROR
    const val ASSERT = AndroidLog.ASSERT

    private const val TAG_FALLBACK = "Myusiq"
    private const val MAX_MESSAGE_CHARS = 1500
    private const val MAX_STACK_LINES = 40

    private val entries = ArrayDeque<String>()
    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun v(tag: String?, message: String?): Int = record('V', tag, message, null) { call(VERBOSE, tag, message, null) }
    fun v(tag: String?, message: String?, error: Throwable?): Int = record('V', tag, message, error) { call(VERBOSE, tag, message, error) }

    fun d(tag: String?, message: String?): Int = record('D', tag, message, null) { call(DEBUG, tag, message, null) }
    fun d(tag: String?, message: String?, error: Throwable?): Int = record('D', tag, message, error) { call(DEBUG, tag, message, error) }

    fun i(tag: String?, message: String?): Int = record('I', tag, message, null) { call(INFO, tag, message, null) }
    fun i(tag: String?, message: String?, error: Throwable?): Int = record('I', tag, message, error) { call(INFO, tag, message, error) }

    fun w(tag: String?, message: String?): Int = record('W', tag, message, null) { call(WARN, tag, message, null) }
    fun w(tag: String?, message: String?, error: Throwable?): Int = record('W', tag, message, error) { call(WARN, tag, message, error) }
    fun w(tag: String?, error: Throwable?): Int = record('W', tag, null, error) { call(WARN, tag, null, error) }

    fun e(tag: String?, message: String?): Int = record('E', tag, message, null) { call(ERROR, tag, message, null) }
    fun e(tag: String?, message: String?, error: Throwable?): Int = record('E', tag, message, error) { call(ERROR, tag, message, error) }

    fun wtf(tag: String?, message: String?): Int = record('F', tag, message, null) { call(ASSERT, tag, message, null) }
    fun wtf(tag: String?, message: String?, error: Throwable?): Int = record('F', tag, message, error) { call(ASSERT, tag, message, error) }
    fun wtf(tag: String?, error: Throwable?): Int = record('F', tag, null, error) { call(ASSERT, tag, null, error) }

    fun println(priority: Int, tag: String?, message: String?): Int = record('L', tag, message, null) {
        AndroidLog.println(priority, tag ?: TAG_FALLBACK, message ?: "")
    }

    fun isLoggable(tag: String?, level: Int): Boolean = AndroidLog.isLoggable(tag ?: TAG_FALLBACK, level)

    fun getStackTraceString(error: Throwable?): String =
        if (error == null) "" else AndroidLog.getStackTraceString(error)

    /** The buffered lines, oldest first. */
    fun snapshot(): String = synchronized(entries) { entries.joinToString("\n") }

    /** How many lines are buffered now. */
    fun lineCount(): Int = synchronized(entries) { entries.size }

    fun clear() {
        synchronized(entries) { entries.clear() }
    }

    /** The framework needs non-null values; a null tag or message must not crash. */
    private fun call(priority: Int, tag: String?, message: String?, error: Throwable?): Int {
        val safeTag = tag ?: TAG_FALLBACK
        val safeMessage = message ?: ""
        return when (priority) {
            VERBOSE -> if (error == null) AndroidLog.v(safeTag, safeMessage) else AndroidLog.v(safeTag, safeMessage, error)
            DEBUG -> if (error == null) AndroidLog.d(safeTag, safeMessage) else AndroidLog.d(safeTag, safeMessage, error)
            INFO -> if (error == null) AndroidLog.i(safeTag, safeMessage) else AndroidLog.i(safeTag, safeMessage, error)
            WARN -> if (error == null) AndroidLog.w(safeTag, safeMessage) else AndroidLog.w(safeTag, safeMessage, error)
            ERROR -> if (error == null) AndroidLog.e(safeTag, safeMessage) else AndroidLog.e(safeTag, safeMessage, error)
            else -> if (error == null) AndroidLog.wtf(safeTag, safeMessage) else AndroidLog.wtf(safeTag, safeMessage, error)
        }
    }

    private inline fun record(
        level: Char,
        tag: String?,
        message: String?,
        error: Throwable?,
        call: () -> Int,
    ): Int {
        val result = call()
        append(level, tag, message, error)
        return result
    }

    private fun append(level: Char, tag: String?, message: String?, error: Throwable?) {
        val time = synchronized(clock) { clock.format(Date()) }
        val line = buildString {
            append(time).append(' ').append(level).append(' ')
            append(tag ?: TAG_FALLBACK).append(": ")
            append(message?.take(MAX_MESSAGE_CHARS) ?: "(no message)")
        }
        synchronized(entries) {
            addLocked(line)
            if (error != null) {
                error.stackTraceToString().lineSequence()
                    .filter { it.isNotBlank() }
                    .take(MAX_STACK_LINES)
                    .forEach { addLocked("    " + it.trim()) }
            }
            while (entries.size > MAX_ENTRIES) entries.removeFirst()
        }
    }

    private fun addLocked(line: String) {
        entries.addLast(line)
        while (entries.size > MAX_ENTRIES) entries.removeFirst()
    }
}
