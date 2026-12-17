package com.music.myusiq.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fresh-install folder rules: default Music, Next gating and safe blacklist. */
class SetupFolderPolicyTest {

    private val music = "/storage/emulated/0/Music"
    private val musicAlbum = "/storage/emulated/0/Music/Album"
    private val download = "/storage/emulated/0/Download"
    private val podcasts = "/storage/emulated/0/Podcasts"

    @Test
    fun `a fresh install defaults to the public Music folder`() {
        val selected = SetupFolderPolicy.defaultSelection(
            listOf(download, music, podcasts),
            music,
        )
        assertEquals(setOf(music), selected)
        assertTrue(SetupFolderPolicy.canContinue(true, selected))
    }

    @Test
    fun `a Music folder on another volume is the default when the public path is absent`() {
        val sdMusic = "/storage/1A2B-3C4D/Music"
        assertEquals(setOf(sdMusic), SetupFolderPolicy.defaultSelection(listOf(download, sdMusic), music))
    }

    @Test
    fun `without any Music folder every discovered folder stays included`() {
        assertEquals(
            setOf(download, podcasts),
            SetupFolderPolicy.defaultSelection(listOf(download, podcasts), music),
        )
    }

    @Test
    fun `with no discovered folder the default still points at Music`() {
        assertEquals(setOf(music), SetupFolderPolicy.defaultSelection(emptyList(), "$music/"))
    }

    @Test
    fun `Next is blocked until the scan is ready and a folder is selected`() {
        assertFalse(SetupFolderPolicy.canContinue(false, listOf(music)))
        assertFalse(SetupFolderPolicy.canContinue(true, emptyList()))
        assertFalse(SetupFolderPolicy.canContinue(false, emptyList()))
        assertTrue(SetupFolderPolicy.canContinue(true, listOf(music)))
    }

    @Test
    fun `an empty selection is never committed as a blacklist`() {
        assertNull(
            SetupFolderPolicy.blacklistForSelection(
                existingBlacklist = emptySet(),
                discoveredFolders = listOf(music, download),
                selectedFolders = emptyList(),
            ),
        )
        assertNull(
            SetupFolderPolicy.blacklistForSelection(
                existingBlacklist = setOf(download),
                discoveredFolders = listOf(music, download),
                selectedFolders = listOf("  "),
            ),
        )
    }

    @Test
    fun `selecting Music keeps its subfolders and excludes other folders`() {
        val blacklist = SetupFolderPolicy.blacklistForSelection(
            existingBlacklist = emptySet(),
            discoveredFolders = listOf(music, musicAlbum, download, podcasts),
            selectedFolders = listOf(music),
        )
        assertEquals(setOf(download, podcasts), blacklist)
        assertTrue(blacklist!!.none { PathMatch.isUnder(music.lowercase(), it.lowercase()) })
    }

    @Test
    fun `existing blacklist entries covering a selected folder are dropped`() {
        val blacklist = SetupFolderPolicy.blacklistForSelection(
            existingBlacklist = setOf("/storage/emulated/0", download),
            discoveredFolders = listOf(music, download),
            selectedFolders = listOf(music),
        )
        assertEquals(setOf(download), blacklist)
    }

    @Test
    fun `a deselected parent cannot veto an included child`() {
        val blacklist = SetupFolderPolicy.blacklistForSelection(
            existingBlacklist = emptySet(),
            discoveredFolders = listOf(music, musicAlbum, download),
            selectedFolders = listOf(musicAlbum),
        )
        assertEquals(setOf(download), blacklist)
    }

    @Test
    fun `a fresh install that runs without a choice keeps Music included`() {
        val selected = SetupFolderPolicy.defaultSelection(listOf(music, musicAlbum), music)
        val blacklist = SetupFolderPolicy.blacklistForSelection(
            emptySet(), listOf(music, musicAlbum), selected,
        )
        assertTrue(blacklist!!.isEmpty())
    }
}
