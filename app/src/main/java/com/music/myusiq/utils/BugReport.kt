package com.music.myusiq.utils

/**
 * The redacted log text, plus how many items were taken out.
 *
 * Rules (each one is tested):
 * - file and content URIs become `<path>`
 * - absolute file paths become `<path>`
 * - music file names keep only the extension: `Song.mp3` becomes `<music file>.mp3`
 *   (a name with spaces is found when it is quoted or inside a path)
 * - email addresses become `<email>`
 * - a serial number after `serial=`, `ro.serialno` or `android_id` becomes `<removed>`
 * - a 14 to 17 digit number (IMEI, MEID) becomes `<serial>`
 */
class Redaction(
    val text: String,
    val paths: Int,
    val musicNames: Int,
    val emails: Int,
    val serials: Int,
) {
    val total: Int get() = paths + musicNames + emails + serials

    /** One line for the report: what was removed before the log was shown. */
    fun summaryLine(): String {
        if (total == 0) return "Removed before sharing: nothing private was found in the log."
        val parts = ArrayList<String>(4)
        if (paths > 0) parts.add(count(paths, "file path", "file paths"))
        if (musicNames > 0) parts.add(count(musicNames, "music file name", "music file names"))
        if (emails > 0) parts.add(count(emails, "email address", "email addresses"))
        if (serials > 0) parts.add(count(serials, "serial number", "serial numbers"))
        return "Removed before sharing: " + parts.joinToString(", ") + "."
    }

    private fun count(number: Int, one: String, many: String): String =
        if (number == 1) "1 $one" else "$number $many"
}

object BugRedactor {

    private val uriPattern = Regex("""(?:content|file)://\S+""")
    private val absolutePath = Regex("""(?<![\w:/])/(?:[^\s/\\]+/)+[^\s/\\]*""")

    private val musicExtensions = "mp3|m4a|flac|ogg|oga|opus|wav|aac|wma|alac|aif|aiff|ape|wv|dsf|dff|m4b|mp4|mkv|3gp|m3u8|m3u|lrc"
    private val musicFile = Regex(
        """(?<![\w.\-/\\])([^\s/\\"'<>|]+?)\.($musicExtensions)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val quotedMusicFile = Regex(
        """(["'])[^"'\n]+?\.($musicExtensions)\1""",
        RegexOption.IGNORE_CASE,
    )

    private val email = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
    private val serialKeyed = Regex(
        """(?i)\b(serial(?:no|_?number)?|ro\.serialno|android_id)\b\s*[:=]\s*[A-Za-z0-9._\-]+""",
    )
    private val longNumber = Regex("""\b\d{14,17}\b""")

    fun redact(raw: String): Redaction {
        var text = raw
        var paths = 0
        var musicNames = 0
        var emails = 0
        var serials = 0

        text = uriPattern.replace(text) {
            paths++
            "<path>"
        }
        text = absolutePath.replace(text) {
            paths++
            "<path>"
        }
        text = quotedMusicFile.replace(text) { match ->
            musicNames++
            match.groupValues[1] + "<music file>." + match.groupValues[2].lowercase() + match.groupValues[1]
        }
        text = musicFile.replace(text) { match ->
            musicNames++
            "<music file>." + match.groupValues[2].lowercase()
        }
        text = email.replace(text) {
            emails++
            "<email>"
        }
        text = serialKeyed.replace(text) { match ->
            serials++
            match.groupValues[1] + "=<removed>"
        }
        text = longNumber.replace(text) {
            serials++
            "<serial>"
        }
        return Redaction(text, paths, musicNames, emails, serials)
    }
}

object BugReportText {

    /**
     * The report the user sees and edits. English only: it goes to GitHub.
     * The user fills in the three sections; the app fills in the device facts.
     */
    fun build(
        appVersion: String,
        versionCode: Long,
        androidVersion: String,
        deviceModel: String,
        log: String,
        logSource: String,
        redaction: Redaction,
    ): String = buildString {
        appendLine("Myusiq bug report")
        appendLine()
        appendLine("What happened:")
        appendLine()
        appendLine()
        appendLine("What you expected:")
        appendLine()
        appendLine()
        appendLine("Steps to reproduce:")
        appendLine("1. ")
        appendLine("2. ")
        appendLine()
        appendLine("App: Myusiq $appVersion (version code $versionCode)")
        appendLine("Android: $androidVersion")
        appendLine("Device: $deviceModel")
        appendLine()
        appendLine(redaction.summaryLine())
        appendLine()
        appendLine("--- log from $logSource (${describeLines(countLines(log))}) ---")
        append(log.ifBlank { "(no log lines)" })
    }

    private fun countLines(text: String): Int =
        if (text.isBlank()) 0 else text.lineSequence().count { it.isNotBlank() }

    private fun describeLines(count: Int): String =
        if (count == 1) "1 line" else "$count lines"
}
