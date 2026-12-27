package com.vayunmathur.podcasts.data

import com.vayunmathur.podcasts.domain.PlaybackDomain
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Queue, local audiobooks, and bookmark persistence operations backed by [PodcastsLibraryDao].
 */
class PodcastsLibraryStore internal constructor(
    private val daoProvider: () -> PodcastsLibraryDao,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    val queue: Flow<List<QueueItem>> get() = daoProvider().observeQueue()
    val audiobooks: Flow<List<Audiobook>> get() = daoProvider().observeAudiobooks()
    val allBookmarks: Flow<List<Bookmark>> get() = daoProvider().observeAllBookmarks()

    fun observeBookmarksFor(mediaId: String): Flow<List<Bookmark>> = daoProvider().observeBookmarksFor(mediaId)

    suspend fun audiobookById(bookId: String): Audiobook? = daoProvider().audiobookById(bookId)

    /** Adds [itemId] to the Up Next queue (at front if [playNext], else tail). */
    suspend fun enqueue(
        itemId: String,
        itemType: String = MediaKind.EPISODE,
        playNext: Boolean = false,
        nowMillis: Long = System.currentTimeMillis(),
    ) = withContext(ioDispatcher) {
        val dao = daoProvider()
        val current = dao.queueItems()
        val existingTypes = current.associate { it.itemId to it.itemType } + (itemId to itemType)
        val ids = current.map { it.itemId }
        val updatedIds =
            if (playNext) PlaybackDomain.enqueueNext(ids, itemId) else PlaybackDomain.enqueueTail(ids, itemId)
        val rows =
            updatedIds.mapIndexed { idx, id ->
                QueueItem(
                    itemId = id,
                    itemType = existingTypes[id] ?: MediaKind.EPISODE,
                    sortOrder = idx,
                    addedAtMillis = nowMillis,
                )
            }
        dao.replaceQueue(rows)
    }

    /** Reorders queue item from [fromIndex] to [toIndex]. */
    suspend fun moveQueueItem(
        fromIndex: Int,
        toIndex: Int,
    ) = withContext(ioDispatcher) {
        val dao = daoProvider()
        val current = dao.queueItems()
        val updatedIds = PlaybackDomain.moveQueueItem(current.map { it.itemId }, fromIndex, toIndex)
        val byId = current.associateBy { it.itemId }
        val reordered = updatedIds.mapIndexedNotNull { idx, id -> byId[id]?.copy(sortOrder = idx) }
        dao.replaceQueue(reordered)
    }

    /** Removes [itemId] from the Up Next queue. */
    suspend fun removeFromQueue(itemId: String) = withContext(ioDispatcher) { daoProvider().removeFromQueue(itemId) }

    /** Empties the Up Next queue. */
    suspend fun clearQueue() = withContext(ioDispatcher) { daoProvider().clearQueue() }

    /** Inserts or updates a locally imported audiobook. */
    suspend fun upsertAudiobook(book: Audiobook) = withContext(ioDispatcher) { daoProvider().upsertAudiobook(book) }

    /** Updates per-book playback speed. */
    suspend fun setAudiobookSpeed(
        bookId: String,
        speed: Float,
    ) = withContext(ioDispatcher) {
        daoProvider().setAudiobookSpeed(bookId, PlaybackDomain.clampSpeed(speed))
    }

    /** Removes an audiobook and its bookmarks from Room. */
    suspend fun deleteAudiobook(bookId: String) =
        withContext(ioDispatcher) {
            val dao = daoProvider()
            dao.deleteBookmarksFor(bookId)
            dao.removeFromQueue(bookId)
            dao.deleteAudiobook(bookId)
        }

    /** Adds a timestamped bookmark note on an episode or audiobook. */
    suspend fun addBookmark(
        mediaId: String,
        isAudiobook: Boolean,
        positionMs: Long,
        note: String,
        nowMillis: Long = System.currentTimeMillis(),
    ) = withContext(ioDispatcher) {
        daoProvider().upsertBookmark(
            Bookmark(
                mediaId = mediaId,
                mediaType = if (isAudiobook) MediaKind.AUDIOBOOK else MediaKind.EPISODE,
                positionMs = positionMs.coerceAtLeast(0L),
                note = note.trim(),
                createdAtMillis = nowMillis,
            ),
        )
    }

    /** Deletes one bookmark by [bookmarkId]. */
    suspend fun deleteBookmark(bookmarkId: Long) =
        withContext(ioDispatcher) { daoProvider().deleteBookmark(bookmarkId) }
}
