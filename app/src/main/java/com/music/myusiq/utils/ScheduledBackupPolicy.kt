package com.music.myusiq.utils

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure rules for the scheduled local encrypted backup (F2).
 *
 * A scheduled backup writes one encrypted file into a folder the user chose
 * with the system folder picker. Each run keeps only the newest N files.
 * Nothing here needs Android, so a plain JVM test covers it.
 */
object ScheduledBackupPolicy {

    const val FILE_PREFIX = "myusiq-backup-"
    const val FILE_SUFFIX = ".enc"
    const val MIN_INTERVAL_DAYS = 1
    const val MAX_INTERVAL_DAYS = 90
    const val DEFAULT_INTERVAL_DAYS = 7
    const val MIN_RETENTION = 1
    const val MAX_RETENTION = 50
    const val DEFAULT_RETENTION = 5

    /** A sortable, readable file name for one run, in UTC. */
    fun fileName(timestampMs: Long): String {
        val format = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return FILE_PREFIX + format.format(Date(timestampMs)) + FILE_SUFFIX
    }

    fun isBackupName(name: String): Boolean =
        name.startsWith(FILE_PREFIX) && name.endsWith(FILE_SUFFIX)

    /**
     * Which old files to delete after [newName] was written: everything older
     * than the newest [keep] backups. Names carry a UTC timestamp, so sorting
     * by name newest first is also sorting by time.
     */
    fun planRetention(existingNames: Collection<String>, newName: String, keep: Int): List<String> {
        val keepCount = keep.coerceIn(MIN_RETENTION, MAX_RETENTION)
        val all = (existingNames + newName)
            .filter(::isBackupName)
            .distinct()
            .sortedDescending()
        return all.drop(keepCount)
    }

    fun sanitizeIntervalDays(days: Int): Int = days.coerceIn(MIN_INTERVAL_DAYS, MAX_INTERVAL_DAYS)

    fun sanitizeRetention(count: Int): Int = count.coerceIn(MIN_RETENTION, MAX_RETENTION)
}
