package com.music.myusiq.utils

/**
 * The text of the restore preview dialog.
 *
 * The dialog says what the file holds, then that a restore clears the sort
 * data, then how the restore works. One plain sentence, in that order, so the
 * user reads it before choosing Replace.
 */
object RestoreDialogText {

    const val SEPARATOR = "\n\n"

    fun message(
        body: String,
        sortDataNotice: String,
        modeLine: String,
        unreadableFoldersLine: String? = null,
    ): String {
        val parts = mutableListOf(body, sortDataNotice, modeLine)
        if (!unreadableFoldersLine.isNullOrBlank()) parts += unreadableFoldersLine
        return parts.filter { it.isNotBlank() }.joinToString(SEPARATOR)
    }
}
