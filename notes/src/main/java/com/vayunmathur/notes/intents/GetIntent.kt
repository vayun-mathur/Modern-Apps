package com.vayunmathur.notes.intents

import com.vayunmathur.library.intents.notes.NoteData
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.notes.data.NotesRepository
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

/** Assistant intent returning capped notes as shared note DTOs (binder + context guard). */
class GetIntent: AssistantIntent<Unit, List<NoteData>>(Unit.serializer(), ListSerializer(NoteData.serializer())) {

    private companion object {
        const val MAX_RESULTS = 50
        const val MAX_TITLE_CHARS = 120
        const val MAX_CONTENT_CHARS = 300
    }

    override suspend fun performCalculation(input: Unit): List<NoteData> {
        val repo = NotesRepository.get(this)
        return repo.getAll().take(MAX_RESULTS).map {
            NoteData(it.title.take(MAX_TITLE_CHARS), it.content.take(MAX_CONTENT_CHARS))
        }
    }
}
