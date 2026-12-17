package com.music.myusiq.utils

import android.content.Context
import com.music.myusiq.R

/** One place that turns a restore result into text for the user. */
object BackupMessages {

    fun of(context: Context, result: BackupManager.RestoreResult): String = when (result) {
        is BackupManager.RestoreResult.Success -> {
            var message = context.getString(
                R.string.restore_successful_count,
                result.playlists,
                result.favorites,
                result.historyEntries,
            )
            if (result.resolvedTracks > 0 || result.skippedTracks > 0) {
                // Say how many track rows were resolved for this phone and how
                // many could not be found, so a partial restore is never silent.
                message += " " + context.getString(
                    R.string.restore_tracks_summary,
                    result.resolvedTracks,
                    result.skippedTracks,
                )
            }
            if (result.missingFolders > 0) {
                // The data is back, but its folders are not: an empty library
                // without this line looks like a failed restore.
                message + " " + context.getString(
                    R.string.restore_folders_missing,
                    result.missingFolders,
                )
            } else {
                message
            }
        }
        BackupManager.RestoreResult.PasswordRequired -> context.getString(R.string.restore_password_required)
        BackupManager.RestoreResult.WrongPassword -> context.getString(R.string.restore_wrong_password)
        BackupManager.RestoreResult.NotABackup -> context.getString(R.string.restore_not_a_backup)
        BackupManager.RestoreResult.Cancelled -> context.getString(R.string.restore_cancelled)
        // The reason is for the log, not for the user: a Java message in a
        // toast tells nobody what to do next.
        is BackupManager.RestoreResult.Failed -> {
            com.music.myusiq.utils.AppLog.w("BackupMessages", "Restore failed: ${result.message}")
            context.getString(R.string.restore_failed_plain)
        }
    }
}
