package com.tempobox.artwork

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Sizing rules for the on-disk artwork thumbnails.
 *
 * A list row or card that misses the memory cache used to re-read the audio
 * file's tag and decode the full-size cover every time. Measured on the
 * emulator with a 342 KB, 1400 px cover: 23-34 ms to read the tag of an
 * MP3 and 9-13 ms for a FLAC, then 5-8 ms to decode, all allocating the
 * whole cover. A 256 px thumbnail from the disk cache reads and decodes in
 * about 0.7 ms. So the first load of a size class reads the tag once and
 * stores a thumbnail, and every later miss reads that instead.
 */
object ArtworkThumbnails {

    /** List rows and collage cells (48 dp at up to about 5x, and ~80 dp collage cells). */
    const val SMALL_EDGE = 256

    /** Grid cards (about 160-200 dp wide at up to about 4x). */
    const val LARGE_EDGE = 768

    /**
     * The thumbnail edge for a request of [width] x [height] pixels, or null
     * when the request is larger than [LARGE_EDGE] or has an undefined
     * dimension (Now Playing's full-size art), which reads the tag directly.
     */
    fun edgeFor(width: Int?, height: Int?): Int? {
        if (width == null || height == null || width <= 0 || height <= 0) return null
        val longest = max(width, height)
        return when {
            longest <= SMALL_EDGE -> SMALL_EDGE
            longest <= LARGE_EDGE -> LARGE_EDGE
            else -> null
        }
    }

    /** Disk-cache key: a new [version] (the file's stored mtime) makes a new entry. */
    fun diskKey(path: String, version: Long, edge: Int): String = "trackart:$path:$version:$edge"

    /**
     * The largest power-of-two subsample that keeps both sides at or above
     * [edge], so the decode never drops below the thumbnail size.
     */
    fun sampleSize(width: Int, height: Int, edge: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= edge && height / (sample * 2) >= edge) sample *= 2
        return sample
    }

    /** Output size: the longest side scaled down to [edge], aspect kept; never scaled up. */
    fun scaledSize(width: Int, height: Int, edge: Int): Pair<Int, Int> {
        val longest = max(width, height)
        if (longest <= edge) return width to height
        val scale = edge.toFloat() / longest
        return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
    }

    /**
     * Encodes [cover] (the bytes from the tag) as a JPEG thumbnail whose
     * longest side is at most [edge]. Returns null when the bytes do not
     * decode, so the caller can hand the original to Coil instead.
     */
    fun encode(cover: ByteArray, edge: Int): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(cover, 0, cover.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, edge)
        }
        val decoded = BitmapFactory.decodeByteArray(cover, 0, cover.size, options) ?: return null
        val (w, h) = scaledSize(decoded.width, decoded.height, edge)
        val scaled = if (w == decoded.width && h == decoded.height) {
            decoded
        } else {
            Bitmap.createScaledBitmap(decoded, w, h, true)
        }
        return try {
            val out = ByteArrayOutputStream()
            if (!scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                Log.w(TAG, "JPEG compression of a ${w}x$h thumbnail failed")
                null
            } else {
                out.toByteArray()
            }
        } finally {
            if (scaled !== decoded) scaled.recycle()
            decoded.recycle()
        }
    }

    private const val JPEG_QUALITY = 90
    private const val TAG = "ArtworkThumbnails"
}
