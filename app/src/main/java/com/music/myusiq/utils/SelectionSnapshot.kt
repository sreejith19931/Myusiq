package com.music.myusiq.utils

/**
 * The library multi-select state that must survive a rotation.
 *
 * Without this, turning the phone cleared the selection and left the batch
 * action bar on a list with nothing selected.
 */
data class SelectionSnapshot(
    val selectionMode: Boolean,
    val ids: Set<Long>,
) {
    fun encode(): String = (if (selectionMode) "1" else "0") + "|" + ids.sorted().joinToString(",")

    companion object {
        val EMPTY = SelectionSnapshot(false, emptySet())

        /** Null when there is nothing saved. */
        fun decode(raw: String?): SelectionSnapshot? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split("|")
            if (parts.size < 2) return null
            val ids = parts[1].split(",")
                .mapNotNull { it.trim().toLongOrNull() }
                .toSet()
            return SelectionSnapshot(selectionMode = parts[0] == "1", ids = ids)
        }
    }
}
