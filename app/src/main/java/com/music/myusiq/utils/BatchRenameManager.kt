package com.music.myusiq.utils

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import com.music.myusiq.utils.AppLog as Log
import com.music.myusiq.utils.BatchRenamePlanner.PlanItem
import com.music.myusiq.utils.BatchRenamePlanner.UndoEntry
import java.io.File

/**
 * Applies and undoes batch file renames (F3).
 *
 * Android 11+ renames through MediaStore (after the user grants write consent
 * for the selected files), which renames the physical file too. Android 8-10
 * uses the proven atomic [FileMover] with legacy storage write access.
 */
object BatchRenameManager {

    private const val PREFS = "batch_rename_prefs"
    private const val KEY_UNDO = "undo_entries"

    data class ApplyResult(
        val renamed: List<UndoEntry>,
        val failed: List<PlanItem>,
    )

    fun apply(context: Context, items: List<PlanItem>): ApplyResult {
        val done = ArrayList<UndoEntry>(items.size)
        val failed = ArrayList<PlanItem>()
        val now = System.currentTimeMillis()
        for (item in items) {
            val ok = renameOne(context, item.songId, item.oldPath, item.newPath, item.newName)
            if (ok) {
                done.add(
                    UndoEntry(
                        songId = item.songId,
                        oldPath = item.oldPath,
                        newPath = item.newPath,
                        oldName = item.oldName,
                        newName = item.newName,
                        timestamp = now,
                    )
                )
            } else {
                failed.add(item)
            }
        }
        if (done.isNotEmpty()) saveUndo(context, loadUndo(context) + done)
        return ApplyResult(done, failed)
    }

    fun undoLast(context: Context): Int {
        val entries = loadUndo(context)
        if (entries.isEmpty()) return 0
        val remaining = ArrayList<UndoEntry>()
        var undone = 0
        // Newest first, so each step reverses in the right order.
        for (entry in entries.sortedByDescending { it.timestamp }) {
            val ok = renameOne(context, entry.songId, entry.newPath, entry.oldPath, entry.oldName)
            if (ok) undone++ else remaining.add(entry)
        }
        saveUndo(context, remaining.reversed())
        return undone
    }

    fun pendingUndoCount(context: Context): Int = loadUndo(context).size

    private fun renameOne(context: Context, songId: Long, fromPath: String, toPath: String, toName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && songId > 0) {
                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, songId)
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, toName)
                }
                val updated = context.contentResolver.update(uri, values, null, null)
                if (updated > 0) {
                    true
                } else {
                    // A file MediaStore does not index still moves through the file system.
                    FileMover.move(fromPath, toPath).ok
                }
            } else {
                FileMover.move(fromPath, toPath).ok
            }
        } catch (e: Exception) {
            Log.w("BatchRename", "Could not rename $fromPath to $toPath", e)
            false
        }
    }

    private fun loadUndo(context: Context): List<UndoEntry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_UNDO, "").orEmpty()
        return BatchRenamePlanner.decodeUndo(raw)
    }

    private fun saveUndo(context: Context, entries: List<UndoEntry>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_UNDO, BatchRenamePlanner.encodeUndo(entries.takeLast(500)))
            .apply()
    }
}
