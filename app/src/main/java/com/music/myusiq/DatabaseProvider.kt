package com.music.myusiq

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.music.myusiq.utils.AppLog as Log
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.music.myusiq.data.AppDatabase
import com.music.myusiq.data.LibrarySchema
import com.music.myusiq.data.SchemaSession
import java.io.File

/**
 * Opens the single Room instance.
 *
 * Two rules:
 *  1. Never drop user tables. Room's destructive fallback is deliberately not
 *     registered: a failed migration must not erase playlists, favorites or
 *     edited tags.
 *  2. If Room still cannot open the file (corrupt file, unknown schema hash
 *     from an old internal build), the file is *moved aside* — not deleted —
 *     to `music_player_database.recovery-<timestamp>` and a fresh database is
 *     created. The notice is recorded so the UI can tell the user where the
 *     old copy went.
 */
object DatabaseProvider {

    private const val TAG = "DatabaseProvider"
    const val DATABASE_NAME = "music_player_database"

    private const val RECOVERY_PREFS = "db_recovery_prefs"
    private const val KEY_LAST_RECOVERY_AT = "last_recovery_at"
    private const val KEY_LAST_RECOVERY_FILE = "last_recovery_file"

    /** Copy taken before a migration runs, so a failed upgrade is a file swap. */
    private const val PRE_MIGRATION_PREFIX = "$DATABASE_NAME.pre-migration-"

    /** Two copies is enough to cover one bad upgrade and the one before it. */
    const val COPIES_TO_KEEP = 2

    /** The @Database(version = …) of this build, read from the annotation. */
    private val SCHEMA_VERSION: Int by lazy {
        AppDatabase::class.java.getAnnotation(androidx.room.Database::class.java)?.version ?: 0
    }

    @Volatile
    private var INSTANCE: AppDatabase? = null

    /** Adapts Android's [SupportSQLiteDatabase] to the testable [SchemaSession]. */
    internal class SupportSchemaSession(private val db: SupportSQLiteDatabase) : SchemaSession {
        override fun exec(sql: String) = db.execSQL(sql)

        override fun tableExists(table: String): Boolean {
            db.query("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table)).use { cursor ->
                return cursor.count > 0
            }
        }

