package com.tempobox.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Tab
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.tempobox.model.LibrarySubview
import com.tempobox.model.ViewLayout
import com.tempobox.model.sortKeys
import com.tempobox.ui.components.ActionDialogHost
import com.tempobox.ui.components.DragHandle
import com.tempobox.ui.components.FastScrollLazyColumn
import com.tempobox.ui.components.SearchIconButton
import com.tempobox.ui.components.SearchTitleField
import com.tempobox.ui.components.SortMenuButton
import com.tempobox.ui.components.TrackRow
import com.tempobox.ui.components.rememberDragOrder
import sh.calvin.reorderable.ReorderableItem

/**
 * Detail screens share one scaffold: back button, search, play/shuffle and
 * the same sort menu as the main tabs in the bar, the standard action layer,
 * and the same tab/list building blocks as the main library (no duplicated
 * list logic). [sortMenu] is a slot because tabbed details (artist, genre)
 * swap the menu with the active tab. Search mirrors the main tabs: the icon
 * swaps the title for a field whose query the detail ViewModel holds, and it
 * resets when the screen is left (the ViewModel dies on back navigation).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailScaffold(
    title: String,
    item: LibraryItem?,
    actions: LibraryActionsViewModel,
    onBack: () -> Unit,
    searchQuery: String = "",
    onSearchQueryChange: (String) -> Unit = {},
    sortMenu: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    var searching by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                if (searching) {
                    SearchTitleField(
                        query = searchQuery,
                        onQueryChange = onSearchQueryChange,
                        onClose = {
                            searching = false
                            onSearchQueryChange("")
                        },
                    )
                } else {
                    Text(title, maxLines = 1)
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
            actions = {
                if (!searching) {
                    SearchIconButton(onClick = { searching = true })
                }
                if (item != null) {
                    IconButton(onClick = { actions.play(item) }) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Play $title")
                    }
                    IconButton(onClick = { actions.shuffle(item) }) {
                        Icon(Icons.Filled.Shuffle, contentDescription = "Shuffle $title")
                    }
                }
                // Rightmost, where the main tabs put it.
                sortMenu()
            },
        )
        content()
    }
    ActionDialogHost(actions)
}

/** The scaffold's sort slot for one subview, bound to its session sort state. */
@Composable
private fun SubviewSortMenu(
    view: LibrarySubview,
    current: com.tempobox.model.SortSpec,
    onChange: (com.tempobox.model.SortSpec) -> Unit,
) {
    SortMenuButton(current = current, onChange = onChange, keys = view.sortKeys())
}

// --------------------------------------------------------------------- artist

/** Artist page: albums grid + "All tracks" tab (product spec). */
@Composable
fun ArtistDetailScreen(
    name: String,
    onBack: () -> Unit,
    onOpenAlbum: (String, String) -> Unit,
) {
    val viewModel: ArtistDetailViewModel = hiltViewModel()
    val actions: LibraryActionsViewModel = hiltViewModel()
    val libraryViewModel: LibraryViewModel = hiltViewModel()

    val albums by viewModel.albums.collectAsState()
    val tracks by viewModel.tracks.collectAsState()
    val albumsSort by viewModel.albumsSort.collectAsState()
    val tracksSort by viewModel.tracksSort.collectAsState()
    val ui by libraryViewModel.uiSettings.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    val artistItem = albums.firstOrNull()?.let {
        LibraryItem.ArtistItem(
            com.tempobox.model.AlbumArtist(
                name = viewModel.name,
                albumCount = albums.size,
                trackCount = tracks.size,
            ),
            byAlbumArtist = viewModel.byAlbumArtist,
        )
    }

    DetailScaffold(
        title = viewModel.name,
        item = artistItem,
        actions = actions,
        onBack = onBack,
        searchQuery = viewModel.searchQuery.collectAsState().value,
        onSearchQueryChange = viewModel::setSearchQuery,
        sortMenu = {
            if (tab == 0) {
                SubviewSortMenu(LibrarySubview.ARTIST_ALBUMS, albumsSort, viewModel::setAlbumsSort)
            } else {
                SubviewSortMenu(LibrarySubview.ARTIST_TRACKS, tracksSort, viewModel::setTracksSort)
            }
        },
    ) {
        SecondaryTabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Albums") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("All tracks") })
        }
        if (tab == 0) {
            AlbumsTab(
                albums = albums,
                layout = ViewLayout.CARD,
                actions = actions,
                swipeLeft = ui.swipeLeft,
                swipeRight = ui.swipeRight,
                onOpenAlbum = onOpenAlbum,
            )
        } else {
            TracksTab(
                tracks = tracks,
                actions = actions,
                swipeLeft = ui.swipeLeft,
                swipeRight = ui.swipeRight,
            )
        }
    }
}

