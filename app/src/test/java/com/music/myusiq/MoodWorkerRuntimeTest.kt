package com.music.myusiq

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.music.myusiq.service.MoodClassificationWorker
import com.music.myusiq.service.MoodWorkPolicy
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The real worker, built and run through the WorkManager test runtime.
 *
 * With no database behind the mock context the pass fails at its first query,
 * which is exactly the path that exists to be proven: a failure asks for
 * another attempt, and only up to [MoodWorkPolicy.MAX_RETRIES]; after that it
 * gives up instead of retrying forever.
 */
class MoodWorkerRuntimeTest {

    private val context = mockk<Context>(relaxed = true)

    private fun worker(runAttemptCount: Int) = TestListenableWorkerBuilder<MoodClassificationWorker>(context)
        .setRunAttemptCount(runAttemptCount)
        .build()

    @Test
    fun `a failed pass asks for another attempt`() = runBlocking {
        assertEquals(ListenableWorker.Result.retry().toString(), worker(0).doWork().toString())
    }

    @Test
    fun `a failed pass gives up at the retry cap`() = runBlocking {
        assertEquals(
            ListenableWorker.Result.failure().toString(),
            worker(MoodWorkPolicy.MAX_RETRIES).doWork().toString(),
        )
    }
}
