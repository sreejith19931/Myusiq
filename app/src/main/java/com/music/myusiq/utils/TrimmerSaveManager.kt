package com.music.myusiq.utils

import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.Settings
import androidx.documentfile.provider.DocumentFile
import com.music.myusiq.utils.AppLog as Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs trimmer saves on an application-wide IO scope so leaving the screen
 * does not cancel a save. Everything that writes shared storage goes through
 * MediaStore or the storage access framework; Replace only touches a row whose
 * id and data path match the song, keeps a persistent rollback copy until the
 * new file is written and checked, and restores it after a process kill.
 */
object TrimmerSaveManager {
    private const val TAG = "TrimmerSaveManager"
    private const val BACKUP_DIR = "trimmer_backups"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelFlag = AtomicBoolean(false)

    data class Request(
        val songId: Long,
        val songPath: String,
        val songTitle: String,
        val startMs: Int,
        val endMs: Int,
        val replace: Boolean,
        val newName: String,
        val fadeIn: Boolean,
        val fadeOut: Boolean,
        val outputTreeUri: String? = null,
    )

    enum class ErrorKind { NO_SPACE, PERMISSION, BAD_TARGET, FILE_IN_USE, UNSUPPORTED, CANCELLED, UNKNOWN }

    data class WriteGrant(val mediaUri: String, val recoverableIntent: PendingIntent?)

    sealed class Status {
        object Idle : Status()
        object Running : Status()
        data class Success(
            val replace: Boolean,
            val displayName: String,
            val mime: String,
            val uri: String?,
            val filePath: String?,
        ) : Status()
        data class Failed(val kind: ErrorKind, val message: String, val retry: Request?) : Status()
    }

    data class SavePlan(
        val reencode: Boolean,
        val extension: String,
        val mime: String,
        val bitrate: Int,
        val estimatedBytes: Long,
        val replaceAllowed: Boolean,
        val replaceBlockedReason: String?,
    )

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()

    fun clearStatus() {
        _status.value = Status.Idle
    }

    fun isRunning(): Boolean = _status.value is Status.Running

    fun cancel() {
        cancelFlag.set(true)
    }

    /** Format/bitrate/size preview and the Replace safety answer for the save dialog. */
    fun plan(
        context: Context,
        songId: Long,
        songPath: String,
        startMs: Int,
        endMs: Int,
        fadeIn: Boolean,
        fadeOut: Boolean,
        replace: Boolean,
    ): SavePlan {
        val info = AudioTrimmerUtil.sourceInfo(songPath)
        val sourceExt = TrimmerSafety.extensionOf(File(songPath).name).ifBlank { info?.extension ?: "mp3" }
        val mimeSource = info?.mime ?: TrimmerSafety.mimeForExtension(sourceExt)
        val reencode = TrimmerSafety.shouldReencode(mimeSource, fadeIn, fadeOut)
        val ext = TrimmerSafety.outputExtension(sourceExt, reencode)
        val mime = TrimmerSafety.outputMime(sourceExt, reencode)
        val rate = if (reencode) {
            (info?.sampleRate ?: 44100) * (info?.channels ?: 2) * 16
        } else {
            info?.bitrate ?: 0
        }
        val durationMs = (endMs - startMs).coerceAtLeast(0).toLong()
        val estimated = if (rate > 0) (rate / 8L) * durationMs / 1000L else 0L
        val trusted = resolveTrustedRow(context, songId, songPath) != null
        return SavePlan(
            reencode = reencode,
            extension = ext,
            mime = mime,
            bitrate = rate,
            estimatedBytes = estimated,
            replaceAllowed = trusted,
            replaceBlockedReason = if (trusted) null else "This song is not indexed by Android's media library with a matching path.",
        )
    }

