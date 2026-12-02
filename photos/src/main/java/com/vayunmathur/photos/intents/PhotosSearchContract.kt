package com.vayunmathur.photos.intents

import com.vayunmathur.library.intents.photos.PHOTOS_MAX_LIMIT
import com.vayunmathur.library.intents.photos.PhotoHitData
import com.vayunmathur.library.intents.photos.PhotoSearchQuery
import com.vayunmathur.library.intents.photos.PhotoSearchResult
import com.vayunmathur.photos.data.PhotoMetadataRow

/** Max accepted file-name query length; longer input is truncated. */
const val PHOTOS_MAX_QUERY_CHARS = 200

/** Max accepted folder/album filter length; longer input is truncated. */
const val PHOTOS_MAX_ALBUM_CHARS = 60

/** File names are truncated to this length before they cross the wire. */
const val PHOTOS_MAX_FILENAME_CHARS = 120

/** MIME types are truncated to this length before they cross the wire. */
const val PHOTOS_MAX_MIME_CHARS = 80

/**
 * A [PhotoSearchQuery] after provider-side validation: text truncated,
 * limit clamped to 1..[PHOTOS_MAX_LIMIT], and a swapped date range
 * normalised so [fromMillis] never exceeds [toMillis]. A null bound means
 * that side of the range is open.
 */
data class ValidatedPhotoSearch(
    val query: String,
    val album: String?,
    val fromMillis: Long?,
    val toMillis: Long?,
    val limit: Int,
)

/** Validates/clamps a raw wire query; never throws on model-supplied input. */
fun validatePhotoSearch(input: PhotoSearchQuery): ValidatedPhotoSearch {
    val rawFrom = input.fromMillis
    val rawTo = input.toMillis
    val swapped = rawFrom != null && rawTo != null && rawFrom > rawTo
    val lo = if (swapped) rawTo else rawFrom
    val hi = if (swapped) rawFrom else rawTo
    return ValidatedPhotoSearch(
        query = input.query.trim().take(PHOTOS_MAX_QUERY_CHARS),
        album = input.album?.trim()?.takeIf { it.isNotBlank() }?.take(PHOTOS_MAX_ALBUM_CHARS),
        fromMillis = lo,
        toMillis = hi,
        limit = input.limit.coerceIn(1, PHOTOS_MAX_LIMIT),
    )
}

/** Builds a literal substring `LIKE` pattern: wildcards escaped, wrapped in `%…%`. */
fun photoNamePattern(query: String): String =
    "%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

/**
 * Maps one metadata row to its wire hit. Only metadata crosses: the row (and
 * therefore the hit) has no URI/path, image bytes, thumbnail, location, OCR
 * text or embedding field to leak.
 */
fun PhotoMetadataRow.toPhotoHit(): PhotoHitData = PhotoHitData(
    id = id,
    fileName = name.take(PHOTOS_MAX_FILENAME_CHARS),
    takenMillis = date,
    width = width,
    height = height,
    album = album?.take(PHOTOS_MAX_ALBUM_CHARS),
    mimeType = mimeType?.take(PHOTOS_MAX_MIME_CHARS),
)

/** Assembles the wire result, re-applying the hit cap defensively. */
fun buildPhotoSearchResult(totalCount: Int, rows: List<PhotoMetadataRow>, limit: Int): PhotoSearchResult =
    PhotoSearchResult(
        totalCount = totalCount.coerceAtLeast(0),
        photos = rows.take(limit.coerceIn(1, PHOTOS_MAX_LIMIT)).map { it.toPhotoHit() },
    )
