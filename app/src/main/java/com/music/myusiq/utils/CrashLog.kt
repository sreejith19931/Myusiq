package com.music.myusiq.utils

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps the last crash in the app's private storage, so the bug report screen
 * can show it after the app starts again. [install] reads and clears the file
 * once per start: a crash is offered in exactly one report.
 */
object CrashLog {

    private const val DIR = "crash"
    private const val FILE = "last_crash.txt"

    @Volatile
    var pending: String? = null
        private set

    fun install(context: Context) {
        val dir = File(context.filesDir, DIR)
        pending = takePending(dir)

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                dir.mkdirs()
                File(dir, FILE).writeText(describe(context, thread, error))
            } catch (_: Throwable) {
                // A crash handler must never crash. Fall through to the old one.
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
    }

    fun clearPending() {
        pending = null
    }

    private fun takePending(dir: File): String? = try {
        val file = File(dir, FILE)
        if (file.exists()) {
            val text = file.readText()
            file.delete()
            text.ifBlank { null }
        } else {
            null
        }
    } catch (_: Throwable) {
        null
    }

    private fun describe(context: Context, thread: Thread, error: Throwable): String {
        val info = try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        return buildString {
            appendLine("Crash at " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            appendLine("App: " + (info?.versionName ?: "unknown") + " (" + (info?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L) + ")")
            appendLine("Android: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")")
            appendLine("Device: " + (Build.MANUFACTURER + " " + Build.MODEL).trim())
            appendLine("Thread: " + thread.name)
            appendLine(error.stackTraceToString())
            appendLine("--- app log (last " + AppLog.MAX_ENTRIES + " lines) ---")
            append(AppLog.snapshot())
        }
    }
}
