package com.tempobox.artwork

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ArtworkThumbnailsTest {

    @Test
    fun `list rows and collage cells get the small thumbnail`() {
        assertThat(ArtworkThumbnails.edgeFor(144, 144)).isEqualTo(ArtworkThumbnails.SMALL_EDGE)
        assertThat(ArtworkThumbnails.edgeFor(256, 200)).isEqualTo(ArtworkThumbnails.SMALL_EDGE)
    }

    @Test
    fun `cards get the large thumbnail`() {
        assertThat(ArtworkThumbnails.edgeFor(257, 257)).isEqualTo(ArtworkThumbnails.LARGE_EDGE)
        assertThat(ArtworkThumbnails.edgeFor(630, 630)).isEqualTo(ArtworkThumbnails.LARGE_EDGE)
    }

    @Test
    fun `bigger or unsized requests read the original`() {
        assertThat(ArtworkThumbnails.edgeFor(1080, 1080)).isNull()
        assertThat(ArtworkThumbnails.edgeFor(null, 144)).isNull()
        assertThat(ArtworkThumbnails.edgeFor(0, 144)).isNull()
    }

    @Test
    fun `the disk key changes with the version and the size class`() {
        val key = ArtworkThumbnails.diskKey("/m/a.mp3", 5, 256)
        assertThat(key).isNotEqualTo(ArtworkThumbnails.diskKey("/m/a.mp3", 6, 256))
        assertThat(key).isNotEqualTo(ArtworkThumbnails.diskKey("/m/a.mp3", 5, 768))
        assertThat(key).isNotEqualTo(ArtworkThumbnails.diskKey("/m/b.mp3", 5, 256))
    }

    @Test
    fun `subsampling never decodes below the thumbnail edge`() {
        assertThat(ArtworkThumbnails.sampleSize(1400, 1400, 256)).isEqualTo(4) // 350 px
        assertThat(ArtworkThumbnails.sampleSize(1400, 1400, 768)).isEqualTo(1)
        assertThat(ArtworkThumbnails.sampleSize(3000, 1000, 256)).isEqualTo(2) // short side 500
        assertThat(ArtworkThumbnails.sampleSize(200, 200, 256)).isEqualTo(1)
    }

    @Test
    fun `scaling keeps the aspect and never enlarges`() {
        assertThat(ArtworkThumbnails.scaledSize(1400, 1400, 256)).isEqualTo(256 to 256)
        assertThat(ArtworkThumbnails.scaledSize(1000, 500, 256)).isEqualTo(256 to 128)
        assertThat(ArtworkThumbnails.scaledSize(200, 100, 256)).isEqualTo(200 to 100)
    }
}
