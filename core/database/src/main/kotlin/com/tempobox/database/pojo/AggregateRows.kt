package com.tempobox.database.pojo

import com.tempobox.model.Album
import com.tempobox.model.AlbumArtist
import com.tempobox.model.Genre

/**
 * Projection rows for GROUP BY queries in [com.tempobox.database.dao.TrackDao].
 * Field names must match the SQL aliases exactly (Room maps by name).
 */

data class AlbumRow(
    val name: String,
    val albumArtist: String,
    val year: Int?,
    val trackCount: Int,
    val durationMs: Long,
    val artworkTrackPath: String?,
    val dateAddedMs: Long,
    val dateModifiedMs: Long,
    val maxRating: Int,
) {
    fun toModel(): Album = Album(
        name = name,
        albumArtist = albumArtist,
        year = year,
        trackCount = trackCount,
        durationMs = durationMs,
        artworkTrackPath = artworkTrackPath,
        dateAddedMs = dateAddedMs,
        dateModifiedMs = dateModifiedMs,
        maxRating = maxRating,
    )
}

data class AlbumArtistRow(
    val name: String,
    val albumCount: Int,
    val trackCount: Int,
    /** Comma-joined distinct genres (GROUP_CONCAT); split in the mapper. */
    val genresConcat: String?,
    val dateAddedMs: Long,
    val dateModifiedMs: Long,
) {
    fun toModel(
        imageUrl: String? = null,
        artworkTrackPaths: List<String> = emptyList(),
    ): AlbumArtist = AlbumArtist(
        name = name,
        albumCount = albumCount,
        trackCount = trackCount,
        // De-dup in Kotlin: SQLite's GROUP_CONCAT can't combine DISTINCT with a
        // custom separator, so the query concatenates raw values.
        genres = genresConcat?.split(GROUP_CONCAT_SEP)
            ?.filter { it.isNotBlank() }
            ?.distinct()
            ?.sorted()
            .orEmpty(),
        imageUrl = imageUrl,
        artworkTrackPaths = artworkTrackPaths,
        dateAddedMs = dateAddedMs,
        dateModifiedMs = dateModifiedMs,
    )

    companion object {
        /**
         * U+001F (unit separator) — matches CHAR(31) used by the DAO's
         * GROUP_CONCAT calls; cannot appear in genres or file paths.
         */
        const val GROUP_CONCAT_SEP = "\u001F"
    }
}

data class GenreRow(
    val name: String,
    val trackCount: Int,
    val albumCount: Int,
    val dateAddedMs: Long,
) {
    fun toModel(artworkTrackPaths: List<String> = emptyList()): Genre = Genre(
        name = name,
        trackCount = trackCount,
        albumCount = albumCount,
        dateAddedMs = dateAddedMs,
        artworkTrackPaths = artworkTrackPaths,
    )
}

/**
 * One album inside one collage group (a genre or an artist), with its artwork
 * path and aggregate play count. Input to the collages: the repository picks
 * each group's most played albums from these rows, one slot per album. Albums
 * without embedded art are filtered out by the query itself.
 */
data class CollageAlbumRow(
    val groupKey: String,
    val album: String,
    val albumArtist: String,
    val artworkTrackPath: String,
    val playCount: Long,
    val trackCount: Int,
)

/** (path, mtime) of a track with embedded art: the artwork cache's version source. */
data class ArtworkVersionRow(
    val filePath: String,
    val dateModifiedMs: Long,
)

/** (path, mtime, size, added) projection for the scanner's change diff. */
data class TrackScanMeta(
    val filePath: String,
    val dateModifiedMs: Long,
    val sizeBytes: Long,
    val dateAddedMs: Long,
)

/** Playlist row joined with its entry count and total duration. */
data class PlaylistWithStats(
    val id: Long,
    val name: String,
    val filePath: String?,
    val smartRuleJson: String?,
    val dateAddedMs: Long,
    val dateModifiedMs: Long,
    val trackCount: Int,
    val durationMs: Long,
)
