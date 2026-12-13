package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Two restore fixes: mood profiles are written on MERGE too, and a replace
 * offers the restart that applies the restored theme, language and EQ.
 */
class RestoreContractTest {

    @Test
    fun `merge writes the mood profiles`() {
        val source = file("app/src/main/java/com/music/myusiq/utils/BackupManager.kt").readText()
        val profiles = source.indexOf("upsertMoodProfile")
        val names = source.indexOf("if (mode == RestoreMode.REPLACE) {")
        assertTrue(profiles > 0)
        assertTrue("the profiles must not sit behind REPLACE", profiles > names + 200)
    }

    @Test
    fun `a replace offers the restart`() {
        val source = file("app/src/main/java/com/music/myusiq/ui/MaintenanceSettingsFragment.kt").readText()
        assertTrue(source.contains("showRestartDialog()"))
        assertTrue(source.contains("R.string.restart_now"))
        assertTrue(
            file("app/src/main/res/values/strings.xml").readText().contains("name=\"restart_now\""),
        )
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File("../$path")
}
