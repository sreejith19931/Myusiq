package com.music.myusiq.service

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.music.myusiq.testutil.FakePrefsContext
import com.music.myusiq.utils.MyusiqPrefs
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The background metadata pass follows its switch, even after a restore. */
class SettingsAuditTest {

    @Test
    fun `auto improve enable flag is the OR of the stored keys`() {
        val fake = FakePrefsContext()
        val ctx = fake.context
        val store = fake.store()
        store.values[MyusiqPrefs.KEY_AUTO_IMPROVE] = true
        assertTrue(JanitorAutoImprove.isEnabled(ctx))
        store.values[MyusiqPrefs.KEY_AUTO_IMPROVE] = false
        store.values[MyusiqPrefs.KEY_BACKGROUND_AUTO_SCAN] = true
        assertTrue(JanitorAutoImprove.isEnabled(ctx))
        store.values[MyusiqPrefs.KEY_BACKGROUND_AUTO_SCAN] = false
        assertTrue(!JanitorAutoImprove.isEnabled(ctx))
    }

    @Test
    fun `disabled worker returns success before scanning`() = runBlocking {
        val fake = FakePrefsContext()
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        every { context.getSharedPreferences(any(), any()) } answers {
            fake.store(firstArg<String>()).prefs
        }
        val worker = TestListenableWorkerBuilder<JanitorBackgroundWorker>(context).build()
        assertEquals(ListenableWorker.Result.success().toString(), worker.doWork().toString())
    }

    @Test
    fun `worker checks the setting before any file or scan work`() {
        val source = source("app/src/main/java/com/music/myusiq/service/JanitorBackgroundWorker.kt")
        val guard = source.indexOf("if (!JanitorAutoImprove.isEnabled(context))")
        val work = source.indexOf("removeStaleTempArt()")
        assertTrue(guard > 0)
        assertTrue(work > guard)
        assertTrue(source.contains("override suspend fun doWork(): ListenableWorker.Result"))
    }

    @Test
    fun `library settings schedule and cancel the single owner`() {
        val source = source("app/src/main/java/com/music/myusiq/ui/LibrarySettingsFragment.kt")
        assertTrue(source.contains("JanitorAutoImprove.ensureScheduled(appContext)"))
        assertTrue(source.contains("JanitorAutoImprove.cancel(appContext)"))
        assertTrue(source.contains("MyusiqPrefs.KEY_AUTO_IMPROVE"))
        assertTrue(source.contains("MyusiqPrefs.KEY_BACKGROUND_AUTO_SCAN"))
        val app = source("app/src/main/java/com/music/myusiq/MainApplication.kt")
        assertTrue(app.contains("JanitorAutoImprove.ensureScheduled(this)"))
    }

    private fun source(path: String): String {
        val f = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
        return f.readText()
    }
}
