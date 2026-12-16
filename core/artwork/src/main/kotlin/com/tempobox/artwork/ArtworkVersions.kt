package com.tempobox.artwork

import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The version of each library file's embedded art, by path: the mtime the
 * library database stores for it. The app feeds it from
 * `LibraryRepository.observeArtworkVersions`.
 *
 * Coil computes a request's cache key on the main thread, before it checks
 * the memory cache, so the key must not touch the disk. Measured on the
 * emulator while artwork loads ran in the background, one
 * `File.lastModified()` on shared storage took 10 us at the median but
 * 0.3 ms at p90 and up to 15 ms, and a collage costs four of them.
 * A map lookup costs nothing.
 */
@Singleton
class ArtworkVersions @Inject constructor() {

    @Volatile
    private var versions: Map<String, Long> = emptyMap()

    /** Replaces the whole map with the library's current one. */
    fun update(versions: Map<String, Long>) {
        this.versions = versions
    }

    /** The stored version of [path], or null for a file the library does not know (yet). */
    fun versionOf(path: String): Long? = versions[path]

    /**
     * [versionOf], else the file's own mtime. The fallback stats the disk,
     * which the main thread only does for art the library has not listed
     * yet (the first frames after start, a file outside the library).
     */
    fun versionOrMtime(path: String): Long = versionOf(path) ?: File(path).lastModified()
}
