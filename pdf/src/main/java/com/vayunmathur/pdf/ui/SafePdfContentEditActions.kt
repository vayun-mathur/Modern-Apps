package com.vayunmathur.pdf.ui

import android.content.Context
import android.net.Uri
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.pdf.R
import com.vayunmathur.pdf.platform.EditablePageObject
import com.vayunmathur.pdf.platform.SafePdfDocument
import com.vayunmathur.pdf.platform.deletePageObject
import com.vayunmathur.pdf.platform.editPageText
import com.vayunmathur.pdf.platform.recolorPagePath
import com.vayunmathur.pdf.platform.replacePageImage
import com.vayunmathur.pdf.platform.snapshotPageContent
import com.vayunmathur.pdf.platform.transformPageObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG_CONTENT_ACTIONS = "SafePdfContentEdit"

/** Opaque page content + resources snapshot bytes for direct content-edit undo/redo. */
internal class ContentSnapshot(
    val bytes: ByteArray,
)

/** Grouped callbacks for direct content editing on one page. */
internal class ContentEditCallbacks(
    val onSelect: (Int?) -> Unit,
    val onTransform: (objIdx: Int, dx: Float, dy: Float, sx: Float, sy: Float, rotDeg: Float) -> Unit,
    val onEditText: (EditablePageObject) -> Unit,
    val onReplaceImage: (EditablePageObject) -> Unit,
    val onRecolorPath: (EditablePageObject) -> Unit,
    val onDelete: (EditablePageObject) -> Unit,
)

internal fun contentEditCallbacksForPage(
    state: SafePdfViewerState,
    document: SafePdfDocument?,
    context: Context,
    launchers: SafePdfLauncherSet,
    pageIndex: Int,
): ContentEditCallbacks =
    ContentEditCallbacks(
        onSelect = { id -> state.selectedContentObject = id?.let { pageIndex to it } },
        onTransform = { objIdx, dx, dy, sx, sy, rot ->
            commitContentTransform(state, document, context, pageIndex, objIdx, dx, dy, sx, sy, rot)
        },
        onEditText = { obj -> state.editingTextObject = pageIndex to obj },
        onReplaceImage = { obj ->
            state.replaceImageTarget = pageIndex to obj.id
            launchers.pickImage()
        },
        onRecolorPath = { obj -> state.recoloringPathObject = pageIndex to obj },
        onDelete = { obj -> commitContentDelete(state, document, context, pageIndex, obj.id) },
    )

/**
 * Snapshot [page], run [mutate], snapshot again, and register a reversible
 * [EditKind.CONTENT_SNAPSHOT] undo entry when the mutation succeeds.
 */
internal fun runContentEdit(
    state: SafePdfViewerState,
    document: SafePdfDocument?,
    context: Context,
    page: Int,
    clearSelection: Boolean = false,
    mutate: suspend (SafePdfDocument) -> Boolean,
) {
    val doc = document ?: return
    state.scope.launch {
        val before = doc.snapshotPageContent(page)
        val ok = mutate(doc)
        if (!ok) {
            Log.status(TAG_CONTENT_ACTIONS, "Direct content mutation failed on page $page")
            AppMessages.show(context.getString(R.string.content_edit_error))
            return@launch
        }
        val after = doc.snapshotPageContent(page)
        if (before != null && after != null) {
            state.registerContentSnapshot(page, before, after)
        } else {
            state.nonUndoDirty = true
        }
        if (clearSelection) {
            state.selectedContentObject = null
        }
        state.markEdited(page)
    }
}

internal fun commitContentTextEdit(
    state: SafePdfViewerState,
    document: SafePdfDocument?,
    context: Context,
    page: Int,
    objIdx: Int,
    newText: String,
    fontSize: Float,
    argb: Int,
) {
    state.editingTextObject = null
    runContentEdit(
        state = state,
        document = document,
        context = context,
        page = page,
        clearSelection = newText.isEmpty(),
    ) { doc ->
        doc.editPageText(page, objIdx, newText, fontSize, argb)
    }
}

internal fun commitContentPathRecolor(
    state: SafePdfViewerState,
    document: SafePdfDocument?,
    context: Context,
    page: Int,
    objIdx: Int,
    fillArgb: Int,
    strokeArgb: Int,
    lineWidth: Float,
) {
    state.recoloringPathObject = null
    runContentEdit(state, document, context, page) { doc ->
        doc.recolorPagePath(page, objIdx, fillArgb, strokeArgb, lineWidth)
    }
}

internal fun commitContentTransform(
    state: SafePdfViewerState,
    document: SafePdfDocument?,
    context: Context,
    page: Int,
    objIdx: Int,
    dx: Float,
    dy: Float,
    scaleX: Float = 1f,
    scaleY: Float = 1f,
    rotateDeg: Float = 0f,
) {
    runContentEdit(state, document, context, page) { doc ->
        doc.transformPageObject(page, objIdx, dx, dy, scaleX, scaleY, rotateDeg)
    }
}

internal fun commitContentDelete(
    state: SafePdfViewerState,
    document: SafePdfDocument?,
    context: Context,
    page: Int,
    objIdx: Int,
) {
    runContentEdit(state, document, context, page, clearSelection = true) { doc ->
        doc.deletePageObject(page, objIdx)
    }
}

internal fun replaceViewerContentImage(
    state: SafePdfViewerState,
    document: SafePdfDocument?,
    context: Context,
    imageUri: Uri?,
) {
    val target = state.replaceImageTarget
    state.replaceImageTarget = null
    val doc = document ?: return
    if (imageUri == null || target == null) return
    val (page, objIdx) = target
    state.scope.launch {
        val jpeg = withContext(Dispatchers.IO) { readAsJpeg(context, imageUri) }
        if (jpeg == null) {
            Log.status(TAG_CONTENT_ACTIONS, "Failed to decode replacement image from $imageUri")
            AppMessages.show(context.getString(R.string.image_stamp_error))
            return@launch
        }
        val before = doc.snapshotPageContent(page)
        val ok = doc.replacePageImage(page, objIdx, jpeg.width, jpeg.height, jpeg.bytes)
        if (!ok) {
            Log.status(TAG_CONTENT_ACTIONS, "Native replacePageImage failed on page $page obj=$objIdx")
            AppMessages.show(context.getString(R.string.content_edit_error))
            return@launch
        }
        val after = doc.snapshotPageContent(page)
        if (before != null && after != null) {
            state.registerContentSnapshot(page, before, after)
        } else {
            state.nonUndoDirty = true
        }
        state.markEdited(page)
    }
}
