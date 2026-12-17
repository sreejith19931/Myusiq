package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The restore dialog must warn about the sort data before the choice. */
class RestoreDialogTextTest {

    private val body = "Backup from 1 May. 3 playlists."
    private val notice = "A restore clears the play counts and the recent-play order."
    private val mode = "Replace removes your current playlists."

    @Test
    fun `the sort notice is in the message`() {
        val text = RestoreDialogText.message(body, notice, mode)
        assertTrue(text.contains(notice))
    }

    @Test
    fun `the sort notice comes before the choice text`() {
        val text = RestoreDialogText.message(body, notice, mode)
        assertTrue(text.indexOf(notice) < text.indexOf(mode))
    }

    @Test
    fun `the unreadable folder line is added last`() {
        val folders = "2 folders cannot be opened."
        val text = RestoreDialogText.message(body, notice, mode, folders)
        assertTrue(text.endsWith(folders))
        assertTrue(text.indexOf(folders) > text.indexOf(mode))
    }

    @Test
    fun `blank parts are dropped`() {
        assertEquals("$body$SEP$mode", RestoreDialogText.message(body, "", mode))
    }

    private companion object {
        const val SEP = RestoreDialogText.SEPARATOR
    }
}
