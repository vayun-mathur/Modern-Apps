package com.vayunmathur.pdf.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.vayunmathur.pdf.platform.EditablePageObject
import com.vayunmathur.pdf.platform.SafePdfDocument
import com.vayunmathur.pdf.platform.addCallout
import com.vayunmathur.pdf.platform.addNote
import com.vayunmathur.pdf.platform.detachAnnotation
import com.vayunmathur.pdf.platform.duplicateAnnotation
import com.vayunmathur.pdf.platform.moveAnnotation
import com.vayunmathur.pdf.platform.reattachAnnotation
import com.vayunmathur.pdf.platform.restorePageContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Mutable edit/search/session state for [SafePdfViewerScreen].
 *
 * UI preferences and session flags (search query, active tool/style, open dialogs)
 * survive configuration changes and process death via [safePdfViewerStateSaver].
 * Sensitive values such as [pendingEncryptPw] are deliberately excluded from saved state.
 */
internal class SafePdfViewerState(
    val scope: CoroutineScope,
) {
    var editMode by mutableStateOf(false)
    var showSaveMenu by mutableStateOf(false)
    var dirty by mutableStateOf(false)
    var tool by mutableStateOf(EditTool.SELECT)
    var shape by mutableStateOf(ShapeKind.RECT_OUTLINE)
    var markup by mutableStateOf(MarkupKind.HIGHLIGHT)
    var pendingNote by mutableStateOf<Pair<Int, Offset>?>(null)
    var pendingCallout by mutableStateOf<Triple<Int, Offset, Offset>?>(null)
    var polyDraft by mutableStateOf<PolyDraft?>(null)
    var color by mutableStateOf(Color.Red)
    var opacity by mutableFloatStateOf(1f)
    var strokeWidth by mutableFloatStateOf(2f)
    var showStyle by mutableStateOf(false)
    val undoStack = mutableStateListOf<EditAction>()
    val redoStack = mutableStateListOf<EditAction>()
    var nonUndoDirty by mutableStateOf(false)
    var pageCount by mutableIntStateOf(0)
    var pageLabels by mutableStateOf<List<String>>(emptyList())
    var pageMgrVersion by mutableIntStateOf(0)
    val pageVersions = mutableStateMapOf<Int, Int>()
    var selected by mutableStateOf<Pair<Int, Long>?>(null)
    var selectedContentObject by mutableStateOf<Pair<Int, Int>?>(null)
    var editingTextObject by mutableStateOf<Pair<Int, EditablePageObject>?>(null)
    var recoloringPathObject by mutableStateOf<Pair<Int, EditablePageObject>?>(null)
    var replaceImageTarget by mutableStateOf<Pair<Int, Int>?>(null)
    val drawColor get() = color.copy(alpha = opacity)

    var searching by mutableStateOf(false)
    var query by mutableStateOf("")
    var caseSensitive by mutableStateOf(false)
    var matches by mutableStateOf<List<Pair<Int, Rect>>>(emptyList())
    var matchIndex by mutableIntStateOf(0)

    var textSession by mutableStateOf<TextSession?>(null)
    var imageTarget by mutableStateOf<Pair<Int, Offset>?>(null)

    var showEncrypt by mutableStateOf(false)

    // Never persisted to SavedState: kept in memory only for the active export handshake.
    var pendingEncryptPw by mutableStateOf<String?>(null)

    fun markEdited(page: Int) {
        pageVersions[page] = (pageVersions[page] ?: 0) + 1
        dirty = true
    }

    fun registerCreated(
        page: Int,
        id: Long,
    ) {
        if (id != 0L) {
            undoStack.add(EditAction(page, id, EditKind.ADDED))
            redoStack.clear()
        }
    }

    fun undo(document: SafePdfDocument?) {
        val a = undoStack.removeLastOrNull()
        val doc = document
        if (a != null && doc != null) {
            scope.launch {
                when (a.kind) {
                    EditKind.ADDED -> doc.detachAnnotation(a.page, a.annotId)
                    EditKind.REMOVED -> doc.reattachAnnotation(a.page, a.annotId)
                    EditKind.MOVED ->
                        a.oldRect?.let {
                            doc.moveAnnotation(a.page, a.annotId, it[0], it[1], it[2], it[3])
                        }
                    EditKind.CONTENT_SNAPSHOT ->
                        a.beforeSnapshot?.let { doc.restorePageContent(a.page, it.bytes) }
                }
                redoStack.add(a)
                selected = null
                selectedContentObject = null
                markEdited(a.page)
            }
        }
    }

    fun redo(document: SafePdfDocument?) {
        val a = redoStack.removeLastOrNull()
        val doc = document
        if (a != null && doc != null) {
            scope.launch {
                when (a.kind) {
                    EditKind.ADDED -> doc.reattachAnnotation(a.page, a.annotId)
                    EditKind.REMOVED -> doc.detachAnnotation(a.page, a.annotId)
                    EditKind.MOVED ->
                        a.newRect?.let {
                            doc.moveAnnotation(a.page, a.annotId, it[0], it[1], it[2], it[3])
                        }
                    EditKind.CONTENT_SNAPSHOT ->
                        a.afterSnapshot?.let { doc.restorePageContent(a.page, it.bytes) }
                }
                undoStack.add(a)
                selected = null
                selectedContentObject = null
                markEdited(a.page)
            }
        }
    }

    fun registerContentSnapshot(
        page: Int,
        before: ByteArray,
        after: ByteArray,
    ) {
        undoStack.add(
            EditAction(
                page = page,
                annotId = 0L,
                kind = EditKind.CONTENT_SNAPSHOT,
                beforeSnapshot = ContentSnapshot(before),
                afterSnapshot = ContentSnapshot(after),
            ),
        )
        redoStack.clear()
    }

    fun registerMoved(
        page: Int,
        id: Long,
        oldR: List<Float>,
        newR: List<Float>,
    ) {
        undoStack.add(EditAction(page, id, EditKind.MOVED, oldR, newR))
        redoStack.clear()
    }

    fun commitText(
        session: TextSession?,
        document: SafePdfDocument?,
    ) = commitViewerText(this, session, document)

    fun commitTextAndClear(document: SafePdfDocument?) {
        commitText(textSession, document)
        textSession = null
    }

    fun startText(
        document: SafePdfDocument?,
        session: TextSession,
    ) {
        commitText(textSession, document)
        textSession = session
    }

    fun commitPoly(document: SafePdfDocument?) = commitViewerPoly(this, document)

    fun addPolyPoint(
        index: Int,
        point: Offset,
    ) {
        val d = polyDraft
        polyDraft =
            when {
                d == null -> PolyDraft(index, listOf(point), tool == EditTool.BEZIER)
                d.page == index -> d.copy(points = d.points + point)
                else -> d
            }
    }

    fun toggleEditMode(document: SafePdfDocument?) {
        commitText(textSession, document)
        textSession = null
        commitPoly(document)
        editMode = !editMode
        selected = null
        selectedContentObject = null
        editingTextObject = null
        recoloringPathObject = null
        replaceImageTarget = null
    }

    fun deleteSelected(document: SafePdfDocument?) {
        val sel = selected
        val doc = document
        if (sel != null && doc != null) {
            scope.launch {
                doc.detachAnnotation(sel.first, sel.second)
                undoStack.add(EditAction(sel.first, sel.second, EditKind.REMOVED))
                redoStack.clear()
                selected = null
                markEdited(sel.first)
            }
        }
    }

    fun duplicateSelected(document: SafePdfDocument?) {
        val sel = selected
        val doc = document
        if (sel != null && doc != null) {
            scope.launch {
                val newId = doc.duplicateAnnotation(sel.first, sel.second, 14f, -14f)
                registerCreated(sel.first, newId)
                if (newId != 0L) selected = sel.first to newId
                markEdited(sel.first)
            }
        }
    }

    fun applyRedactions(document: SafePdfDocument?) {
        val doc = document
        if (doc != null) {
            scope.launch {
                doc.applyRedactions()
                pageMgrVersion++
                nonUndoDirty = true
            }
        }
    }

    fun createNote(
        document: SafePdfDocument?,
        page: Int,
        point: Offset,
        text: String,
    ) {
        val doc = document
        if (doc != null) {
            scope.launch {
                val id = doc.addNote(page, point.x, point.y, drawColor.toArgb(), text)
                registerCreated(page, id)
                markEdited(page)
            }
        }
        pendingNote = null
    }

    fun createCallout(
        document: SafePdfDocument?,
        page: Int,
        a: Offset,
        b: Offset,
        text: String,
    ) {
        val doc = document
        if (doc != null) {
            scope.launch {
                val id = doc.addCallout(page, a.x, a.y, b.x, b.y, drawColor.toArgb(), 14f, text)
                registerCreated(page, id)
                markEdited(page)
            }
        }
        pendingCallout = null
    }

    fun onImagePicked(
        document: SafePdfDocument?,
        context: Context,
        imageUri: Uri?,
    ) {
        if (replaceImageTarget != null) {
            replaceViewerContentImage(this, document, context, imageUri)
        } else {
            addViewerImageStamp(this, document, context, imageUri)
        }
    }
}

@Composable
internal fun rememberSafePdfViewerState(): SafePdfViewerState {
    val scope = rememberCoroutineScope()
    return rememberSaveable(saver = safePdfViewerStateSaver(scope)) { SafePdfViewerState(scope) }
}
