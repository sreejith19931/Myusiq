package com.music.myusiq

import com.music.myusiq.utils.UpdateDownloadState
import com.music.myusiq.utils.UpdateDownloadState.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UpdateDownloadStateTest {

    @Before
    fun resetState() {
        UpdateDownloadState.reset()
    }

    @Test
    fun `a new check starts from idle`() {
        assertEquals(Phase.IDLE, UpdateDownloadState.phase.value)
        assertFalse(UpdateDownloadState.isDownloading())
    }

    @Test
    fun `a download in progress is shown as downloading`() {
        UpdateDownloadState.set(Phase.DOWNLOADING)

        assertTrue(UpdateDownloadState.isDownloading())
    }

    @Test
    fun `a failed download leaves the downloading state`() {
        UpdateDownloadState.set(Phase.DOWNLOADING)
        UpdateDownloadState.set(Phase.FAILED)

        assertFalse(UpdateDownloadState.isDownloading())
        assertEquals(Phase.FAILED, UpdateDownloadState.phase.value)
    }

    @Test
    fun `a retry goes back to downloading and can finish`() {
        UpdateDownloadState.set(Phase.DOWNLOADING)
        UpdateDownloadState.set(Phase.FAILED)

        UpdateDownloadState.set(Phase.DOWNLOADING)
        assertTrue(UpdateDownloadState.isDownloading())

        UpdateDownloadState.set(Phase.HANDED_TO_INSTALLER)
        assertFalse(UpdateDownloadState.isDownloading())
    }

    @Test
    fun `the state resets to idle so the next check can ask again`() {
        UpdateDownloadState.set(Phase.DOWNLOADING)
        UpdateDownloadState.set(Phase.FAILED)

        UpdateDownloadState.reset()

        assertEquals(Phase.IDLE, UpdateDownloadState.phase.value)
        assertFalse(UpdateDownloadState.isDownloading())
    }
}
