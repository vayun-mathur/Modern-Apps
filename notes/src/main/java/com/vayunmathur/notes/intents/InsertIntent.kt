package com.vayunmathur.notes.intents

import com.vayunmathur.library.intents.notes.NoteData
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.data.NotesRepository
import kotlinx.serialization.builtins.serializer

/** Assistant intent inserting a note from a shared note DTO. */
class InsertIntent: AssistantIntent<NoteData, Unit>(NoteData.serializer(), Unit.serializer()) {

    private companion object {
        const val MAX_TITLE_CHARS = 500
        const val MAX_CONTENT_CHARS = 100_000
    }

    override suspend fun performCalculation(input: NoteData) {
        val repo = NotesRepository.get(this)
        repo.upsert(
            Note(
                title = input.title.take(MAX_TITLE_CHARS),
                content = input.content.take(MAX_CONTENT_CHARS),
            ),
        )
    }
}
