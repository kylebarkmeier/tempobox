package com.tempobox.artwork

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.disk.DiskCache
import coil.fetch.SourceResult
import coil.request.Options
import coil.size.Size
import com.google.common.truth.Truth.assertThat
import com.tempobox.model.Track
import com.tempobox.tags.TagReader
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalCoilApi::class)
class TrackArtworkFetcherTest {

    @get:Rule val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val versions = ArtworkVersions()
    private val path = "/music/a.mp3"

    /** Counts tag reads; returns a 1000 px JPEG cover. */
    private val tagReader = object : TagReader {
        var reads = 0
        val cover: ByteArray = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888).let { bitmap ->
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        }
        override fun readTrack(file: File): Track? = null
        override fun readEmbeddedArtwork(file: File): ByteArray {
            reads++
            return cover
        }
    }

    private val imageLoader by lazy {
        ImageLoader.Builder(context)
            .diskCache { DiskCache.Builder().directory(tmp.newFolder("cache")).maxSizeBytes(10L * 1024 * 1024).build() }
            .build()
    }

    @After
    fun tearDown() {
        imageLoader.shutdown()
    }

    private fun fetch(size: Size): SourceResult = runBlocking {
        TrackArtworkFetcher(TrackArtwork(path), Options(context, size = size), imageLoader, tagReader, versions)
            .fetch() as SourceResult
    }

    private fun SourceResult.bounds(): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        source.source().inputStream().use { BitmapFactory.decodeStream(it, null, options) }
        return options.outWidth to options.outHeight
    }

    @Test
    fun `a list-size request stores a thumbnail and the next miss reads it instead of the tag`() {
        versions.update(mapOf(path to 7L))

        val first = fetch(Size(144, 144))
        assertThat(first.bounds()).isEqualTo(256 to 256)
        val second = fetch(Size(144, 144))

        assertThat(tagReader.reads).isEqualTo(1)
        assertThat(second.bounds()).isEqualTo(256 to 256)
        second.source.close()
    }

    @Test
    fun `a new version reads the tag again`() {
        versions.update(mapOf(path to 7L))
        fetch(Size(144, 144))

        versions.update(mapOf(path to 8L))
        fetch(Size(144, 144))

        assertThat(tagReader.reads).isEqualTo(2)
    }

    @Test
    fun `a card-size request gets its own larger thumbnail`() {
        versions.update(mapOf(path to 7L))
        fetch(Size(144, 144))

        assertThat(fetch(Size(500, 500)).bounds()).isEqualTo(768 to 768)
        assertThat(tagReader.reads).isEqualTo(2)
    }

    @Test
    fun `a full-size request reads the original every time and stores nothing`() {
        versions.update(mapOf(path to 7L))

        assertThat(fetch(Size.ORIGINAL).bounds()).isEqualTo(1000 to 1000)
        fetch(Size.ORIGINAL)

        assertThat(tagReader.reads).isEqualTo(2)
        assertThat(imageLoader.diskCache!!.size).isEqualTo(0L)
    }

    @Test
    fun `the keyer reads the stored version without touching the file`() {
        val keyer = TrackArtworkKeyer(versions)
        versions.update(mapOf(path to 42L))
        assertThat(keyer.key(TrackArtwork(path), Options(context))).isEqualTo("trackart:$path:42")

        // Unknown to the library: falls back to the file's mtime (0 for a missing file).
        assertThat(keyer.key(TrackArtwork("/nowhere.mp3"), Options(context))).isEqualTo("trackart:/nowhere.mp3:0")
    }
}