// --------------------------------------------------------------------- album

@Composable
fun AlbumDetailScreen(
    albumArtist: String,
    album: String,
    onBack: () -> Unit,
) {
    val viewModel: AlbumDetailViewModel = hiltViewModel()
    val actions: LibraryActionsViewModel = hiltViewModel()
    val libraryViewModel: LibraryViewModel = hiltViewModel()

    val tracks by viewModel.tracks.collectAsState()
    val tracksSort by viewModel.tracksSort.collectAsState()
    val ui by libraryViewModel.uiSettings.collectAsState()

    val albumItem = tracks.firstOrNull()?.let { first ->
        LibraryItem.AlbumItem(
            com.tempobox.model.Album(
                name = viewModel.album,
                albumArtist = viewModel.albumArtist,
                year = first.year,
                trackCount = tracks.size,
                durationMs = tracks.sumOf { it.durationMs },
                artworkTrackPath = tracks.firstOrNull { it.hasEmbeddedArt }?.filePath,
                dateAddedMs = 0,
                dateModifiedMs = 0,
            ),
        )
    }

    DetailScaffold(
        title = viewModel.album,
        item = albumItem,
        actions = actions,
        onBack = onBack,
        searchQuery = viewModel.searchQuery.collectAsState().value,
        onSearchQueryChange = viewModel::setSearchQuery,
        sortMenu = {
            SubviewSortMenu(LibrarySubview.ALBUM_TRACKS, tracksSort, viewModel::setTracksSort)
        },
    ) {
        TracksTab(
            tracks = tracks,
            actions = actions,
            swipeLeft = ui.swipeLeft,
            swipeRight = ui.swipeRight,
        )
    }
}

// --------------------------------------------------------------------- genre

/** Genre page, sub-browsable by Artists / Albums / Tracks. */
@Composable
fun GenreDetailScreen(
    name: String,
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenAlbum: (String, String) -> Unit,
) {
    val viewModel: GenreDetailViewModel = hiltViewModel()
    val actions: LibraryActionsViewModel = hiltViewModel()
    val libraryViewModel: LibraryViewModel = hiltViewModel()

    val artists by viewModel.artists.collectAsState()
    val albums by viewModel.albums.collectAsState()
    val tracks by viewModel.tracks.collectAsState()
    val artistsSort by viewModel.artistsSort.collectAsState()
    val albumsSort by viewModel.albumsSort.collectAsState()
    val tracksSort by viewModel.tracksSort.collectAsState()
    val ui by libraryViewModel.uiSettings.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    val genreItem = LibraryItem.GenreItem(
        com.tempobox.model.Genre(name = viewModel.name, trackCount = tracks.size, albumCount = albums.size),
    )

    DetailScaffold(
        title = viewModel.name,
        item = genreItem,
        actions = actions,
        onBack = onBack,
        searchQuery = viewModel.searchQuery.collectAsState().value,
        onSearchQueryChange = viewModel::setSearchQuery,
        sortMenu = {
            when (tab) {
                0 -> SubviewSortMenu(LibrarySubview.GENRE_ARTISTS, artistsSort, viewModel::setArtistsSort)
                1 -> SubviewSortMenu(LibrarySubview.GENRE_ALBUMS, albumsSort, viewModel::setAlbumsSort)
                else -> SubviewSortMenu(LibrarySubview.GENRE_TRACKS, tracksSort, viewModel::setTracksSort)
            }
        },
    ) {
        SecondaryTabRow(selectedTabIndex = tab) {
            listOf("Artists", "Albums", "Tracks").forEachIndexed { index, label ->
                Tab(selected = tab == index, onClick = { tab = index }, text = { Text(label) })
            }
        }
        when (tab) {
            0 -> FastScrollLazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(artists, key = { _, a -> a.name }) { _, artist ->
                    com.tempobox.ui.components.CollectionRow(
                        item = LibraryItem.ArtistItem(artist),
                        title = artist.name,
                        subtitle = "${artist.albumCount} albums · ${artist.trackCount} tracks",
                        actions = actions,
                        artwork = {
                            com.tempobox.ui.components.CollageArt(
                                trackPaths = artist.artworkTrackPaths,
                                modifier = Modifier.size(48.dp),
                                cornerRadius = 8,
                            )
                        },
                        onOpen = { onOpenArtist(artist.name) },
                    )
                }
            }
            1 -> AlbumsTab(
                albums = albums,
                layout = ViewLayout.LIST,
                actions = actions,
                swipeLeft = ui.swipeLeft,
                swipeRight = ui.swipeRight,
                onOpenAlbum = onOpenAlbum,
            )
            else -> TracksTab(tracks, actions, ui.swipeLeft, ui.swipeRight)
        }
    }
}

