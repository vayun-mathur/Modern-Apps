package com.vayunmathur.files.intents

import com.vayunmathur.library.intents.files.FileHitData
import com.vayunmathur.library.intents.files.FileSearchQuery
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.serialization.builtins.ListSerializer

/**
 * Assistant tool `files_search_files`: file-name search over the MediaStore
 * index. Metadata only (name, folder label, size, modified) — it reads no
 * file contents and returns no path the caller could open, move or delete.
 */
class SearchFilesIntent :
    AssistantIntent<FileSearchQuery, List<FileHitData>>(
        FileSearchQuery.serializer(),
        ListSerializer(FileHitData.serializer()),
    ) {
    override suspend fun performCalculation(input: FileSearchQuery): List<FileHitData> =
        searchFiles(this, input, filesAssistantBackend())
}