        override fun columnExists(table: String, column: String): Boolean {
            db.query("PRAGMA table_info(`$table`)").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                if (nameIndex == -1) return false
                while (cursor.moveToNext()) {
                    if (cursor.getString(nameIndex) == column) return true
                }
            }
            return false
        }
    }

    /** Kept for callers that still pass a raw database (schema repair helper). */
    fun ensureSchemaIntegrity(db: SupportSQLiteDatabase) {
        LibrarySchema.ensureSchemaIntegrity(SupportSchemaSession(db))
    }

    /** 1..12 → 18 catch-up: repair the old shape, then run the real steps. */
    private fun catchUpMigration(startVersion: Int) = object : Migration(startVersion, 18) {
        override fun migrate(db: SupportSQLiteDatabase) {
            LibrarySchema.migrateTo18(SupportSchemaSession(db))
        }
    }

    val MIGRATION_13_14 = object : Migration(13, 14) {
        override fun migrate(db: SupportSQLiteDatabase) {
            LibrarySchema.ensureSchemaIntegrity(SupportSchemaSession(db))
        }
    }

    val MIGRATION_14_15 = object : Migration(14, 15) {
        override fun migrate(db: SupportSQLiteDatabase) {
            LibrarySchema.migrate14to15(SupportSchemaSession(db))
        }
    }

    val MIGRATION_15_16 = object : Migration(15, 16) {
        override fun migrate(db: SupportSQLiteDatabase) {
            LibrarySchema.migrate15to16(SupportSchemaSession(db))
        }
    }

    val MIGRATION_16_17 = object : Migration(16, 17) {
        override fun migrate(db: SupportSQLiteDatabase) {
            LibrarySchema.migrate16to17(SupportSchemaSession(db))
        }
    }

    val MIGRATION_17_18 = object : Migration(17, 18) {
        override fun migrate(db: SupportSQLiteDatabase) {
            LibrarySchema.migrate17to18(SupportSchemaSession(db))
        }
    }

    /** 18 → 19 drops the unused `songs` table. */
    val MIGRATION_18_19 = object : Migration(18, 19) {
        override fun migrate(db: SupportSQLiteDatabase) {
            LibrarySchema.migrate18to19(SupportSchemaSession(db))
        }
    }

    /** 19 → 20 adds star ratings and the smart-playlist minimum rating. */
    val MIGRATION_19_20 = object : Migration(19, 20) {
        override fun migrate(db: SupportSQLiteDatabase) {
            LibrarySchema.migrate19to20(SupportSchemaSession(db))
        }
    }

    /** 20 → 21 adds manual track bookmarks. */
    val MIGRATION_20_21 = object : Migration(20, 21) {
        override fun migrate(db: SupportSQLiteDatabase) {
            LibrarySchema.migrate20to21(SupportSchemaSession(db))
        }
    }

    /** 21 → 22 adds the richer tag columns to song_overrides. */
    val MIGRATION_21_22 = object : Migration(21, 22) {
        override fun migrate(db: SupportSQLiteDatabase) {
            LibrarySchema.migrate21to22(SupportSchemaSession(db))
        }
    }

    private val ORDERED_MIGRATIONS: Array<Migration> by lazy {
        val legacy = (1..12).map { startVersion -> catchUpMigration(startVersion) }
        (legacy + MIGRATION_13_14 + MIGRATION_14_15 + MIGRATION_15_16 + MIGRATION_16_17 + MIGRATION_17_18 + MIGRATION_18_19 + MIGRATION_19_20 + MIGRATION_20_21 + MIGRATION_21_22)
            .toTypedArray()
    }

    fun getDatabase(context: Context): AppDatabase {
        INSTANCE?.let { return it }
        return synchronized(this) {
            INSTANCE ?: openOrRecover(context.applicationContext).also { INSTANCE = it }
        }
    }

    private fun build(context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, DATABASE_NAME)
            .addMigrations(*ORDERED_MIGRATIONS)
            .build()

    /**
     * Opens the database, forcing the migration to run now so a failure is
     * caught here instead of at the first query.
     */
    private fun openOrRecover(context: Context): AppDatabase {
        // Before Room touches the file: a migration that throws leaves the live
        // database unreadable, and without this copy the user starts empty.
        copyBeforeMigration(context)
        val first = build(context)
        return try {
            first.openHelper.writableDatabase
            optimize(first)
            first
        } catch (e: Exception) {
            Log.e(TAG, "Could not open $DATABASE_NAME; keeping the old file for recovery", e)
            runCatching { first.close() }
            val outcome = quarantine(context)
            if (!outcome.allPreserved) {
                // A sidecar could not be preserved: its copy failed and the
                // originals were left in place. Creating a fresh database now
                // could drop rows that live only in that WAL, so stop here and
                // report the failure instead.
                Log.e(
                    TAG,
                    "Recovery failed: could not preserve ${outcome.failed.joinToString { it.name }}; originals kept",
                )
                throw e
            }
            if (outcome.mainFile != null) {
                // A stale -wal/-shm without its main file confuses SQLite.
                deleteSidecars(context)
            }
            val fresh = build(context)
            fresh.openHelper.writableDatabase
            optimize(fresh)
            fresh
        }
    }

    // ------------------------------------------------------------ maintenance

    /**
     * Copies the database aside before the first open that will migrate it.
     *
     * The name carries the schema version of the file, so it is obvious which
     * build wrote it, and only the newest [COPIES_TO_KEEP] copies are kept.
     */
    private fun copyBeforeMigration(context: Context) {
        val dbFile = context.getDatabasePath(DATABASE_NAME)
        if (!dbFile.exists() || dbFile.length() == 0L) return
        val folder = dbFile.parentFile ?: return
        val onDisk = readSchemaVersion(dbFile) ?: return
        val appSchema = SCHEMA_VERSION
        if (appSchema <= 0 || onDisk >= appSchema) return

        val copy = File(folder, "$PRE_MIGRATION_PREFIX$onDisk")
        if (!copy.exists()) {
            // Room uses WAL mode: recent rows can live only in the -wal file.
            // Checkpoint first so the main file holds every committed row,
            // and copy the WAL too when a checkpoint is not possible.
            checkpointWal(dbFile)
            val copied = runCatching { dbFile.copyTo(copy, overwrite = true) }.isSuccess
            if (copied) {
                copySidecars(dbFile, copy)
                Log.i(TAG, "Copied the database before migrating schema $onDisk to $appSchema")
            } else {
                Log.w(TAG, "Could not copy the database before migrating schema $onDisk")
                runCatching { copy.delete() }
                for (suffix in listOf("-wal", "-shm")) {
                    File(folder, copy.name + suffix).delete()
                }
            }
        }
        prunePreMigrationCopies(folder)
    }

    /**
     * Merges the write-ahead log into the main database file. Opens the file
     * directly so this works before Room has created its instance.
     */
    private fun checkpointWal(dbFile: File) {
        val wal = File(dbFile.path + "-wal")
        if (!wal.exists() || wal.length() == 0L) return
        try {
            SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not checkpoint the WAL before copying the database", e)
        }
    }

    /** Copies the SQLite sidecars that still hold data after the checkpoint. */
    private fun copySidecars(dbFile: File, copy: File) {
        for (suffix in listOf("-wal", "-shm")) {
            val source = File(dbFile.path + suffix)
            if (!source.exists()) continue
            if (suffix == "-wal" && source.length() == 0L) continue
            runCatching { source.copyTo(File(copy.path + suffix), overwrite = true) }
        }
    }

    private fun readSchemaVersion(dbFile: File): Int? = try {
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }
    } catch (e: Exception) {
        Log.w(TAG, "Could not read the schema version of $DATABASE_NAME", e)
        null
    }

    /** Schema versions that still have a pre-migration copy, newest first. */
    internal fun preMigrationVersions(folder: File): List<Int> =
        folder.listFiles().orEmpty().mapNotNull { file ->
            val name = file.name
            if (!name.startsWith(PRE_MIGRATION_PREFIX)) return@mapNotNull null
            name.removePrefix(PRE_MIGRATION_PREFIX).toIntOrNull()
        }.sortedDescending()

    /** Deletes all but the newest [keep] pre-migration copies. */
    internal fun prunePreMigrationCopies(folder: File, keep: Int = COPIES_TO_KEEP): Int {
        val versions = preMigrationVersions(folder)
        if (versions.size <= keep) return 0
        var deleted = 0
        versions.drop(keep).forEach { version ->
            val main = File(folder, "$PRE_MIGRATION_PREFIX$version")
            if (main.delete()) deleted++
            for (suffix in listOf("-wal", "-shm", "-journal")) {
                File(folder, main.name + suffix).delete()
            }
        }
        return deleted
    }

    /**
     * Runs `PRAGMA optimize` on the live database.
     *
     * Play history and metadata rows are added and pruned all the time, and
     * without this the query planner keeps statistics for rows that are gone.
     */
    private fun optimize(db: AppDatabase) {
        try {
            db.openHelper.writableDatabase.query("PRAGMA optimize").close()
        } catch (e: Exception) {
            Log.w(TAG, "PRAGMA optimize failed", e)
        }
    }

    /**
     * Rebuilds the database file so the space of deleted rows comes back.
     * Called after a Janitor pass, not on every open: a VACUUM rewrites the
     * whole file and blocks it while it does.
     */
    fun vacuum(context: Context) {
        val db = INSTANCE ?: return
        try {
            db.openHelper.writableDatabase.execSQL("VACUUM")
            Log.i(TAG, "Database vacuumed after the Janitor pass")
        } catch (e: Exception) {
            Log.w(TAG, "VACUUM failed", e)
        }
    }

    // ------------------------------------------------------- recovery copies

    /**
     * Every database copy kept for recovery, newest first: the files moved
     * aside when a database could not be opened, and the copies taken before a
     * migration.
     */
    fun recoveryCopies(context: Context): List<File> {
        val folder = context.getDatabasePath(DATABASE_NAME).parentFile ?: return emptyList()
        return folder.listFiles().orEmpty()
            .filter { it.isFile && it.length() > 0L }
            .filterNot { it.name.endsWith("-wal") || it.name.endsWith("-shm") || it.name.endsWith("-journal") }
            .filter {
                it.name.startsWith("$DATABASE_NAME.recovery-") ||
                    it.name.startsWith(PRE_MIGRATION_PREFIX)
            }
            .sortedByDescending { it.lastModified() }
    }

    /** Copies one recovery file to a place the user picked. */
    fun exportCopy(context: Context, source: File, target: Uri): Boolean = try {
        val output = context.contentResolver.openOutputStream(target) ?: return false
        source.inputStream().use { from -> output.use { to -> from.copyTo(to) } }
        true
    } catch (e: Exception) {
        Log.e(TAG, "Could not export ${source.name}", e)
        false
    }

    /** Deletes all but the newest [keep] recovery copies. */
    fun deleteOldCopies(context: Context, keep: Int = COPIES_TO_KEEP): Int {
        val copies = recoveryCopies(context)
        if (copies.size <= keep) return 0
        var deleted = 0
        copies.drop(keep).forEach { file ->
            val ok = runCatching { file.delete() }.getOrDefault(false)
            if (ok) deleted++ else Log.w(TAG, "Could not delete the old copy ${file.name}")
        }
        return deleted
    }

    /** Result of moving the database and its sidecars aside. */
    private data class QuarantineOutcome(
        val mainFile: File?,
        val failed: List<File>,
    ) {
        val allPreserved: Boolean get() = failed.isEmpty()
    }

    /**
     * Moves the unreadable database and its journal files next to the original
     * name. Nothing is deleted, so support can still recover playlists.
     *
     * Each file is tracked on its own: a source is removed only after its
     * recovery copy is verified. If any file cannot be preserved, the files
     * already moved are put back and the failed originals are left untouched,
     * so `-wal` data is never dropped silently.
     */
    private fun quarantine(context: Context): QuarantineOutcome {
        val dbFile = context.getDatabasePath(DATABASE_NAME)
        val dir = dbFile.parentFile ?: return QuarantineOutcome(null, emptyList())
        val stamp = System.currentTimeMillis()
        var moved: File? = null
        val handled = ArrayList<Pair<File, File>>()
        val failed = ArrayList<File>()

        for (suffix in listOf("", "-wal", "-shm", "-journal")) {
            val source = File(dir, DATABASE_NAME + suffix)
            if (!source.exists()) continue
            val target = File(dir, "$DATABASE_NAME.recovery-$stamp$suffix")
            var preserved = false
            val renamed = runCatching { source.renameTo(target) }.getOrDefault(false)
            if (renamed) {
                preserved = target.exists()
            } else {
                // Rename can fail across volumes; copy, verify, then remove the
                // original. Never delete the source if the copy did not land.
                val copied = runCatching {
                    source.copyTo(target, overwrite = true)
                    target.exists() && target.length() == source.length()
                }.getOrDefault(false)
                if (copied) {
                    val deleted = runCatching { source.delete() }.getOrDefault(false)
                    preserved = deleted && !source.exists()
                }
            }
            if (!preserved) {
                Log.w(TAG, "Could not preserve $source as recovery file $target")
                runCatching { if (target.exists() && !source.exists()) target.renameTo(source) }
                failed.add(source)
                continue
            }
            handled.add(source to target)
            if (suffix.isEmpty() && target.exists()) moved = target
        }

        if (failed.isNotEmpty()) {
            // Put the files already moved back where they were. If a rename
            // back fails the copy is still on disk; never delete a recovery copy.
            for ((source, target) in handled) {
                if (!source.exists() && target.exists()) {
                    runCatching {
                        if (target.renameTo(source)) Unit else target.copyTo(source, overwrite = true)
                    }
                    if (source.exists() && target.exists()) runCatching { target.delete() }
                }
            }
            return QuarantineOutcome(null, failed)
        }

        if (moved != null) {
            context.getSharedPreferences(RECOVERY_PREFS, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAST_RECOVERY_AT, stamp)
                .putString(KEY_LAST_RECOVERY_FILE, moved!!.absolutePath)
                .apply()
        }
        return QuarantineOutcome(moved, emptyList())
    }

    private fun deleteSidecars(context: Context) {
        val dbFile = context.getDatabasePath(DATABASE_NAME)
        val dir = dbFile.parentFile ?: return
        for (suffix in listOf("-wal", "-shm", "-journal")) {
            runCatching { File(dir, DATABASE_NAME + suffix).delete() }
        }
    }

    /**
     * Returns the recovery file path once, then clears the notice. The caller
     * (MainActivity) shows it so a reset is never silent.
     */
    fun consumeRecoveryNotice(context: Context): String? {
        val prefs = context.getSharedPreferences(RECOVERY_PREFS, Context.MODE_PRIVATE)
        val path = prefs.getString(KEY_LAST_RECOVERY_FILE, null) ?: return null
        prefs.edit().remove(KEY_LAST_RECOVERY_FILE).apply()
        return path
    }
}