// --------------------------------------------------------------------- playlist

@Composable
fun PlaylistDetailScreen(
    playlistId: Long,
    onBack: () -> Unit,
) {
    val viewModel: PlaylistDetailViewModel = hiltViewModel()
    val actions: LibraryActionsViewModel = hiltViewModel()

    val playlist by viewModel.playlist.collectAsState()
    val tracks by viewModel.tracks.collectAsState()
    val tracksSort by viewModel.tracksSort.collectAsState()
    val rows by viewModel.rows.collectAsState()
    val canReorder by viewModel.canReorder.collectAsState()

    val item = playlist?.let { LibraryItem.PlaylistItem(it) }

    DetailScaffold(
        title = playlist?.name ?: "Playlist",
        item = item,
        actions = actions,
        onBack = onBack,
        searchQuery = viewModel.searchQuery.collectAsState().value,
        onSearchQueryChange = viewModel::setSearchQuery,
        sortMenu = {
            // View-only: changes how the list reads, never the stored order.
            SubviewSortMenu(LibrarySubview.PLAYLIST_TRACKS, tracksSort, viewModel::setTracksSort)
        },
    ) {
        if (playlist?.ruleBroken == true) {
            Text(
                "This auto playlist's rule could not be loaded, so its tracks can't be " +
                    "shown. The stored rule is kept; recreating the playlist replaces it.",
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(12.dp),
            )
        } else if (playlist?.isSmart == true) {
            Text(
                "Auto playlist — updates automatically as your library changes.",
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp),
            )
        }
        val listState = rememberLazyListState()
        val (shownRows, dragOrder, reorderState) = rememberDragOrder(rows, listState) { it.key }
        FastScrollLazyColumn(Modifier.fillMaxSize(), state = listState) {
            itemsIndexed(shownRows, key = { _, row -> row.key }) { index, row ->
                ReorderableItem(reorderState, key = row.key, enabled = canReorder) { isDragging ->
                    // Opaque and lifted while dragged, so the rows it passes stay hidden.
                    Surface(shadowElevation = if (isDragging) 6.dp else 0.dp) {
                        TrackRow(
                            track = row.track,
                            actions = actions,
                            // Static playlists only: smart playlists derive their
                            // content from the rule, so single entries can't be removed.
                            menuExtras = if (playlist?.isSmart == false) {
                                listOf("Remove from playlist" to { viewModel.removeEntry(index) })
                            } else {
                                emptyList()
                            },
                            leading = if (canReorder) {
                                {
                                    DragHandle(
                                        onDragStarted = { dragOrder.start(row) },
                                        onDragStopped = {
                                            dragOrder.stop(row) { moved, from, to, _ ->
                                                viewModel.moveEntry(from, to, moved.track.id)
                                            }
                                        },
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = { actions.playFrom(tracks, index) },
                        )
                    }
                }
            }
        }
    }
}
