package com.vayunmathur.library.intents.photos

import kotlinx.serialization.Serializable

/**
 * Shared wire DTOs for photos' cross-app assistant intent
 * ([com.vayunmathur.photos.intents.SearchPhotosIntent]), answered only for a
 * co-signed caller behind `com.vayunmathur.photos.permissions.ACCESS_PHOTOS`.
 *
 * Metadata only by design: these DTOs carry ids, file names, dates,
 * dimensions, album (folder) names and MIME types. They never carry image
 * bytes, thumbnails, content URIs, file paths, GPS coordinates, OCR text or
 * CLIP embeddings, and the provider never reads the biometric secure folder
 * (vault) or trashed items. Every field has a default so older/newer callers
 * can omit fields without breaking decode (library DTO-compat rule).
 */

/** Hard provider-side cap: a search never returns more than this many hits. */
const val PHOTOS_MAX_LIMIT = 10

/** Default hit count when the caller omits `limit`. */
const val PHOTOS_DEFAULT_LIMIT = 5

/**
 * Filtered photo metadata search. All filters are optional and combine
 * (AND): [query] matches the file name (case-insensitive substring),
 * [album] matches the MediaStore bucket/folder name exactly
 * (case-insensitive), and [fromMillis]/[toMillis] bound the taken date
 * (epoch millis, both inclusive). [limit] is clamped provider-side to
 * 1..[PHOTOS_MAX_LIMIT].
 */
@Serializable
data class PhotoSearchQuery(
    val query: String = "",
    val album: String? = null,
    val fromMillis: Long? = null,
    val toMillis: Long? = null,
    val limit: Int = PHOTOS_DEFAULT_LIMIT,
)

/**
 * One photo's metadata. [id] is the only handle back into the Photos app;
 * there is deliberately no URI/path field.
 */
@Serializable
data class PhotoHitData(
    val id: Long = 0L,
    val fileName: String = "",
    val takenMillis: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val album: String? = null,
    val mimeType: String? = null,
)

/**
 * Search outcome: [totalCount] counts every non-trashed photo matching the
 * filters (so "how many…" is answered without listing them all), while
 * [photos] holds at most [PHOTOS_MAX_LIMIT] newest-first hits.
 */
@Serializable
data class PhotoSearchResult(
    val totalCount: Int = 0,
    val photos: List<PhotoHitData> = emptyList(),
)
