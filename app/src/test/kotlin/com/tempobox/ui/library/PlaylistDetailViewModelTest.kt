package com.tempobox.ui.library

import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.tempobox.library.PlaylistRepository
import com.tempobox.model.Playlist
import com.tempobox.model.SmartRule
import com.tempobox.model.SortKey
import com.tempobox.model.SortSpec
import com.tempobox.model.Track
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * Pins the playlist-detail sorting contract: the chosen sort only changes the
 * displayed list, and the stored playlist order is never written back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistDetailViewModelTest {

    private val playlistRepository: PlaylistRepository = mockk(relaxed = true)
    private val sortState = SubviewSortState()
    private val collectors = mutableListOf<Job>()

    private val playlist = Playlist(id = 1, name = "Mix")
    private val stored = listOf(
        Track(id = 3, filePath = "/c.mp3", title = "Charlie"),
        Track(id = 1, filePath = "/a.mp3", title = "Alpha"),
        Track(id = 2, filePath = "/b.mp3", title = "Bravo"),
    )

    private lateinit var viewModel: PlaylistDetailViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { playlistRepository.getPlaylist(1) } returns playlist
        every { playlistRepository.observePlaylistTracks(playlist) } returns flowOf(stored)
        viewModel = PlaylistDetailViewModel(
            SavedStateHandle(mapOf("id" to 1L)),
            playlistRepository,
            sortState,
        )
        // Keep the WhileSubscribed flows hot, as the screen would.
        collectors += CoroutineScope(UnconfinedTestDispatcher()).launch {
            viewModel.tracks.collect {}
        }
        collectors += CoroutineScope(UnconfinedTestDispatcher()).launch {
            viewModel.rows.collect {}
        }
    }

    @After
    fun tearDown() {
        collectors.forEach(Job::cancel)
        Dispatchers.resetMain()
    }

    @Test
    fun `default sort shows the stored playlist order`() {
        assertThat(viewModel.tracks.value.map { it.id }).containsExactly(3L, 1L, 2L).inOrder()
    }

    @Test
    fun `a view sort reorders the display but never writes the playlist`() {
        viewModel.setTracksSort(SortSpec(SortKey.ALPHABETICAL, ascending = true))

        assertThat(viewModel.tracks.value.map { it.title })
            .containsExactly("Alpha", "Bravo", "Charlie").inOrder()
        coVerify(exactly = 0) { playlistRepository.replacePlaylistTracks(any(), any()) }
    }

    @Test
    fun `removeEntry under a view sort removes the right stored entry`() {
        viewModel.setTracksSort(SortSpec(SortKey.ALPHABETICAL, ascending = true))

        // Displayed row 0 is "Alpha" (id 1); stored order must lose id 1 only.
        viewModel.removeEntry(0)

        coVerify { playlistRepository.replacePlaylistTracks(1, listOf(3L, 2L)) }
    }

    @Test
    fun `removeEntry in stored order removes by position`() {
        viewModel.removeEntry(1)
        coVerify { playlistRepository.replacePlaylistTracks(1, listOf(3L, 2L)) }
    }

    @Test
    fun `search filters the display and never writes the playlist`() {
        viewModel.setSearchQuery("alp")
        assertThat(viewModel.tracks.value.map { it.title }).containsExactly("Alpha")

        viewModel.setSearchQuery("")
        assertThat(viewModel.tracks.value).hasSize(3)
        coVerify(exactly = 0) { playlistRepository.replacePlaylistTracks(any(), any()) }
    }

    @Test
    fun `removeEntry under an active search removes the right stored entry`() {
        viewModel.setSearchQuery("bravo")

        // Displayed row 0 is "Bravo" (id 2); stored order must lose id 2 only.
        viewModel.removeEntry(0)

        coVerify { playlistRepository.replacePlaylistTracks(1, listOf(3L, 1L)) }
    }

    // ------------------------------------------------------------------ drag to reorder

    @Test
    fun `a drag in stored order rewrites the playlist once with the moved entry`() {
        assertThat(viewModel.canReorder.value).isTrue()

        // "Charlie" (id 3) dragged from the top to the bottom.
        viewModel.moveEntry(from = 0, to = 2, trackId = 3)

        coVerify(exactly = 1) { playlistRepository.replacePlaylistTracks(1, listOf(1L, 2L, 3L)) }
    }

    @Test
    fun `a view sort or a search turns reordering off`() {
        viewModel.setTracksSort(SortSpec(SortKey.ALPHABETICAL, ascending = true))
        assertThat(viewModel.canReorder.value).isFalse()
        viewModel.moveEntry(from = 0, to = 2, trackId = 1)

        viewModel.setTracksSort(SortSpec(SortKey.PLAYLIST_ORDER, ascending = false))
        assertThat(viewModel.canReorder.value).isFalse()

        viewModel.setTracksSort(SortSpec(SortKey.PLAYLIST_ORDER, ascending = true))
        viewModel.setSearchQuery("alp")
        assertThat(viewModel.canReorder.value).isFalse()
        viewModel.moveEntry(from = 0, to = 1, trackId = 1)

        coVerify(exactly = 0) { playlistRepository.replacePlaylistTracks(any(), any()) }
    }

    @Test
    fun `a smart playlist cannot be reordered`() {
        val smart = Playlist(id = 2, name = "Auto", smartRule = SmartRule.AllOf(emptyList()))
        coEvery { playlistRepository.getPlaylist(2) } returns smart
        every { playlistRepository.observePlaylistTracks(smart) } returns flowOf(stored)
        val smartViewModel = PlaylistDetailViewModel(
            SavedStateHandle(mapOf("id" to 2L)),
            playlistRepository,
            sortState,
        )

        assertThat(smartViewModel.canReorder.value).isFalse()
        smartViewModel.moveEntry(from = 0, to = 2, trackId = 3)
        coVerify(exactly = 0) { playlistRepository.replacePlaylistTracks(any(), any()) }
    }

    @Test
    fun `a drop whose start no longer holds the dragged track is skipped`() {
        viewModel.moveEntry(from = 0, to = 2, trackId = 2)
        coVerify(exactly = 0) { playlistRepository.replacePlaylistTracks(any(), any()) }
    }

    @Test
    fun `rows get distinct keys when a track is listed twice`() {
        val a = Track(id = 7, filePath = "/a.mp3", title = "A")
        val b = Track(id = 8, filePath = "/b.mp3", title = "B")
        assertThat(PlaylistRow.of(listOf(a, b, a)).map { it.key })
            .containsExactly("7#1", "8#1", "7#2").inOrder()
    }
}
