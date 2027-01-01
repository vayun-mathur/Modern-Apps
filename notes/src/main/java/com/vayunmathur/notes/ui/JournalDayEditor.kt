package com.vayunmathur.notes.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.OdfMarkdownEditorController
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.notes.Route
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.data.NoteBlock
import com.vayunmathur.notes.data.NoteBody
import com.vayunmathur.notes.data.body
import com.vayunmathur.notes.data.randomBlockId
import com.vayunmathur.notes.data.withBody
import com.vayunmathur.notes.domain.canonicalTag
import com.vayunmathur.notes.domain.hasJournalContent
import com.vayunmathur.notes.domain.normalizeTags
import com.vayunmathur.notes.domain.withoutTag
import com.vayunmathur.notes.platform.NoteActions
import com.vayunmathur.notes.platform.NoteUiState
import com.vayunmathur.notes.platform.NotesViewModel
import com.vayunmathur.notes.platform.rememberEditableJournalNote
import com.vayunmathur.notes.ui.components.NoteEditorBody

/**
 * Bridge registered by each composed [JournalDayEditor] so [JournalPage] can invoke
 * top-bar/bottom-bar actions and flush pending edits when turning pages.
 */
class JournalDayHandle(
    val note: () -> Note,
    val hasContent: () -> Boolean,
    val flush: () -> Unit,
    val insertImage: (afterBlockId: String?, fileName: String) -> Unit,
    val openNewDrawing: () -> Unit,
)

/**
 * Binds one daily journal page ([dateIso], ISO-8601 `YYYY-MM-DD`) to [NotesViewModel]
 * and renders the shared [NoteEditorBody].
 */
