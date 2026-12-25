package com.vayunmathur.notes.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.notes.R
import com.vayunmathur.notes.Route
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.data.NoteBlock
import com.vayunmathur.notes.data.NoteBody
import com.vayunmathur.notes.data.body
import com.vayunmathur.notes.data.randomBlockId
import com.vayunmathur.notes.data.withBody
import com.vayunmathur.notes.domain.canonicalTag
import com.vayunmathur.notes.domain.normalizeTags
import com.vayunmathur.notes.domain.withoutTag
import com.vayunmathur.notes.platform.NoteActions
import com.vayunmathur.notes.platform.NoteImageStore
import com.vayunmathur.notes.platform.NoteUiState
import com.vayunmathur.notes.platform.NotesViewModel
import com.vayunmathur.notes.platform.exportNoteMarkdown
import com.vayunmathur.notes.platform.markdownCacheUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "NotePage"
private const val INLINE_SHARE_CHAR_LIMIT = 100_000

/**
 * Binds the note with [noteID] to the stateless [NoteScreen]: owns the editable row, the
 * block list, and everything that needs a real device (image picker, clipboard, share).
 */
@Composable
fun NotePage(
    backStack: NavBackStack<Route>,
    notesViewModel: NotesViewModel,
    noteID: Long,
) {
    var note by notesViewModel.editableNote(noteID) { Note(0, "", "") }

    if (noteID != 0L && note.id == 0L) return

    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val messenger = rememberMessenger()
    val scope = rememberCoroutineScope()
    val shareNoteLabel = stringResource(R.string.share_note)
    val noteClipLabel = stringResource(R.string.note)
    val noAppMsg = stringResource(R.string.no_app_found)
    val importImageFailedMsg = stringResource(R.string.import_image_failed)
    val copyFailedMsg = stringResource(R.string.copy_note_failed)
    val tagCounts by notesViewModel.tagCounts.collectAsStateWithLifecycle()
    val knownTags = remember(tagCounts) { tagCounts.map { it.name } }

    // Local, editable copy of the note body: an ordered list of inline blocks
    // (text / image / ink). Every change is written back to [note], which persists
    // via the ViewModel's debounced upsert. Always ensure at least one text block
    // so a note synced with an empty blocks array stays editable.
    val blocks = remember(noteID) {
        val initial = note.body().blocks.ifEmpty { listOf(NoteBlock.Text("", randomBlockId())) }
        mutableStateListOf<NoteBlock>().apply { addAll(initial) }
    }
    fun commit() { note = note.withBody(NoteBody(blocks.toList())) }

    // The ink editor is a separate route (Route.InkEditor) and saves through its
    // own editableNote binding, so adopt a body written by that screen (or any
    // other writer) instead of overwriting it with this page's stale block list
    // on the next local edit. Local commits encode exactly [blocks], so this is
    // a no-op for this page's own edits.
    LaunchedEffect(note.blocks) {
        val parsed = note.body().blocks.ifEmpty { listOf(NoteBlock.Text("", randomBlockId())) }
        if (parsed != blocks.toList()) {
            blocks.clear()
            blocks.addAll(parsed)
        }
    }

    // Where inserted media lands: the text block that had focus when the picker
    // was opened. Kept in saveable state so it survives a trip to the system
    // photo picker even if the process is recreated while in the background.
    var insertAfterId by rememberSaveable(noteID) { mutableStateOf<String?>(null) }

    // Ink block waiting for this note to be persisted. A new note starts as
    // Route.Note(0) with no row: opening the ink editor at id 0 would make
    // InkEditorPage save the drawing into a separate blank note. Instead the
    // edit below is committed (which enqueues the first save) and the editor
    // opens under the assigned id once it lands.
    var pendingDrawingBlockId by rememberSaveable(noteID) { mutableStateOf<String?>(null) }
    LaunchedEffect(note.id, pendingDrawingBlockId) {
        val blockId = pendingDrawingBlockId ?: return@LaunchedEffect
        if (note.id == 0L) return@LaunchedEffect
        pendingDrawingBlockId = null
        // Canonicalise a new-note route to the persisted id, so returning
        // from the editor lands on the same note the drawing was saved to.
        if (noteID == 0L && backStack.last() is Route.Note) {
            backStack.setLast(Route.Note(note.id))
        }
        backStack.add(Route.InkEditor(note.id, blockId))
    }

    fun openDrawing(blockId: String) {
        // The route's id is stale for a note created in this editor: its real
        // id only exists on the editable note once its first save lands.
        val effectiveId = note.id.takeIf { it != 0L } ?: noteID.takeIf { it != 0L }
        if (effectiveId != null) {
            // Canonicalise a new-note route (Route.Note(0)) to its persisted id
            // before pushing FullscreenPage InkEditor; otherwise returning pops
            // back to Route.Note(0) and opens a blank note instead of this one.
            if (noteID == 0L && backStack.last() is Route.Note) {
                backStack.setLast(Route.Note(effectiveId))
            }
            backStack.add(Route.InkEditor(effectiveId, blockId))
        } else {
            commit()
            pendingDrawingBlockId = blockId
        }
    }

    fun insertBlock(block: NoteBlock) {
        val at = blocks.indexOfFirst { it.id == insertAfterId }.takeIf { it >= 0 }?.plus(1) ?: blocks.size
        blocks.add(at, block)
        // Keep a text block after inserted media so the user can keep typing below it.
        if (block !is NoteBlock.Text && (at + 1 > blocks.lastIndex || blocks[at + 1] !is NoteBlock.Text)) {
            blocks.add(at + 1, NoteBlock.Text("", randomBlockId()))
        }
        commit()
    }

    fun importImage(uri: Uri) {
        scope.launch {
            val name = withContext(Dispatchers.IO) { NoteImageStore.import(context, uri) }
            if (name != null) {
                insertBlock(NoteBlock.Image(name))
            } else {
                messenger.show(importImageFailedMsg)
            }
        }
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) importImage(uri)
    }

    LaunchedEffect(notesViewModel) {
        notesViewModel.shareRequests.collect { share ->
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/markdown"
                putExtra(Intent.EXTRA_STREAM, share.uri)
                // Only inline the markdown as text when it is small. Notes with images
                // embed base64 data URIs, which can be many MB and would overflow the
                // Binder transaction limit (TransactionTooLargeException). In that case
                // the .md file (EXTRA_STREAM) is the payload.
                if (share.markdown.length < INLINE_SHARE_CHAR_LIMIT) {
                    putExtra(Intent.EXTRA_TEXT, share.markdown)
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ExternalIntents.launch(context, Intent.createChooser(intent, shareNoteLabel))
        }
    }

    NoteScreen(
        state = NoteUiState(title = note.title, blocks = blocks.toList(), tags = note.tags, knownTags = knownTags),
        sharedTextKey = "note-title-$noteID",
        actions = object : NoteActions {
            override fun back() = backStack.pop()

            override fun setTitle(title: String) { note = note.copy(title = title) }

            // Tags save through the same debounced editableNote write as the title,
            // so they get the same updatedAt bump and sync as any other edit.
            override fun addTag(tag: String) {
                val clean = canonicalTag(tag, knownTags) ?: return
                note = note.copy(tags = normalizeTags(note.tags + clean))
            }

            override fun removeTag(tag: String) { note = note.copy(tags = withoutTag(note.tags, tag)) }

            override fun setBlockMarkdown(id: String, markdown: String) {
                val i = blocks.indexOfFirst { it.id == id }
                if (i >= 0) {
                    blocks[i] = NoteBlock.Text(markdown, id)
                    commit()
                }
            }

            override fun addImage(afterBlockId: String?) {
                insertAfterId = afterBlockId
                try {
                    pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                } catch (e: ActivityNotFoundException) {
                    Log.status(TAG, "photo picker unavailable", e)
                    messenger.show(noAppMsg)
                }
            }

            override fun addDrawing(afterBlockId: String?) {
                // A fresh block id that is not in the note yet: InkEditorPage
                // inserts the block under this id when the drawing is confirmed
                // (and inserts nothing on cancel, as before). [afterBlockId] is
                // not carried in the route, so a confirmed new drawing lands at
                // the end of the note.
                openDrawing(randomBlockId())
            }

            override fun editDrawing(block: NoteBlock.Ink) {
                openDrawing(block.id)
            }

            override fun resizeImage(id: String, widthFraction: Float) {
                val i = blocks.indexOfFirst { it.id == id }
                val block = blocks.getOrNull(i) as? NoteBlock.Image ?: return
                blocks[i] = block.copy(widthFraction = widthFraction)
                commit()
            }

            override fun moveBlock(id: String, delta: Int) {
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
                    // Content-addressed images dedupe to one shared file:
                    // only delete it when no other block or note references
                    // it (see NotesViewModel.deleteImageIfUnreferenced).
                    notesViewModel.deleteImageIfUnreferenced(
                        fileName = block.fileName,
                        excludingNoteId = note.id,
                        stillReferenced = blocks.any {
                            it is NoteBlock.Image && it.fileName == block.fileName
                        },
                    )
                }
                commit()
            }

            override fun copyNote() {
                scope.launch {
                    @Suppress("TooGenericExceptionCaught")
                    try {
                        val clip = withContext(Dispatchers.IO) {
                            val markdown = exportNoteMarkdown(context, note)
                            // Big base64 images blow past Binder's ~1MB clip limit
                            // (TransactionTooLargeException), so for large notes copy a
                            // URI to the exported .md instead of the raw text.
                            if (markdown.length < INLINE_SHARE_CHAR_LIMIT) {
                                ClipData.newPlainText(noteClipLabel, markdown)
                            } else {
                                val uri = markdownCacheUri(context, note, markdown)
                                ClipData.newUri(context.contentResolver, noteClipLabel, uri)
                            }
                        }
                        clipboard.setClipEntry(ClipEntry(clip))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.error(TAG, "Error copying note to clipboard", e)
                        messenger.show(copyFailedMsg)
                    }
                }
            }

            override fun shareNote() = notesViewModel.requestShare(note)

            override fun deleteNote() {
                val persistedId = note.id.takeIf { it != 0L } ?: noteID.takeIf { it != 0L }
                backStack.pushOrReplace(
                    Route.DeleteNoteDialog(
                        noteIds = listOfNotNull(persistedId),
                        syncIds = listOfNotNull(note.syncId.takeIf { it.isNotBlank() }),
                        noteTitle = note.title.trim(),
                        popNoteRoute = true,
                    ),
                )
            }
        },
    )
}
