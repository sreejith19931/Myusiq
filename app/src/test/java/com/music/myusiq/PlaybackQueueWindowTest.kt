package com.music.myusiq

import android.content.Context
import android.media.AudioManager
import android.os.Environment
import android.os.Looper
import android.util.Log
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import com.music.myusiq.data.AppDatabase
import com.music.myusiq.data.dao.PlaylistDao
import com.music.myusiq.data.dao.SongDao
import com.music.myusiq.data.dao.SongHistoryDao
import com.music.myusiq.domain.models.Song
import com.music.myusiq.service.PlaybackPersistence
import com.music.myusiq.service.WidgetRendering
import com.music.myusiq.ui.viewmodels.ControllerRetryPolicy
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.QueueWindow
import com.music.myusiq.utils.PlatformUtils
import com.music.myusiq.utils.toMediaItem
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackQueueWindowTest {

    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = StandardTestDispatcher()

    private val application = mockk<MainApplication>(relaxed = true)
    private val persistence = mockk<PlaybackPersistence>(relaxed = true)
    private val database = mockk<AppDatabase>(relaxed = true)
    private val songDao = mockk<SongDao>(relaxed = true)
    private val playlistDao = mockk<PlaylistDao>(relaxed = true)
    private val songHistoryDao = mockk<SongHistoryDao>(relaxed = true)
    private val audioManager = mockk<AudioManager>(relaxed = true)
    private val mediaController = mockk<MediaController>(relaxed = true)
    private val mediaItem = mockk<MediaItem>(relaxed = true)

    private val created = mutableListOf<PlaybackViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockkStatic(Log::class)
        every { Log.d(any<String>(), any<String>()) } returns 0
        every { Log.i(any<String>(), any<String>()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.e(any<String>(), any<String>()) } returns 0
        every { Log.e(any<String>(), any<String>(), any<Throwable>()) } returns 0
        every { Log.v(any<String>(), any<String>()) } returns 0

        every { application.applicationContext } returns application
        every { application.packageName } returns "com.music.myusiq"

        mockkObject(DatabaseProvider)
        every { DatabaseProvider.getDatabase(any()) } returns database
        every { database.songDao() } returns songDao
        every { database.playlistDao() } returns playlistDao
        every { database.songHistoryDao() } returns songHistoryDao

        every { application.playbackPersistence } returns persistence
        every { application.getSystemService(Context.AUDIO_SERVICE) } returns audioManager

        mockkStatic(Environment::class)
        every { Environment.getExternalStorageDirectory() } returns File("/mock")

        mockkStatic(Looper::class)
        val mockLooper = mockk<Looper>(relaxed = true)
        every { Looper.getMainLooper() } returns mockLooper

        mockkObject(PlatformUtils)
        every { PlatformUtils.normalizePath(any()) } answers { it.invocation.args[0] as String }

        mockkStatic("com.music.myusiq.utils.TrackInfoExtensionsKt")
        // Production calls the no-arg overload; omit the optional argument here
        // too so both sides compile to toMediaItem$default and match.
        every { any<Song>().toMediaItem() } returns mediaItem
    }

    @After
    fun tearDown() {
        // The view model's init launches IO work that resumes on the test
        // Main dispatcher. Wait for those coroutines to complete while that
        // dispatcher is still installed; otherwise a slow IO resume lands
        // after resetMain() and fails the next test.
        created.forEach { runCatching { it.viewModelScope.cancel() } }
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            testDispatcher.scheduler.runCurrent()
            val allDone = created.all {
                it.viewModelScope.coroutineContext[Job]?.isCompleted != false
            }
            if (allDone) break
            Thread.sleep(10)
        }
        testDispatcher.scheduler.runCurrent()
        created.clear()
        Dispatchers.resetMain()
        unmockkAll()
    }

    // ---- H7: retry policy ----

    @Test
    fun `retry policy allows five attempts with capped exponential delay`() {
        for (attempt in 0..4) {
            assertTrue("attempt $attempt should retry", ControllerRetryPolicy.shouldRetry(attempt))
        }
        assertFalse(ControllerRetryPolicy.shouldRetry(5))
        assertFalse(ControllerRetryPolicy.shouldRetry(-1))

        assertEquals(500L, ControllerRetryPolicy.delayMs(0))
        assertEquals(1_000L, ControllerRetryPolicy.delayMs(1))
        assertEquals(2_000L, ControllerRetryPolicy.delayMs(2))
        assertEquals(4_000L, ControllerRetryPolicy.delayMs(3))
        assertEquals(8_000L, ControllerRetryPolicy.delayMs(4))
        assertEquals(8_000L, ControllerRetryPolicy.delayMs(5))
        assertEquals(8_000L, ControllerRetryPolicy.delayMs(99))
        assertEquals(500L, ControllerRetryPolicy.delayMs(-1))
    }

    // ---- M26: shared artist line ----

    @Test
    fun `artist line shows the sleep badge for both widgets`() {
        assertEquals("Artist", WidgetRendering.artistLine("Artist", null))
        assertEquals("Sleep · 5m", WidgetRendering.artistLine("", "Sleep · 5m"))
        assertEquals("Sleep · 5m", WidgetRendering.artistLine("   ", "Sleep · 5m"))
        assertEquals("Artist · Sleep · 5m", WidgetRendering.artistLine("Artist", "Sleep · 5m"))
    }

    // ---- M13: widget snapshot tokens ----

    @Test
    fun `older widget snapshot token is dropped after a newer update or widget removal`() {
        val first = WidgetRendering.nextSnapshotToken(4242)
        assertTrue(WidgetRendering.isCurrentSnapshot(4242, first))

        val second = WidgetRendering.nextSnapshotToken(4242)
        assertTrue(second != first)
        assertFalse("stale artwork load must be ignored", WidgetRendering.isCurrentSnapshot(4242, first))
        assertTrue(WidgetRendering.isCurrentSnapshot(4242, second))

        WidgetRendering.forgetWidget(4242)
        assertFalse(WidgetRendering.isCurrentSnapshot(4242, second))
    }

    // ---- M27: per-widget artwork cache ----

    @Test
    fun `widget art cache misses on a different track and caches the no-art result`() {
        val songA = song(1L, 10L, "/music/a.mp3")
        val songB = song(2L, 20L, "/music/b.mp3")
        WidgetRendering.forgetWidget(777)

        assertNull(WidgetRendering.cachedArt(777, songA))

        WidgetRendering.rememberArt(777, songA, null)
        val cachedNoArt = WidgetRendering.cachedArt(777, songA)
        assertTrue(cachedNoArt != null && cachedNoArt.bitmap == null)

        assertNull("different song must not reuse cached art", WidgetRendering.cachedArt(777, songB))

        WidgetRendering.rememberArt(777, songB, mockk(relaxed = true))
        assertTrue(WidgetRendering.cachedArt(777, songB)?.bitmap != null)
        WidgetRendering.forgetWidget(777)
        assertNull(WidgetRendering.cachedArt(777, songB))
    }

    // ---- H5: queue edits larger than the controller window ----

    @Test
    fun `insert next on a 1500 song queue rebuilds the window around the playing song`() = runTest(testDispatcher) {
        val songs = songs(1500)
        val playingIndex = 700
        val vm = viewModel()
        prepareQueue(vm, songs, playingIndex, windowStart = 200, controllerCount = QueueWindow.MAX_SIZE)

        val newSong = song(9001L, 9001L, "/music/new.mp3")
        vm.insertIntoQueueNext(newSong)
        advanceUntilIdle()

        assertEquals(1501, vm.currentQueue.value.size)
        assertEquals(playingIndex, vm.currentSongIndex.value)
        assertEquals(playingIndex, vm.currentQueue.value.indexOfFirst { it.id == songs[playingIndex].id })
        assertEquals(playingIndex + 1, vm.currentQueue.value.indexOfFirst { it.id == newSong.id })
        assertEquals(200, queueWindowStart(vm))

        verify(exactly = 1) {
            mediaController.setMediaItems(match { it.size == QueueWindow.MAX_SIZE }, 500, any())
        }
        verify(exactly = 0) { mediaController.addMediaItem(any(), any<MediaItem>()) }
    }

    @Test
    fun `append on a 1500 song queue rebuilds instead of adding past the window`() = runTest(testDispatcher) {
        val songs = songs(1500)
        val playingIndex = 700
        val vm = viewModel()
        prepareQueue(vm, songs, playingIndex, windowStart = 200, controllerCount = QueueWindow.MAX_SIZE)

        val newSong = song(9002L, 9002L, "/music/end.mp3")
        vm.appendToQueue(newSong)
        advanceUntilIdle()

        assertEquals(1501, vm.currentQueue.value.size)
        assertEquals(1500, vm.currentQueue.value.indexOfFirst { it.id == newSong.id })
        assertEquals(playingIndex, vm.currentSongIndex.value)
        assertEquals(200, queueWindowStart(vm))

        verify(exactly = 1) {
            mediaController.setMediaItems(match { it.size == QueueWindow.MAX_SIZE }, 500, any())
        }
        verify(exactly = 0) { mediaController.addMediaItem(any<MediaItem>()) }
    }

    @Test
    fun `delete before the playing song on a 1500 song queue shifts the window`() = runTest(testDispatcher) {
        val songs = songs(1500)
        val playingIndex = 700
        val vm = viewModel()
        prepareQueue(vm, songs, playingIndex, windowStart = 200, controllerCount = QueueWindow.MAX_SIZE)

        vm.deleteTrackFromQueue(300)
        advanceUntilIdle()

        assertEquals(1499, vm.currentQueue.value.size)
        assertEquals(playingIndex - 1, vm.currentSongIndex.value)
        assertEquals(songs[playingIndex].id, vm.currentQueue.value[vm.currentSongIndex.value].id)
        // 1499 tracks, playing at 699 -> window starts at 699 - 500 = 199.
        assertEquals(199, queueWindowStart(vm))

        verify(exactly = 1) {
            mediaController.setMediaItems(match { it.size == QueueWindow.MAX_SIZE }, 500, any())
        }
        verify(exactly = 0) { mediaController.removeMediaItem(any()) }
    }

    @Test
    fun `reorder on a 1500 song queue rebuilds the window instead of moving outside it`() = runTest(testDispatcher) {
        val songs = songs(1500)
        val playingIndex = 700
        val vm = viewModel()
        prepareQueue(vm, songs, playingIndex, windowStart = 200, controllerCount = QueueWindow.MAX_SIZE)

        vm.reorderQueueTracks(100, 1200)
        advanceUntilIdle()

        assertEquals(playingIndex, vm.currentSongIndex.value)
        assertEquals(200, queueWindowStart(vm))
        verify(exactly = 1) {
            mediaController.setMediaItems(match { it.size == QueueWindow.MAX_SIZE }, 500, any())
        }
        verify(exactly = 0) { mediaController.moveMediaItem(any(), any()) }
    }

    @Test
    fun `small queue edits stay in place on the controller`() = runTest(testDispatcher) {
        val songs = songs(5)
        val vm = viewModel()
        var controllerCount = 5
        prepareQueue(vm, songs, playingIndex = 1, windowStart = 0, controllerCount = controllerCount)
        every { mediaController.mediaItemCount } answers { controllerCount }
        // The reorder resync reads the controller window back; give it the
        // real MediaItems so the window matches the logical queue.
        every { mediaController.getMediaItemAt(any()) } answers {
            val index = firstArg<Int>()
            MediaItem.Builder().setMediaId(vm.currentQueue.value[index].id.toString()).build()
        }

        val next = song(9003L, 9003L, "/music/next.mp3")
        vm.insertIntoQueueNext(next)
        controllerCount++
        assertEquals(2, vm.currentQueue.value.indexOfFirst { it.id == next.id })
        assertEquals(1, vm.currentSongIndex.value)
        verify(exactly = 1) { mediaController.addMediaItem(2, mediaItem) }

        val last = song(9004L, 9004L, "/music/last.mp3")
        vm.appendToQueue(last)
        controllerCount++
        assertEquals(7, vm.currentQueue.value.size)
        verify(exactly = 1) { mediaController.addMediaItem(mediaItem) }

        vm.deleteTrackFromQueue(3)
        controllerCount--
        assertEquals(6, vm.currentQueue.value.size)
        verify(exactly = 1) { mediaController.removeMediaItem(3) }

        vm.reorderQueueTracks(1, 3)
        verify(exactly = 1) { mediaController.moveMediaItem(1, 3) }

        verify(exactly = 0) { mediaController.setMediaItems(any<List<MediaItem>>(), any(), any()) }
    }

    // ---- H6: only the newest play request applies ----

    @Test
    fun `rapid playSong requests apply only the latest window`() = runTest(testDispatcher) {
        val firstList = songs(5)
        val secondList = songs(1500)
        val vm = viewModel()
        setField(vm, "mediaController", mediaController)

        vm.playSong(firstList, 0)
        vm.playSong(secondList, 750)

        advanceUntilIdle()

        assertEquals(secondList, vm.currentQueue.value)
        assertEquals(750, vm.currentSongIndex.value)
        // 1500 tracks, index 750 -> window starts at 250.
        assertEquals(250, queueWindowStart(vm))
        assertEquals(secondList[750].id, vm.currentPlayingSong.value?.id)

        verify(exactly = 1) {
            mediaController.setMediaItems(match { it.size == QueueWindow.MAX_SIZE }, 500, C.TIME_UNSET)
        }
    }

    // ---- helpers ----

    private fun viewModel(): PlaybackViewModel =
        PlaybackViewModel(application).also {
            created.add(it)
            it.playMappingDispatcher = testDispatcher
        }

    private fun prepareQueue(
        vm: PlaybackViewModel,
        songs: List<Song>,
        playingIndex: Int,
        windowStart: Int,
        controllerCount: Int,
    ) {
        setField(vm, "mediaController", mediaController)
        queueFlow(vm).value = songs
        songIndexFlow(vm).value = playingIndex
        playingSongFlow(vm).value = songs[playingIndex]
        setField(vm, "queueWindowStart", windowStart)
        every { mediaController.mediaItemCount } returns controllerCount
    }

    private fun queueWindowStart(vm: PlaybackViewModel): Int =
        getField(vm, "queueWindowStart") as Int

    @Suppress("UNCHECKED_CAST")
    private fun queueFlow(vm: PlaybackViewModel): MutableStateFlow<List<Song>> =
        getField(vm, "_currentQueue") as MutableStateFlow<List<Song>>

    @Suppress("UNCHECKED_CAST")
    private fun songIndexFlow(vm: PlaybackViewModel): MutableStateFlow<Int> =
        getField(vm, "_currentSongIndex") as MutableStateFlow<Int>

    @Suppress("UNCHECKED_CAST")
    private fun playingSongFlow(vm: PlaybackViewModel): MutableStateFlow<Song?> =
        getField(vm, "_currentPlayingSong") as MutableStateFlow<Song?>

    private fun getField(vm: PlaybackViewModel, name: String): Any? {
        val field = PlaybackViewModel::class.java.getDeclaredField(name)
        field.isAccessible = true
        return field.get(vm)
    }

    private fun setField(vm: PlaybackViewModel, name: String, value: Any?) {
        val field = PlaybackViewModel::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.set(vm, value)
    }

    private fun songs(count: Int): List<Song> =
        (1..count).map { song(it.toLong(), it.toLong(), "/music/$it.mp3") }

    private fun song(id: Long, albumId: Long, path: String): Song = Song(
        id = id,
        title = "Song $id",
        artist = "Artist $id",
        path = path,
        duration = 180_000,
        albumId = albumId,
        album = "Album $albumId",
    )
}
