package com.vayunmathur.files.intents

import android.content.Context
import android.provider.MediaStore
import com.vayunmathur.files.platform.queryMediaItems
import com.vayunmathur.files.platform.searchMatches
import com.vayunmathur.library.intents.files.FileHitData
import com.vayunmathur.library.intents.files.FileSearchQuery
import com.vayunmathur.library.log.Log

private const val TAG_ASSISTANT = "FilesAssistant"

internal const val DEFAULT_FILE_SEARCH_LIMIT = 5
internal const val MAX_FILE_SEARCH_LIMIT = 10
internal const val MAX_FILE_NAME_CHARS = 120
internal const val MAX_DIRECTORY_LABEL_CHARS = 60

/** Bounded MediaStore scan behind one search; the index is newest-first. */
private const val MAX_CANDIDATE_SCAN = 2000

/**
 * One indexed file reduced to assistant-safe metadata: display name, folder
 * label, size and modified time. No path and no contents ever enter this type.
 */
internal data class FileEntry(
    val name: String,
    val directoryLabel: String,
    val sizeBytes: Long?,
    val modifiedMillis: Long,
    val isDirectory: Boolean,
)

/**
 * Seam behind the files assistant intent. Production reads the MediaStore
 * file index; tests install fake entries so matching, caps and the
 * metadata-only shape are asserted without a media store.
 */
internal interface FilesAssistantBackend {
    fun loadEntries(context: Context): List<FileEntry>
}

internal object RealFilesAssistantBackend : FilesAssistantBackend {
    override fun loadEntries(context: Context): List<FileEntry> =
        queryMediaItems(
            context,
            MediaStore.Files.getContentUri("external"),
            null,
            null,
            MAX_CANDIDATE_SCAN,
        ).map { item ->
            FileEntry(
                name = item.name,
                directoryLabel =
                    item.realFile
                        ?.parentFile
                        ?.name
                        .orEmpty(),
                sizeBytes = item.size,
                modifiedMillis = item.lastModified,
                isDirectory = item.isDirectory,
            )
        }
}

/** Test seam, mirroring the `overrideForTest` singletons elsewhere. */
internal var filesAssistantBackendForTest: FilesAssistantBackend? = null

internal fun filesAssistantBackend(): FilesAssistantBackend = filesAssistantBackendForTest ?: RealFilesAssistantBackend

/**
 * Validated provider contract for `files_search_files`: blank queries return
 * nothing (and never touch the index), matching is the browser's tokenized
 * name match, the limit clamps to 1..[MAX_FILE_SEARCH_LIMIT], and every text
 * field is truncated provider-side so a hostile file name cannot flood the
 * caller. Results keep the index's newest-first order.
 */
internal fun searchFiles(
    context: Context,
    input: FileSearchQuery,
    backend: FilesAssistantBackend,
): List<FileHitData> {
    val query = input.query.trim()
    if (query.isEmpty()) return emptyList()
    val limit =
        if (input.limit <= 0) {
            DEFAULT_FILE_SEARCH_LIMIT
        } else {
            input.limit.coerceAtMost(MAX_FILE_SEARCH_LIMIT)
        }
    val entries =
        try {
            backend.loadEntries(context)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: SecurityException) {
            Log.status(TAG_ASSISTANT, "Permission denied loading file index for assistant search", e)
            emptyList()
        } catch (e: IllegalArgumentException) {
            Log.status(TAG_ASSISTANT, "Invalid query loading file index for assistant search", e)
            emptyList()
        } catch (e: IllegalStateException) {
            Log.status(TAG_ASSISTANT, "Unavailable file index for assistant search", e)
            emptyList()
        }
    return entries
        .asSequence()
        .filter { searchMatches(it.name, query) }
        .take(limit)
        .map { entry ->
            FileHitData(
                name = entry.name.take(MAX_FILE_NAME_CHARS),
                directoryLabel = entry.directoryLabel.take(MAX_DIRECTORY_LABEL_CHARS),
                sizeBytes = entry.sizeBytes,
                modifiedMillis = entry.modifiedMillis,
                isDirectory = entry.isDirectory,
            )
        }.toList()
}
