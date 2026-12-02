package com.vayunmathur.photos.intents

import com.vayunmathur.library.intents.photos.PhotoSearchQuery
import com.vayunmathur.library.intents.photos.PhotoSearchResult
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.photos.data.PhotosRepository
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer

/**
 * Assistant contract: filtered photo metadata search (file name, folder,
 * date range). Returns the matching count plus at most
 * [com.vayunmathur.library.intents.photos.PHOTOS_MAX_LIMIT] newest-first
 * metadata hits. Reads only the main photo table: trashed items are excluded
 * in SQL and the biometric secure-folder vault is never opened. No image
 * bytes, thumbnails, URIs or paths ever leave this app through this intent.
 */
@OptIn(InternalSerializationApi::class)
class SearchPhotosIntent :
    AssistantIntent<PhotoSearchQuery, PhotoSearchResult>(
        serializer<PhotoSearchQuery>(),
        serializer<PhotoSearchResult>(),
    ) {

    override suspend fun performCalculation(input: PhotoSearchQuery): PhotoSearchResult {
        val query = validatePhotoSearch(input)
        val repo = PhotosRepository.get(this)
        val from = query.fromMillis ?: 0L
        val to = query.toMillis ?: Long.MAX_VALUE
        val pattern = photoNamePattern(query.query)
        val rows = repo.searchPhotoMetadata(query.album, from, to, pattern, query.limit)
        val total = repo.countPhotoMetadata(query.album, from, to, pattern)
        return buildPhotoSearchResult(total, rows, query.limit)
    }
}
