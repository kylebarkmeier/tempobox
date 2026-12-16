package com.tempobox

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.tempobox.artwork.ArtworkVersions
import com.tempobox.artwork.TrackArtworkFetcher
import com.tempobox.artwork.TrackArtworkKeyer
import com.tempobox.common.ApplicationScope
import com.tempobox.library.LibraryInitializer
import com.tempobox.library.LibraryRepository
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import javax.inject.Inject

/**
 * App entry point. Wires the pieces that must exist for the whole process:
 *  - library lifecycle (startup rescan, folder watching, smart playlist sync)
 *  - the Coil ImageLoader that can read artwork embedded in audio tags, and
 *    the artwork versions its cache keys come from
 */
@HiltAndroidApp
class TempoBoxApplication : Application(), ImageLoaderFactory {

    @Inject lateinit var libraryInitializer: LibraryInitializer
    @Inject lateinit var trackArtworkFetcherFactory: TrackArtworkFetcher.Factory
    @Inject lateinit var trackArtworkKeyer: TrackArtworkKeyer
    @Inject lateinit var artworkVersions: ArtworkVersions
    @Inject lateinit var libraryRepository: LibraryRepository
    @Inject @ApplicationScope lateinit var appScope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        libraryInitializer.onAppStart()
        libraryRepository.observeArtworkVersions()
            .onEach(artworkVersions::update)
            .launchIn(appScope)
    }

    /** App-wide Coil loader: understands `TrackArtwork(path)` models. */
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components {
                add(trackArtworkFetcherFactory)
                add(trackArtworkKeyer)
            }
            .crossfade(true)
            .build()
}
