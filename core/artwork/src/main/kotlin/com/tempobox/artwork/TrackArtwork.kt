package com.tempobox.artwork

import android.util.Log
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.disk.DiskCache
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.Options
import coil.size.Dimension
import com.tempobox.tags.TagReader
import okio.Buffer
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * Coil model for "the embedded artwork of the audio file at [path]".
 * Use anywhere an AsyncImage needs album art:
 * `AsyncImage(model = TrackArtwork(track.filePath), ...)`.
 */
data class TrackArtwork(val path: String)

/**
 * Coil [Fetcher] that pulls artwork bytes out of the audio file's tag via
 * [TagReader]. Registered on the app's ImageLoader in `TempoBoxApplication`.
 *
 * List and card sizes go through a thumbnail in Coil's disk cache (see
 * [ArtworkThumbnails]): the tag is read once per file, version and size
 * class, not on every memory-cache miss. Larger or unsized requests (Now
 * Playing) read the tag and decode the original as before.
 */
@OptIn(ExperimentalCoilApi::class) // Coil marks its disk cache API experimental.
class TrackArtworkFetcher(
    private val model: TrackArtwork,
    private val options: Options,
    private val imageLoader: ImageLoader,
    private val tagReader: TagReader,
    private val versions: ArtworkVersions,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        val file = File(model.path)
        val edge = ArtworkThumbnails.edgeFor(options.size.width.pxOrNull(), options.size.height.pxOrNull())
        val diskCache = imageLoader.diskCache
        if (edge == null || diskCache == null) {
            val cover = tagReader.readEmbeddedArtwork(file) ?: return null
            return sourceOf(cover, mimeType = null) // let Coil sniff (JPEG/PNG/WebP all appear in tags)
        }

        val key = ArtworkThumbnails.diskKey(model.path, versions.versionOrMtime(model.path), edge)
        val snapshot = if (options.diskCachePolicy.readEnabled) diskCache.openSnapshot(key) else null
        if (snapshot != null) {
            return SourceResult(
                source = ImageSource(snapshot.data, diskCache.fileSystem, key, snapshot),
                mimeType = JPEG,
                dataSource = DataSource.DISK,
            )
        }

        // No art is a genuine answer but is not cached: the row only asks
        // when the library says the file has art.
        val cover = tagReader.readEmbeddedArtwork(file) ?: return null
        val thumbnail = ArtworkThumbnails.encode(cover, edge) ?: return sourceOf(cover, mimeType = null)
        if (options.diskCachePolicy.writeEnabled) store(diskCache, key, thumbnail)
        return sourceOf(thumbnail, mimeType = JPEG)
    }

    private fun sourceOf(bytes: ByteArray, mimeType: String?) = SourceResult(
        source = ImageSource(Buffer().write(bytes), options.context),
        mimeType = mimeType,
        dataSource = DataSource.DISK,
    )

    private fun store(diskCache: DiskCache, key: String, bytes: ByteArray) {
        // Null while another request writes the same key; that one stores it.
        val editor = diskCache.openEditor(key) ?: return
        try {
            diskCache.fileSystem.write(editor.data) { write(bytes) }
            editor.commit()
        } catch (e: IOException) {
            editor.abort()
            // Once per process: a full or broken cache fails every write the
            // same way. The thumbnail is still shown; only the reuse is lost.
            if (loggedStoreFailure.compareAndSet(false, true)) {
                Log.w(TAG, "Could not store an artwork thumbnail in the disk cache", e)
            }
        }
    }

    class Factory @Inject constructor(
        private val tagReader: TagReader,
        private val versions: ArtworkVersions,
    ) : Fetcher.Factory<TrackArtwork> {
        override fun create(data: TrackArtwork, options: Options, imageLoader: ImageLoader): Fetcher =
            TrackArtworkFetcher(data, options, imageLoader, tagReader, versions)
    }

    private companion object {
        const val TAG = "TrackArtworkFetcher"
        const val JPEG = "image/jpeg"
        val loggedStoreFailure = AtomicBoolean(false)

        fun Dimension.pxOrNull(): Int? = (this as? Dimension.Pixels)?.px
    }
}

/**
 * Coil cache keyer: path plus the art's version from [ArtworkVersions] (the
 * library's stored mtime), so re-tagged artwork isn't served stale from
 * cache. Runs on the main thread for every request, cache hits included, so
 * it reads the in-memory version instead of stat-ing the file.
 */
class TrackArtworkKeyer @Inject constructor(
    private val versions: ArtworkVersions,
) : coil.key.Keyer<TrackArtwork> {
    override fun key(data: TrackArtwork, options: Options): String =
        "trackart:${data.path}:${versions.versionOrMtime(data.path)}"
}
