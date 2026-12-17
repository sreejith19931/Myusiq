package com.music.myusiq

import com.music.myusiq.data.MusicRepository
import com.music.myusiq.data.PlaylistSnapshot
import com.music.myusiq.data.dao.PlaylistDao
import com.music.myusiq.data.dao.SongDao
import com.music.myusiq.data.dao.SongHistoryDao
import com.music.myusiq.data.MusicScanner
import com.music.myusiq.domain.models.Playlist
import com.music.myusiq.domain.models.PlaylistTrackCrossRef
import io.mockk.MockKAnnotations
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.impl.annotations.MockK
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/** I5: manual playlist order survives restore and reorder, and playback reads it in order. */
class PlaylistOrderingTest {

    @MockK(relaxed = true)
    lateinit var songDao: SongDao

    @MockK(relaxed = true)
    lateinit var playlistDao: PlaylistDao

    @MockK(relaxed = true)
    lateinit var songHistoryDao: SongHistoryDao

    @MockK(relaxed = true)
    lateinit var scanner: MusicScanner

    private lateinit var repository: MusicRepository

    @Before
    fun setUp() {
        MockKAnnotations.init(this)
        repository = MusicRepository(songDao, playlistDao, songHistoryDao, scanner)
    }

    @After
    fun tearDown() {
        io.mockk.unmockkAll()
    }

    @Test
    fun `restoring a deleted playlist keeps the manual order`() = runTest {
        coEvery { playlistDao.getPlaylistByIdSync(1L) } returns Playlist(id = 1L, name = "Drive")
        coEvery { playlistDao.getOrderedPlaylistTrackIdsSync(1L) } returns listOf("c", "a", "b")
        coEvery { playlistDao.createPlaylist(any()) } returns 9L
        val inserted = slot<List<PlaylistTrackCrossRef>>()
        coEvery { playlistDao.insertPlaylistTrackCrossRefs(capture(inserted)) } returns Unit

        val snapshot = repository.snapshotPlaylist(1L)!!
        repository.restorePlaylist(snapshot)

        assertEquals(listOf("c", "a", "b"), inserted.captured.sortedBy { it.position }.map { it.trackId })
        assertEquals(listOf(0, 1, 2), inserted.captured.sortedBy { it.position }.map { it.position })
    }

    @Test
    fun `reordering forwards the dragged order to the dao`() = runTest {
        val order = listOf("b", "c", "a")
        repository.reorderPlaylistTracks(1L, order)

        coVerify { playlistDao.reorderPlaylistTracks(1L, order) }
    }

    @Test
    fun `the ordered playlist query sorts by position and reorder writes indices`() {
        val dao = file("shared/src/commonMain/kotlin/com/music/myusiq/data/dao/PlaylistDao.kt").readText()
        assertTrue(
            "playlist playback query must order by r.position",
            dao.contains("ORDER BY r.position"),
        )
        assertTrue(
            "reorder must write each track's index as its position",
            dao.contains("trackIds.forEachIndexed { index, trackId ->") &&
                dao.contains("setPlaylistTrackPosition(playlistId, trackId, index)"),
        )
    }

    @Test
    fun `reordered positions round-trip through sqlite`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            connection.createStatement().use { st ->
                st.execute("CREATE TABLE library_tracks (id TEXT PRIMARY KEY, title TEXT NOT NULL)")
                st.execute(
                    "CREATE TABLE playlist_track_cross_ref (playlistId INTEGER NOT NULL, trackId TEXT NOT NULL, " +
                        "position INTEGER NOT NULL, PRIMARY KEY (playlistId, trackId))"
                )
                st.execute("INSERT INTO library_tracks VALUES ('a', 'A'), ('b', 'B'), ('c', 'C')")
                st.execute("INSERT INTO playlist_track_cross_ref VALUES (1, 'a', 0), (1, 'b', 1), (1, 'c', 2)")
            }
            // Same statements the DAO runs for reorderPlaylistTracks(1, [b, c, a]).
            listOf("b", "c", "a").forEachIndexed { index, trackId ->
                connection.prepareStatement(
                    "UPDATE playlist_track_cross_ref SET position = ? WHERE playlistId = 1 AND trackId = ?"
                ).use { ps ->
                    ps.setInt(1, index)
                    ps.setString(2, trackId)
                    ps.executeUpdate()
                }
            }
            val order = mutableListOf<String>()
            connection.createStatement().use { st ->
                st.executeQuery(
                    "SELECT t.id FROM library_tracks t INNER JOIN playlist_track_cross_ref r ON t.id = r.trackId " +
                        "WHERE r.playlistId = 1 ORDER BY r.position"
                ).use { rs ->
                    while (rs.next()) order.add(rs.getString(1))
                }
            }
            assertEquals(listOf("b", "c", "a"), order)
        }
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File("../$path")
}