@Composable
fun JournalDayEditor(
    dateIso: String,
    notesViewModel: NotesViewModel,
    backStack: NavBackStack<Route>,
    onFocusChange: (String?, OdfMarkdownEditorController?) -> Unit,
    onRegisterHandle: (String, JournalDayHandle?) -> Unit,
) {
    val editable = rememberEditableJournalNote(notesViewModel, dateIso)
    if (!editable.hasLoaded) {
        Box(Modifier.fillMaxSize())
        return
    }

    val tagCounts by notesViewModel.tagCounts.collectAsStateWithLifecycle()
    val knownTags = remember(tagCounts) { tagCounts.map { it.name } }
    val note = editable.note

    // Keyed on syncId so deleting a saved journal entry resets blocks cleanly to a blank day.
    key(note.syncId) {
        val currentNoteState = remember { mutableStateOf(note) }
        currentNoteState.value = note

        fun updateNote(updated: Note) {
            currentNoteState.value = updated
            editable.setNote(updated)
        }

        val blocks =
            remember(dateIso, note.syncId) {
                val initial = note.body().blocks.ifEmpty { listOf(NoteBlock.Text("", randomBlockId())) }
                mutableStateListOf<NoteBlock>().apply { addAll(initial) }
            }

        fun commit() {
            updateNote(currentNoteState.value.withBody(NoteBody(blocks.toList())))
        }

        // Adopt body edits written by Route.InkEditor or external sync.
        LaunchedEffect(note.blocks) {
            val parsed = note.body().blocks.ifEmpty { listOf(NoteBlock.Text("", randomBlockId())) }
            if (parsed != blocks.toList()) {
                blocks.clear()
                blocks.addAll(parsed)
            }
        }

        var pendingDrawingBlockId by rememberSaveable(dateIso, note.syncId) { mutableStateOf<String?>(null) }
        LaunchedEffect(note.id, pendingDrawingBlockId) {
            val blockId = pendingDrawingBlockId ?: return@LaunchedEffect
            if (note.id == 0L) return@LaunchedEffect
            pendingDrawingBlockId = null
            backStack.add(Route.InkEditor(note.id, blockId))
        }

        fun openDrawing(blockId: String) {
            val effectiveId = note.id.takeIf { it != 0L }
            if (effectiveId != null) {
                backStack.add(Route.InkEditor(effectiveId, blockId))
            } else {
                editable.ensurePersisted()
                pendingDrawingBlockId = blockId
            }
        }

        fun insertImageBlock(
            afterBlockId: String?,
            fileName: String,
        ) {
            val at = blocks.indexOfFirst { it.id == afterBlockId }.takeIf { it >= 0 }?.plus(1) ?: blocks.size
            blocks.add(at, NoteBlock.Image(fileName))
            if (at + 1 > blocks.lastIndex || blocks[at + 1] !is NoteBlock.Text) {
                blocks.add(at + 1, NoteBlock.Text("", randomBlockId()))
            }
            commit()
        }

        val currentFlushState = remember { mutableStateOf(editable.flushNow) }
        currentFlushState.value = editable.flushNow
        val currentInsertImageState = remember { mutableStateOf(::insertImageBlock) }
        currentInsertImageState.value = ::insertImageBlock
        val currentOpenDrawingState = remember { mutableStateOf({ openDrawing(randomBlockId()) }) }
        currentOpenDrawingState.value = { openDrawing(randomBlockId()) }

        DisposableEffect(dateIso, note.syncId) {
            val handle =
                JournalDayHandle(
                    note = { currentNoteState.value },
                    hasContent = {
                        val live = currentNoteState.value
                        live.id != 0L || live.hasJournalContent()
                    },
                    flush = { currentFlushState.value.invoke() },
                    insertImage = { afterId, fileName -> currentInsertImageState.value.invoke(afterId, fileName) },
                    openNewDrawing = { currentOpenDrawingState.value.invoke() },
                )
            onRegisterHandle(dateIso, handle)
            onDispose {
                currentFlushState.value.invoke()
                onRegisterHandle(dateIso, null)
            }
        }

        NoteEditorBody(
            state =
                NoteUiState(
                    title = note.title,
                    blocks = blocks.toList(),
                    tags = note.tags,
                    knownTags = knownTags,
                ),
            actions =
                object : NoteActions {
                    override fun setTitle(title: String) {
                        updateNote(currentNoteState.value.copy(title = title))
                    }

                    override fun addTag(tag: String) {
                        val clean = canonicalTag(tag, knownTags) ?: return
                        val current = currentNoteState.value
                        updateNote(current.copy(tags = normalizeTags(current.tags + clean)))
                    }

                    override fun removeTag(tag: String) {
                        val current = currentNoteState.value
                        updateNote(current.copy(tags = withoutTag(current.tags, tag)))
                    }

                    override fun setBlockMarkdown(
                        id: String,
                        markdown: String,
                    ) {
                        val i = blocks.indexOfFirst { it.id == id }
                        if (i >= 0) {
                            blocks[i] = NoteBlock.Text(markdown, id)
                            commit()
                        }
                    }

                    override fun editDrawing(block: NoteBlock.Ink) {
                        openDrawing(block.id)
                    }

                    override fun resizeImage(
                        id: String,
                        widthFraction: Float,
                    ) {
                        val i = blocks.indexOfFirst { it.id == id }
                        val block = blocks.getOrNull(i) as? NoteBlock.Image ?: return
                        blocks[i] = block.copy(widthFraction = widthFraction)
                        commit()
                    }

                    override fun moveBlock(
                        id: String,
                        delta: Int,
                    ) {
                        val i = blocks.indexOfFirst { it.id == id }
                        val j = i + delta
                        if (i < 0 || j < 0 || j > blocks.lastIndex) return
                        val moved = blocks.removeAt(i)
                        blocks.add(j, moved)
                        commit()
                    }

                    override fun deleteBlock(id: String) {
                        val i = blocks.indexOfFirst { it.id == id }
                        if (i < 0) return
                        val block = blocks[i]
                        blocks.removeAt(i)
                        if (blocks.isEmpty()) blocks.add(NoteBlock.Text("", randomBlockId()))
                        if (block is NoteBlock.Image) {
                            notesViewModel.deleteImageIfUnreferenced(
                                fileName = block.fileName,
                                excludingNoteId = note.id,
                                stillReferenced =
                                    blocks.any {
                                        it is NoteBlock.Image && it.fileName == block.fileName
                                    },
                            )
                        }
                        commit()
                    }
                },
            onFocusChange = onFocusChange,
        )
    }
}