    /** Returns the MediaStore row Uri only when id and path both match the song. */
    fun resolveTrustedRow(context: Context, songId: Long, songPath: String): Uri? {
        if (songId <= 0L || songPath.startsWith("content://", ignoreCase = true)) return null
        return try {
            val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA)
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Audio.Media._ID} = ?",
                arrayOf(songId.toString()),
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val id = cursor.getLong(0)
                val data = cursor.getString(1)
                if (TrimmerSafety.isTrustedReplaceRow(songId, songPath, id, data)) {
                    ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Trusted row lookup failed: ${e.message}")
            null
        }
    }

    fun start(
        context: Context,
        request: Request,
        onWritePermissionNeeded: ((WriteGrant) -> Unit)? = null,
    ) {
        val app = context.applicationContext
        if (_status.value is Status.Running) return
        cancelFlag.set(false)
        _status.value = Status.Running
        scope.launch {
            val outcome = try {
                doSave(app, request, onWritePermissionNeeded)
            } catch (e: Exception) {
                Log.e(TAG, "Save crashed", e)
                Status.Failed(classify(e), e.message ?: "save failed", request)
            }
            _status.value = outcome
        }
    }

    /** Rolls back any Replace that was interrupted before the new file was checked. */
    fun recoverPending(context: Context): Int {
        val app = context.applicationContext
        val store = TrimmerSafety.TrimmerBackupStore(File(app.filesDir, BACKUP_DIR))
        var recovered = 0
        for (record in store.listPending()) {
            val restored = restoreRecord(app, record)
            if (restored) {
                store.markCommitted(record.id)
                recovered++
            }
        }
        return recovered
    }

    private fun restoreRecord(app: Context, record: TrimmerSafety.TrimmerBackupStore.BackupRecord): Boolean {
        // Prefer the MediaStore row the backup was staged for; verify the file
        // it points at is still the original path before writing.
        val uri = runCatching { Uri.parse(record.mediaUri) }.getOrNull()
        if (uri != null && uri.scheme == "content") {
            try {
                app.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    record.backupFile.inputStream().use { input -> input.copyTo(out) }
                    out.flush()
                } ?: return false
                return true
            } catch (e: Exception) {
                Log.w(TAG, "MediaStore restore failed for ${record.id}: ${e.message}")
            }
        }
        return try {
            val target = File(record.originalPath)
            val tmp = File(target.parentFile, "${target.name}.restore.tmp")
            record.backupFile.inputStream().use { input -> tmp.outputStream().use { out -> input.copyTo(out) } }
            if (tmp.renameTo(target)) {
                true
            } else {
                tmp.delete()
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "File restore failed for ${record.id}: ${e.message}")
            false
        }
    }

    private fun doSave(
        app: Context,
        request: Request,
        onWritePermissionNeeded: ((WriteGrant) -> Unit)?,
    ): Status {
        val original = File(request.songPath)
        if (!original.isFile) {
            return Status.Failed(ErrorKind.BAD_TARGET, "The original file was not found.", request)
        }
        val plan = plan(app, request.songId, request.songPath, request.startMs, request.endMs, request.fadeIn, request.fadeOut, request.replace)
        if (!TrimmerSafety.validSelection(request.startMs.toFloat(), request.endMs.toFloat(), Float.MAX_VALUE)) {
            return Status.Failed(ErrorKind.BAD_TARGET, "The selection is empty.", request)
        }
        val replaceRow = if (request.replace) resolveTrustedRow(app, request.songId, request.songPath) else null
        if (request.replace && replaceRow == null) {
            return Status.Failed(ErrorKind.BAD_TARGET, "This song cannot be replaced safely.", request)
        }
        // Free space: cache needs the backup + temp for Replace, temp for a new file.
        val requiredCache = TrimmerSafety.requiredTemporaryBytes(original.length(), request.replace)
        val cacheAvailable = runCatching { StatFs(app.cacheDir.absolutePath).availableBytes }.getOrDefault(0L)
        if (!TrimmerSafety.hasEnoughSpace(requiredCache, cacheAvailable)) {
            return Status.Failed(ErrorKind.NO_SPACE, "Not enough free space.", request)
        }
        if (!request.replace) {
            val externalAvailable = runCatching { StatFs(Environment.getExternalStorageDirectory().absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
            if (!TrimmerSafety.hasEnoughSpace(original.length(), externalAvailable)) {
                return Status.Failed(ErrorKind.NO_SPACE, "Not enough free space.", request)
            }
        }
        cleanStaleTemps(app)

        val temp = File.createTempFile("trim_", ".${plan.extension}", app.cacheDir)
        try {
            if (cancelFlag.get()) return Status.Failed(ErrorKind.CANCELLED, "Cancelled", request)
            val ok = AudioTrimmerUtil.trimAudio(
                original.absolutePath, temp.absolutePath, request.startMs, request.endMs,
                request.fadeIn, request.fadeOut,
            )
            if (!ok || temp.length() <= 0L || !AudioTrimmerUtil.verifyAudio(temp)) {
                return Status.Failed(ErrorKind.UNKNOWN, "trim failed: output is empty or unreadable", request)
            }
            if (plan.extension.equals("mp3", true)) {
                // ID3v2 was copied byte-for-byte by the trim; refresh title for a new file.
                AudioTrimmerUtil.copyTags(original, temp, if (request.replace) null else request.newName)
            } else {
                AudioTrimmerUtil.copyTags(original, temp, if (request.replace) null else request.newName)
            }
            if (cancelFlag.get()) return Status.Failed(ErrorKind.CANCELLED, "Cancelled", request)

            return if (request.replace) {
                publishReplace(app, request, temp, replaceRow!!, plan, onWritePermissionNeeded)
            } else {
                publishNew(app, request, temp, plan, original)
            }
        } catch (e: TrimmerCancelled) {
            return Status.Failed(ErrorKind.CANCELLED, "Cancelled", request)
        } catch (e: Exception) {
            Log.e(TAG, "Save failed", e)
            return Status.Failed(classify(e), e.message ?: "save failed", request)
        } finally {
            runCatching { temp.delete() }
        }
    }

    private fun publishReplace(
        app: Context,
        request: Request,
        temp: File,
        row: Uri,
        plan: SavePlan,
        onWritePermissionNeeded: ((WriteGrant) -> Unit)?,
    ): Status {
        val original = File(request.songPath)
        val store = TrimmerSafety.TrimmerBackupStore(File(app.filesDir, BACKUP_DIR))
        val backupId = UUID.randomUUID().toString()
        // Persistent backup first; only then touch the row.
        store.stage(backupId, row.toString(), original.absolutePath, original)
        var touched = false
        try {
            val output = app.contentResolver.openOutputStream(row, "wt")
                ?: throw java.io.IOException("cannot open output for replace")
            touched = true
            output.use { out ->
                temp.inputStream().use { input -> copyCancellable(input, out) }
                out.flush()
            }
            val written = mediaSize(app, row)
            if (written >= 0L && written != temp.length()) {
                throw java.io.IOException("write check failed: $written != ${temp.length()}")
            }
            store.markCommitted(backupId)
            return Status.Success(true, original.name, plan.mime, row.toString(), original.absolutePath)
        } catch (e: SecurityException) {
            if (!touched) runCatching { store.markCommitted(backupId) }
            val grant = buildGrant(app, row, e)
            runCatching { onWritePermissionNeeded?.invoke(grant) }
            return Status.Failed(ErrorKind.PERMISSION, "Write permission needed", request)
        } catch (e: Exception) {
            val restored = if (touched) restoreRecord(app, TrimmerSafety.TrimmerBackupStore.BackupRecord(
                backupId, row.toString(), original.absolutePath,
                File(File(app.filesDir, BACKUP_DIR), "$backupId.bak"),
                File(File(app.filesDir, BACKUP_DIR), "$backupId.meta"),
            )) else true
            if (restored) {
                store.markCommitted(backupId)
            }
            return Status.Failed(classify(e), e.message ?: "replace failed", request)
        }
    }

    private fun buildGrant(app: Context, row: Uri, error: SecurityException): WriteGrant {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val recoverable = runCatching {
                @Suppress("DEPRECATION")
                (error as? android.app.RecoverableSecurityException)?.userAction?.actionIntent
            }.getOrNull()
            if (recoverable != null) return WriteGrant(row.toString(), recoverable)
        }
        return WriteGrant(row.toString(), null)
    }

    private fun publishNew(
        app: Context,
        request: Request,
        temp: File,
        plan: SavePlan,
        original: File,
    ): Status {
        val fallbackBase = "trimmed_${original.nameWithoutExtension}"
        val displayName = TrimmerSafety.displayName(request.newName, plan.extension, fallbackBase)

        val tree = request.outputTreeUri
        if (!tree.isNullOrBlank()) {
            val treeUri = Uri.parse(tree)
            val usable = uniqueSafName(app, treeUri, displayName, plan.extension)
            val doc = DocumentsContract.createDocument(app.contentResolver, treeUri, plan.mime, usable)
                ?: return Status.Failed(ErrorKind.PERMISSION, "cannot create $usable", request)
            try {
                app.contentResolver.openOutputStream(doc)?.use { out ->
                    temp.inputStream().use { input -> copyCancellable(input, out) }
                    out.flush()
                } ?: throw java.io.IOException("cannot write $usable")
                return Status.Success(false, usable, plan.mime, doc.toString(), null)
            } catch (e: Exception) {
                runCatching { DocumentsContract.deleteDocument(app.contentResolver, doc) }
                return Status.Failed(classify(e), e.message ?: "copy failed", request)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relative = Environment.DIRECTORY_MUSIC + "/Trimmed/"
            val unique = TrimmerSafety.uniqueDisplayName(displayName, plan.extension) { candidate ->
                mediaNameExists(app, relative, candidate)
            }
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, unique)
                put(MediaStore.Audio.Media.TITLE, unique.removeSuffix(".$plan.extension"))
                put(MediaStore.Audio.Media.MIME_TYPE, plan.mime)
                put(MediaStore.Audio.Media.RELATIVE_PATH, relative)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
            }
            val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val row = app.contentResolver.insert(collection, values)
                ?: return Status.Failed(ErrorKind.PERMISSION, "cannot create $unique", request)
            try {
                app.contentResolver.openOutputStream(row)?.use { out ->
                    temp.inputStream().use { input -> copyCancellable(input, out) }
                    out.flush()
                } ?: throw java.io.IOException("cannot write $unique")
                val done = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                app.contentResolver.update(row, done, null, null)
                return Status.Success(false, unique, plan.mime, row.toString(), null)
            } catch (e: Exception) {
                runCatching { app.contentResolver.delete(row, null, null) }
                return Status.Failed(classify(e), e.message ?: "copy failed", request)
            }
        }

        // Android 8/9: legacy shared storage with WRITE_EXTERNAL_STORAGE, still no overwrite.
        val trimmedDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Trimmed")
        if (!trimmedDir.exists() && !trimmedDir.mkdirs()) {
            return Status.Failed(ErrorKind.PERMISSION, "cannot create ${trimmedDir.absolutePath}", request)
        }
        val unique = TrimmerSafety.uniqueDisplayName(displayName, plan.extension) { File(trimmedDir, it).exists() }
        val dest = File(trimmedDir, unique)
        val part = File(trimmedDir, "$unique.part")
        try {
            temp.inputStream().use { input -> FileOutputStream(part).use { out -> copyCancellable(input, out); out.flush() } }
            if (part.length() != temp.length()) throw java.io.IOException("write check failed")
            if (dest.exists() || !part.renameTo(dest)) throw java.io.IOException("cannot finish $unique")
            return Status.Success(false, unique, plan.mime, null, dest.absolutePath)
        } catch (e: Exception) {
            runCatching { part.delete() }
            runCatching { dest.delete() }
            return Status.Failed(classify(e), e.message ?: "copy failed", request)
        }
    }

    sealed class RingtoneResult {
        object Ok : RingtoneResult()
        object NeedsWriteSettings : RingtoneResult()
        object Failed : RingtoneResult()
    }

    /**
     * Writes a real file in Ringtones (no DATA column, no duplicate row with
     * the same path) and sets it as the default ringtone when WRITE_SETTINGS
     * is granted.
     */
    fun setAsRingtone(
        context: Context,
        savedUri: String?,
        savedFilePath: String?,
        mime: String,
        displayName: String,
    ): RingtoneResult {
        val app = context.applicationContext
        if (!Settings.System.canWrite(app)) return RingtoneResult.NeedsWriteSettings
        return try {
            val base = displayName.substringBeforeLast('.', displayName).ifBlank { "ringtone" }
            val ext = TrimmerSafety.extensionOf(displayName).ifBlank { "mp3" }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val relative = Environment.DIRECTORY_RINGTONES + "/"
                val unique = TrimmerSafety.uniqueDisplayName("$base.$ext", ext) { mediaNameExists(app, relative, it) }
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, unique)
                    put(MediaStore.Audio.Media.TITLE, base)
                    put(MediaStore.Audio.Media.MIME_TYPE, mime)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, relative)
                    put(MediaStore.Audio.Media.IS_RINGTONE, 1)
                    put(MediaStore.Audio.Media.IS_NOTIFICATION, 0)
                    put(MediaStore.Audio.Media.IS_ALARM, 0)
                    put(MediaStore.Audio.Media.IS_MUSIC, 0)
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val row = app.contentResolver.insert(collection, values) ?: return RingtoneResult.Failed
                try {
                    val out = app.contentResolver.openOutputStream(row) ?: throw java.io.IOException("no ringtone stream")
                    out.use { o ->
                        val input = if (!savedUri.isNullOrBlank()) {
                            app.contentResolver.openInputStream(Uri.parse(savedUri))
                        } else {
                            savedFilePath?.let { File(it).inputStream() }
                        } ?: throw java.io.IOException("no source")
                        input.use { i -> i.copyTo(o) }
                    }
                    app.contentResolver.update(row, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
                    RingtoneManager.setActualDefaultRingtoneUri(app, RingtoneManager.TYPE_RINGTONE, row)
                    RingtoneResult.Ok
                } catch (e: Exception) {
                    runCatching { app.contentResolver.delete(row, null, null) }
                    RingtoneResult.Failed
                }
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_RINGTONES)
                if (!dir.exists() && !dir.mkdirs()) return RingtoneResult.Failed
                val unique = TrimmerSafety.uniqueDisplayName("$base.$ext", ext) { File(dir, it).exists() }
                val dest = File(dir, unique)
                val input = if (!savedUri.isNullOrBlank()) {
                    app.contentResolver.openInputStream(Uri.parse(savedUri))
                } else {
                    savedFilePath?.let { File(it).inputStream() }
                } ?: return RingtoneResult.Failed
                input.use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DATA, dest.absolutePath)
                    put(MediaStore.Audio.Media.TITLE, base)
                    put(MediaStore.Audio.Media.MIME_TYPE, mime)
                    put(MediaStore.Audio.Media.IS_RINGTONE, 1)
                    put(MediaStore.Audio.Media.IS_NOTIFICATION, 0)
                    put(MediaStore.Audio.Media.IS_ALARM, 0)
                    put(MediaStore.Audio.Media.IS_MUSIC, 0)
                }
                val row = app.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return RingtoneResult.Failed
                RingtoneManager.setActualDefaultRingtoneUri(app, RingtoneManager.TYPE_RINGTONE, row)
                RingtoneResult.Ok
            }
        } catch (e: Exception) {
            Log.w(TAG, "Ringtone failed: ${e.message}")
            RingtoneResult.Failed
        }
    }

    private fun uniqueSafName(context: Context, treeUri: Uri, displayName: String, ext: String): String {
        val existing: Set<String> = runCatching {
            DocumentFile.fromTreeUri(context, treeUri)?.listFiles()?.mapNotNull { it.name }?.toSet().orEmpty()
        }.getOrDefault(emptySet())
        return TrimmerSafety.uniqueDisplayName(displayName, ext) { it in existing }
    }

    private fun mediaNameExists(context: Context, relativePath: String, displayName: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media.DISPLAY_NAME),
                "${MediaStore.Audio.Media.DISPLAY_NAME} = ? AND ${MediaStore.Audio.Media.RELATIVE_PATH} = ?",
                arrayOf(displayName, relativePath),
                null,
            )?.use { it.moveToFirst() } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun mediaSize(context: Context, uri: Uri): Long {
        return try {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L
            } ?: -1L
        } catch (_: Exception) {
            -1L
        }
    }

    private class TrimmerCancelled : Exception("cancelled")

    private fun copyCancellable(input: java.io.InputStream, out: java.io.OutputStream) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            if (cancelFlag.get()) throw TrimmerCancelled()
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
        }
    }

    private fun cleanStaleTemps(app: Context) {
        runCatching {
            val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
            app.cacheDir.listFiles { f -> f.isFile && f.name.startsWith("trim_") && f.name.endsWith(".tmp") }?.forEach { f ->
                if (f.lastModified() < cutoff) f.delete()
            }
        }
    }

    private fun classify(e: Throwable): ErrorKind {
        val text = (e.message ?: "").lowercase()
        return when {
            e is TrimmerCancelled -> ErrorKind.CANCELLED
            text.contains("enospc") || text.contains("no space") || text.contains("space left") -> ErrorKind.NO_SPACE
            e is SecurityException ||
                text.contains("eacces") || text.contains("eperm") || text.contains("permission denied") -> ErrorKind.PERMISSION
            text.contains("ebusy") || text.contains("in use") -> ErrorKind.FILE_IN_USE
            text.contains("unsupported") || text.contains("trim failed") -> ErrorKind.UNSUPPORTED
            else -> ErrorKind.UNKNOWN
        }
    }
}
