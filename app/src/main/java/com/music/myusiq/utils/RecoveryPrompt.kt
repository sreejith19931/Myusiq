package com.music.myusiq.utils

/**
 * When the empty library may offer the database recovery path.
 *
 * A recovery copy is kept when a database cannot be opened. The list used to
 * say only "No tracks found", so the user never learned that a copy exists.
 * The offer is shown only on a real empty library, never over a search result,
 * and only when a copy is really there.
 */
object RecoveryPrompt {

    fun shouldShow(isEmpty: Boolean, searching: Boolean, copies: Int): Boolean =
        isEmpty && !searching && copies > 0
}
