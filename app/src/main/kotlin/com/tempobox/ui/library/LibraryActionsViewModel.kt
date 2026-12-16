package com.tempobox.ui.library

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tempobox.common.IoDispatcher
import com.tempobox.library.AddToPlaylistResult
import com.tempobox.library.LibraryRepository
import com.tempobox.library.PlaylistRepository
import com.tempobox.model.RowButtonAction
import com.tempobox.model.RuleField
import com.tempobox.model.RuleOp
import com.tempobox.model.SmartRule
import com.tempobox.model.SwipeAction
import com.tempobox.model.TagData
import com.tempobox.model.Track
import com.tempobox.playback.ActionMessages
import com.tempobox.playback.PlayerConnection
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The shared "standard options" engine used by every library view, the queue,
 * and Now Playing: play / shuffle / add-to-queue / add-to-playlist /
 * auto-playlist / go-to-artist / go-to-album / tag editing / rating / remove /
 * delete — plus the dialog state those actions need (confirmations, editors,
 * pickers).
 *
 * One implementation ⇒ identical behavior everywhere (CLAUDE.md modularity).
 */
@HiltViewModel
class LibraryActionsViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val playlistRepository: PlaylistRepository,
    private val playerConnection: PlayerConnection,
    @ApplicationContext private val appContext: Context,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    /** Which modal is currently open (rendered by ActionDialogHost). */
    sealed interface Dialog {
        data class ConfirmRemove(val item: LibraryItem) : Dialog
        data class ConfirmDelete(val item: LibraryItem) : Dialog
        data class AddToPlaylist(val item: LibraryItem) : Dialog
        data class EditTags(val item: LibraryItem) : Dialog
        data class Rate(val track: Track) : Dialog
        data class CreateAutoPlaylist(val suggestedName: String, val initialRule: SmartRule) : Dialog
    }

    private val _dialog = MutableStateFlow<Dialog?>(null)
    val dialog: StateFlow<Dialog?> = _dialog.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** One-shot user feedback, collected into a snackbar by the app root. */
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /** Detail screens the "Go to …" menu entries can open. */
    sealed interface Navigation {
        data class ToArtist(val name: String, val byAlbumArtist: Boolean) : Navigation
        data class ToAlbum(val albumArtist: String, val album: String) : Navigation
    }

    private val _navigations = MutableSharedFlow<Navigation>(extraBufferCapacity = 8)
    /** One-shot navigation requests, collected (like [messages]) via ActionDialogHost. */
    val navigations: SharedFlow<Navigation> = _navigations.asSharedFlow()

    fun dismissDialog() {
        _dialog.value = null
    }

    // ------------------------------------------------------------------ immediate actions

    /** Play button: overwrite the queue with this item's tracks. */
    fun play(item: LibraryItem) = withTracks(item) { playerConnection.playTracks(it) }

    /** Play a track list starting from a tapped position (album/playlist rows). */
    fun playFrom(tracks: List<Track>, index: Int) {
        viewModelScope.launch { playerConnection.playTracks(tracks, index) }
    }

    /** Shuffle (menu): overwrite the queue, shuffled per the user's settings. */
    fun shuffle(item: LibraryItem) = withTracks(item) { playerConnection.playShuffled(it) }

    /** The row/card button, doing what Settings ▸ UI ▸ Row button says. */
    fun rowButton(item: LibraryItem, action: RowButtonAction) {
        when (action) {
            RowButtonAction.PLAY -> play(item)
            RowButtonAction.SHUFFLE -> shuffle(item)
        }
    }

    fun addToQueue(item: LibraryItem) = withTracks(item) {
        val added = playerConnection.addToQueue(it)
        toast(ActionMessages.addedToQueue(added, it.size))
    }

    fun playNext(item: LibraryItem) = withTracks(item) {
        playerConnection.playNext(it)
        toast(ActionMessages.playingNext(it.size))
    }

    /** "Go to artist": open the artist detail screen this item belongs to. */
    fun goToArtist(item: LibraryItem) {
        artistDestination(item)?.let { _navigations.tryEmit(it) }
    }

    /** "Go to album": open the album detail screen this item belongs to. */
    fun goToAlbum(item: LibraryItem) {
        albumDestination(item)?.let { _navigations.tryEmit(it) }
    }

    fun rate(trackId: Long, rating: Int) {
        viewModelScope.launch {
            libraryRepository.setRating(trackId, rating)
            _dialog.value = null
        }
    }

    // ------------------------------------------------------------------ dialog openers

    fun requestRemoveFromLibrary(item: LibraryItem) { _dialog.value = Dialog.ConfirmRemove(item) }
    fun requestDelete(item: LibraryItem) { _dialog.value = Dialog.ConfirmDelete(item) }
    fun requestAddToPlaylist(item: LibraryItem) { _dialog.value = Dialog.AddToPlaylist(item) }
    fun requestEditTags(item: LibraryItem) { _dialog.value = Dialog.EditTags(item) }

    fun requestRate(track: Track) {
        viewModelScope.launch {
            // Queue and Now Playing hand in a snapshot whose rating was frozen
            // when the track was enqueued; the dialog must show the live stars.
            _dialog.value = Dialog.Rate(liveTrack(track).single())
        }
    }

    /** Auto playlist from the current view paradigm (e.g. swiping a genre row). */
    fun requestCreateAutoPlaylist(item: LibraryItem) {
        viewModelScope.launch {
            // Queue/Now Playing snapshots substitute the album artist for a
            // blank artist tag; seeding from that would create a rule that
            // misses the very track it was made from.
            val resolved = if (item is LibraryItem.TrackItem) {
                LibraryItem.TrackItem(liveTrack(item.track).single())
            } else {
                item
            }
            val rule = autoRuleFor(resolved)
            if (rule == null) {
                toast("Auto playlists need an artist, album, genre, or track")
                return@launch
            }
            _dialog.value =
                Dialog.CreateAutoPlaylist(suggestedName = resolved.title, initialRule = rule)
        }
    }

    // ------------------------------------------------------------------ dialog completions

    fun confirmRemoveFromLibrary(item: LibraryItem) {
        // Playlists are removed directly — an EMPTY playlist must still be
        // removable, so this can't go through withTracks.
        if (item is LibraryItem.PlaylistItem) {
            viewModelScope.launch {
                // Remove keeps the .m3u8 on disk; only Delete erases it.
                playlistRepository.deletePlaylist(item.playlist.id, deleteFile = false)
                toast("Removed playlist \"${item.title}\"")
                _dialog.value = null
            }
            return
        }
        withTracks(item) { tracks ->
            libraryRepository.removeFromLibrary(tracks.map { it.id })
            toast("Removed ${countLabel(tracks.size)} from library")
            _dialog.value = null
        }
    }

    fun confirmDelete(item: LibraryItem) {
        if (item is LibraryItem.PlaylistItem) {
            viewModelScope.launch {
                val fileDeleted = playlistRepository.deletePlaylist(item.playlist.id)
                toast(
                    if (fileDeleted) {
                        "Deleted playlist \"${item.title}\""
                    } else {
                        "Removed playlist \"${item.title}\", but its file could not be deleted — " +
                            "grant All files access in Settings ▸ Library"
                    },
                )
                _dialog.value = null
            }
            return
        }
        withTracks(item) { tracks ->
            // NonCancellable: once files start being deleted, the row delete,
            // playlist rewrite, and queue prune must finish even if the user
            // leaves the screen and this ViewModel is cleared mid-way.
            val result = withContext(NonCancellable) {
                val r = libraryRepository.deleteFromDevice(tracks.map { it.id })
                // Only rows that really went away leave the queue; a track
                // whose file survived is still playable and stays.
                playerConnection.removeTracksFromQueue(r.deletedIds)
                r
            }
            toast(
                when {
                    result.failed.isNotEmpty() ->
                        "Could not delete ${result.failed.size} file(s) — " +
                            "grant All files access in Settings ▸ Library"
                    result.deletedIds.isEmpty() -> "Nothing deleted — not in the library"
                    else -> "Deleted ${countLabel(result.deletedIds.size)} from device"
                },
            )
            _dialog.value = null
        }
    }

    fun addToExistingPlaylist(item: LibraryItem, playlistId: Long, playlistName: String) =
        withTracks(item) { tracks ->
            toast(
                when (playlistRepository.addToPlaylist(playlistId, tracks.map { it.id })) {
                    AddToPlaylistResult.ADDED -> ActionMessages.addedToPlaylist(tracks.size, playlistName)
                    AddToPlaylistResult.SMART_PLAYLIST -> ActionMessages.autoPlaylistRefusal(playlistName)
                    AddToPlaylistResult.MISSING -> ActionMessages.playlistGone(playlistName)
                },
            )
            _dialog.value = null
        }

    fun addToNewPlaylist(item: LibraryItem, name: String) = withTracks(item) { tracks ->
        val playlist = playlistRepository.createPlaylist(name, tracks.map { it.id })
        toast("Created \"${playlist.name}\" with ${countLabel(tracks.size)}")
        _dialog.value = null
    }

    fun createAutoPlaylist(name: String, rule: SmartRule) {
        viewModelScope.launch {
            val playlist = playlistRepository.createSmartPlaylist(name, rule)
            toast("Created auto playlist \"${playlist.name}\"")
            _dialog.value = null
        }
    }

    fun applyTagEdit(item: LibraryItem, data: TagData) = withTracks(item) { tracks ->
        if (data.isEmpty) {
            _dialog.value = null
            return@withTracks
        }
        val failed = libraryRepository.editTags(tracks.map { it.id }, data)
        toast(
            if (failed.isEmpty()) "Updated tags on ${countLabel(tracks.size)}"
            else "Failed to write ${failed.size} file(s) — grant All files access in Settings ▸ Library",
        )
        _dialog.value = null
    }

    /**
     * "Choose image" in the tag editor: embeds the picked image as the artwork
     * of every selected track. Applies immediately (the pick is the explicit
     * confirmation), independent of the dialog's Save.
     */
    fun applyArtwork(item: LibraryItem, imageUri: Uri) = withTracks(item) { tracks ->
        val mime = appContext.contentResolver.getType(imageUri) ?: "image/jpeg"
        if (!mime.startsWith("image/")) {
            toast("That file is not an image")
            return@withTracks
        }
        val bytes = withContext(ioDispatcher) {
            runCatching {
                appContext.contentResolver.openInputStream(imageUri)?.use { it.readBytes() }
            }.onFailure {
                Log.w(TAG, "Could not read picked artwork image $imageUri", it)
            }.getOrNull()
        }
        if (bytes == null || bytes.isEmpty()) {
            toast("Could not read the image")
            return@withTracks
        }
        if (bytes.size > MAX_ARTWORK_BYTES) {
            toast("Image is larger than 10 MB — pick a smaller one")
            return@withTracks
        }
        val failed = libraryRepository.editArtwork(tracks.map { it.id }, bytes, mime)
        toast(
            if (failed.isEmpty()) "Artwork set on ${countLabel(tracks.size)}"
            else "Failed to write ${failed.size} file(s) — grant All files access in Settings ▸ Library",
        )
        _dialog.value = null
    }

    // ------------------------------------------------------------------ swipes

    /** Runs a configured swipe gesture (Settings ▸ UI) against any item. */
    fun performSwipe(action: SwipeAction, item: LibraryItem) {
        when (action) {
            SwipeAction.NONE -> Unit
            SwipeAction.ADD_TO_QUEUE -> addToQueue(item)
            SwipeAction.ADD_TO_PLAYLIST -> requestAddToPlaylist(item)
            SwipeAction.CREATE_AUTO_PLAYLIST -> requestCreateAutoPlaylist(item)
            SwipeAction.SHUFFLE -> shuffle(item)
            SwipeAction.REMOVE_FROM_LIBRARY -> requestRemoveFromLibrary(item)
            SwipeAction.EDIT_TAGS -> requestEditTags(item)
            SwipeAction.DELETE_PERMANENTLY -> requestDelete(item)
        }
    }

    // ------------------------------------------------------------------ resolution

    /**
     * The live library row for [track], falling back to the given snapshot
     * when there is no row (network streams, removed tracks). Queue items and
     * Now Playing carry a Track rebuilt from MediaItem extras, which freezes
     * the rating and drops track/disc numbers; actions must see the row.
     */
    private suspend fun liveTrack(track: Track): List<Track> =
        if (track.id == 0L) {
            listOf(track)
        } else {
            libraryRepository.getTracksByIds(listOf(track.id)).ifEmpty { listOf(track) }
        }

    /** Expands any library item to its tracks, in sensible play order. */
    suspend fun resolveTracks(item: LibraryItem): List<Track> = when (item) {
        is LibraryItem.TrackItem -> liveTrack(item.track)
        is LibraryItem.AlbumItem ->
            libraryRepository.observeAlbumTracks(item.album.name, item.album.albumArtist).first()
        is LibraryItem.ArtistItem ->
            if (item.byAlbumArtist) {
                libraryRepository.observeArtistTracks(item.artist.name).first()
            } else {
                libraryRepository.observeTrackArtistTracks(item.artist.name).first()
            }
        is LibraryItem.GenreItem ->
            libraryRepository.observeGenreTracks(item.genre.name).first()
        is LibraryItem.PlaylistItem ->
            playlistRepository.getPlaylistTracks(item.playlist)
        is LibraryItem.TracksItem -> item.tracks
    }

    /** Smart-rule seed for "Create auto playlist" from the item's paradigm. */
    private fun autoRuleFor(item: LibraryItem): SmartRule? = when (item) {
        is LibraryItem.ArtistItem ->
            SmartRule.Condition(
                if (item.byAlbumArtist) RuleField.ALBUM_ARTIST else RuleField.ARTIST,
                RuleOp.IS,
                item.artist.name,
            )
        is LibraryItem.GenreItem ->
            SmartRule.Condition(RuleField.GENRE, RuleOp.IS, item.genre.name)
        // Artist AND album, so "Create auto playlist" on an album seeds a
        // playlist of that album, not the artist's whole catalog.
        is LibraryItem.AlbumItem -> SmartRule.AllOf(
            listOf(
                SmartRule.Condition(RuleField.ALBUM_ARTIST, RuleOp.IS, item.album.albumArtist),
                SmartRule.Condition(RuleField.ALBUM, RuleOp.IS, item.album.name),
            ),
        )
        is LibraryItem.TrackItem ->
            SmartRule.Condition(RuleField.ARTIST, RuleOp.IS, item.track.artist)
        is LibraryItem.PlaylistItem -> null
        is LibraryItem.TracksItem -> null
    }

    private fun withTracks(item: LibraryItem, block: suspend (List<Track>) -> Unit) {
        viewModelScope.launch {
            val tracks = resolveTracks(item)
            if (tracks.isEmpty()) toast("No tracks found") else block(tracks)
        }
    }

    private fun toast(message: String) {
        _messages.tryEmit(message)
    }

    private fun countLabel(count: Int) = ActionMessages.countLabel(count)

    companion object {
        private const val TAG = "LibraryActions"

        /** jaudiotagger embeds the bytes verbatim; huge images bloat every file. */
        private const val MAX_ARTWORK_BYTES = 10 * 1024 * 1024

        /**
         * Artist detail destination for "Go to artist", or null where the entry
         * makes no sense (artist/genre/playlist items, multi-track selections).
         *
         * Tracks open the *track* artist (same as the Now Playing corner
         * button), falling back to the album-artist view only when the artist
         * tag is blank; albums open their album artist (same as the Album
         * Artists tab).
         */
        fun artistDestination(item: LibraryItem): Navigation.ToArtist? = when (item) {
            is LibraryItem.TrackItem -> trackArtistDestination(item.track)
            is LibraryItem.AlbumItem -> item.album.albumArtist
                .takeIf { it.isNotBlank() }
                ?.let { Navigation.ToArtist(it, byAlbumArtist = true) }
            is LibraryItem.TracksItem -> item.tracks.singleOrNull()?.let(::trackArtistDestination)
            else -> null
        }

        /** Album detail destination for "Go to album" (track items only), or null. */
        fun albumDestination(item: LibraryItem): Navigation.ToAlbum? = when (item) {
            is LibraryItem.TrackItem -> trackAlbumDestination(item.track)
            is LibraryItem.TracksItem -> item.tracks.singleOrNull()?.let(::trackAlbumDestination)
            else -> null
        }

        private fun trackArtistDestination(track: Track): Navigation.ToArtist? =
            track.artist.ifBlank { track.effectiveAlbumArtist }
                .takeIf { it.isNotBlank() }
                ?.let { Navigation.ToArtist(it, byAlbumArtist = track.artist.isBlank()) }

        /** Same (albumArtist, album) pair the Albums tab and Now Playing use. */
        private fun trackAlbumDestination(track: Track): Navigation.ToAlbum =
            Navigation.ToAlbum(track.effectiveAlbumArtist, track.effectiveAlbum)
    }
}
