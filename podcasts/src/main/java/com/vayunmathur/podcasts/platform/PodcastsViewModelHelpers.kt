package com.vayunmathur.podcasts.platform

import android.content.Context
import android.net.Uri
import com.vayunmathur.podcasts.data.Audiobook
import com.vayunmathur.podcasts.data.MediaKind
import com.vayunmathur.podcasts.data.PodcastEpisode
import com.vayunmathur.podcasts.data.PodcastShow
import com.vayunmathur.podcasts.data.QueueItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Reads a SAF [uri] as UTF-8 text on [ioDispatcher], returning null on I/O or permission error. */
internal suspend fun readSafText(
    context: Context,
    uri: Uri,
    ioDispatcher: CoroutineDispatcher,
): String? =
    withContext(ioDispatcher) {
        try {
            context.contentResolver
                .openInputStream(uri)
                ?.bufferedReader()
                ?.use { it.readText() }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

/** Writes UTF-8 [text] to a SAF [uri] on [ioDispatcher], returning whether the write succeeded. */
internal suspend fun writeSafText(
    context: Context,
    uri: Uri,
    text: String,
    ioDispatcher: CoroutineDispatcher,
): Boolean =
    withContext(ioDispatcher) {
        try {
            context.contentResolver
                .openOutputStream(uri)
                ?.bufferedWriter()
                ?.use { it.write(text) }
            true
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

/** Joins Room [QueueItem] rows with episode and audiobook metadata for display. */
internal fun resolveQueueEntries(
    queue: List<QueueItem>,
    episodes: List<PodcastEpisode>,
    downloads: List<PodcastEpisode>,
    showsById: Map<String, PodcastShow>,
    books: List<Audiobook>,
): List<QueueEntryUi> {
    val epMap = (episodes + downloads).associateBy { it.id }
    val bookMap = books.associateBy { it.id }
    return queue.mapNotNull { row ->
        if (row.itemType == MediaKind.AUDIOBOOK) {
            val book = bookMap[row.itemId] ?: return@mapNotNull null
            QueueEntryUi(
                itemId = book.id,
                isAudiobook = true,
                title = book.title,
                subtitle = book.author,
                artworkUri = book.coverPath?.let { Uri.fromFile(File(it)).toString() },
                durationMs = book.durationMs,
                positionMs = book.positionMs,
            )
        } else {
            val ep = epMap[row.itemId] ?: return@mapNotNull null
            val show = showsById[ep.showId]
            QueueEntryUi(
                itemId = ep.id,
                isAudiobook = false,
                title = ep.title,
                subtitle = show?.title.orEmpty(),
                artworkUri = ep.artworkUrl ?: show?.artworkUrl,
                durationMs = ep.durationMs,
                positionMs = ep.positionMs,
            )
        }
    }
}
