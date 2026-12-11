package com.vayunmathur.pdf.ui

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.pdf.R
import com.vayunmathur.pdf.platform.SafePdfDocument
import com.vayunmathur.pdf.platform.addImageStamp
import com.vayunmathur.pdf.platform.addPoly
import com.vayunmathur.pdf.platform.addText
import com.vayunmathur.pdf.platform.deleteAnnotation
import com.vayunmathur.pdf.platform.editText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG_STATE_OPS = "SafePdfViewerState"
private const val KEY_EDIT_MODE = "edit_mode"
private const val KEY_SHOW_SAVE_MENU = "show_save_menu"
private const val KEY_TOOL = "tool"
private const val KEY_SHAPE = "shape"
private const val KEY_MARKUP = "markup"
private const val KEY_COLOR = "color"
private const val KEY_OPACITY = "opacity"
private const val KEY_STROKE_WIDTH = "stroke_width"
private const val KEY_SHOW_STYLE = "show_style"
private const val KEY_SEARCHING = "searching"
private const val KEY_QUERY = "query"
private const val KEY_CASE_SENSITIVE = "case_sensitive"
private const val KEY_MATCH_INDEX = "match_index"
private const val KEY_SHOW_ENCRYPT = "show_encrypt"
private const val KEY_PENDING_NOTE = "pending_note"
private const val KEY_PENDING_CALLOUT = "pending_callout"

/**
 * Saveable state for [SafePdfViewerState]. Preserves search query, active annotation
 * tool/style, and open dialogs across rotation and process death while deliberately
 * never persisting [SafePdfViewerState.pendingEncryptPw] or any PDF passwords.
 */
internal fun safePdfViewerStateSaver(scope: CoroutineScope): Saver<SafePdfViewerState, Bundle> =
    Saver(
        save = { state ->
            Bundle().apply {
                putBoolean(KEY_EDIT_MODE, state.editMode)
                putBoolean(KEY_SHOW_SAVE_MENU, state.showSaveMenu)
                putString(KEY_TOOL, state.tool.name)
                putString(KEY_SHAPE, state.shape.name)
                putString(KEY_MARKUP, state.markup.name)
                putInt(KEY_COLOR, state.color.toArgb())
                putFloat(KEY_OPACITY, state.opacity)
                putFloat(KEY_STROKE_WIDTH, state.strokeWidth)
                putBoolean(KEY_SHOW_STYLE, state.showStyle)
                putBoolean(KEY_SEARCHING, state.searching)
                putString(KEY_QUERY, state.query)
                putBoolean(KEY_CASE_SENSITIVE, state.caseSensitive)
                putInt(KEY_MATCH_INDEX, state.matchIndex)
                putBoolean(KEY_SHOW_ENCRYPT, state.showEncrypt)
                state.pendingNote?.let { (p, o) ->
                    putFloatArray(KEY_PENDING_NOTE, floatArrayOf(p.toFloat(), o.x, o.y))
                }
                state.pendingCallout?.let { (p, a, b) ->
                    putFloatArray(KEY_PENDING_CALLOUT, floatArrayOf(p.toFloat(), a.x, a.y, b.x, b.y))
                }
            }
        },
        restore = { bundle ->
            SafePdfViewerState(scope).apply {
                editMode = bundle.getBoolean(KEY_EDIT_MODE, false)
                showSaveMenu = bundle.getBoolean(KEY_SHOW_SAVE_MENU, false)
                tool =
                    bundle.getString(KEY_TOOL)?.let { name ->
                        EditTool.entries.firstOrNull { it.name == name }
                    } ?: EditTool.SELECT
                shape =
                    bundle.getString(KEY_SHAPE)?.let { name ->
                        ShapeKind.entries.firstOrNull { it.name == name }
                    } ?: ShapeKind.RECT_OUTLINE
                markup =
                    bundle.getString(KEY_MARKUP)?.let { name ->
                        MarkupKind.entries.firstOrNull { it.name == name }
                    } ?: MarkupKind.HIGHLIGHT
                color = Color(bundle.getInt(KEY_COLOR, Color.Red.toArgb()))
                opacity = bundle.getFloat(KEY_OPACITY, 1f).coerceIn(0.1f, 1f)
                strokeWidth = bundle.getFloat(KEY_STROKE_WIDTH, 2f).coerceIn(1f, 20f)
                showStyle = bundle.getBoolean(KEY_SHOW_STYLE, false)
                searching = bundle.getBoolean(KEY_SEARCHING, false)
                query = bundle.getString(KEY_QUERY, "")
                caseSensitive = bundle.getBoolean(KEY_CASE_SENSITIVE, false)
                matchIndex = bundle.getInt(KEY_MATCH_INDEX, 0).coerceAtLeast(0)
                showEncrypt = bundle.getBoolean(KEY_SHOW_ENCRYPT, false)
                bundle.getFloatArray(KEY_PENDING_NOTE)?.takeIf { it.size == 3 }?.let {
                    pendingNote = it[0].toInt() to Offset(it[1], it[2])
                }
                bundle.getFloatArray(KEY_PENDING_CALLOUT)?.takeIf { it.size == 5 }?.let {
                    pendingCallout = Triple(it[0].toInt(), Offset(it[1], it[2]), Offset(it[3], it[4]))
                }
            }
        },
    )

internal fun commitViewerText(
    state: SafePdfViewerState,
    session: TextSession?,
    document: SafePdfDocument?,
) {
    val s = session ?: return
    val doc = document ?: return
    val txt = s.value.text.trim()
    state.scope.launch {
        val newId =
            when {
                s.annotId != null && txt.isEmpty() -> {
                    doc.deleteAnnotation(s.page, s.annotId)
                    state.nonUndoDirty = true
                    0L
                }
                s.annotId != null -> {
                    doc.editText(s.page, s.annotId, txt)
                    state.nonUndoDirty = true
                    0L
                }
                txt.isNotEmpty() ->
                    doc.addText(
                        s.page,
                        s.origin.x,
                        s.origin.y - s.size * 1.3f,
                        s.origin.x + 220f,
                        s.origin.y,
                        s.color,
                        s.size,
                        txt,
                    )
                else -> return@launch
            }
        state.registerCreated(s.page, newId)
        state.markEdited(s.page)
    }
}

internal fun commitViewerPoly(
    state: SafePdfViewerState,
    document: SafePdfDocument?,
) {
    val d = state.polyDraft
    val doc = document
    if (d != null && doc != null && d.points.size >= 2) {
        val pts = if (d.bezier) flattenSmooth(d.points) else d.points
        val flat = FloatArray(pts.size * 2)
        pts.forEachIndexed { i, p ->
            flat[i * 2] = p.x
            flat[i * 2 + 1] = p.y
        }
        state.scope.launch {
            val id =
                doc.addPoly(
                    d.page,
                    flat,
                    state.drawColor.toArgb(),
                    state.strokeWidth,
                    fill = false,
                    closed = false,
                )
            state.registerCreated(d.page, id)
            state.markEdited(d.page)
        }
    }
    state.polyDraft = null
}

internal fun addViewerImageStamp(
    state: SafePdfViewerState,
    document: SafePdfDocument?,
    context: Context,
    imageUri: Uri?,
) {
    val doc = document
    val target = state.imageTarget
    state.imageTarget = null
    if (imageUri != null && doc != null && target != null) {
        state.scope.launch {
            val jpeg = withContext(Dispatchers.IO) { readAsJpeg(context, imageUri) }
            if (jpeg == null) {
                Log.status(TAG_STATE_OPS, "Failed to decode image stamp from $imageUri")
                AppMessages.show(context.getString(R.string.image_stamp_error))
                return@launch
            }
            val (index, pt) = target
            val w = 150f
            val h = w * jpeg.height / jpeg.width.coerceAtLeast(1)
            val id =
                doc.addImageStamp(
                    index,
                    pt.x,
                    pt.y - h,
                    pt.x + w,
                    pt.y,
                    jpeg.width,
                    jpeg.height,
                    jpeg.bytes,
                )
            if (id == 0L) {
                Log.status(TAG_STATE_OPS, "Native addImageStamp failed for page $index")
                AppMessages.show(context.getString(R.string.image_stamp_error))
                return@launch
            }
            state.registerCreated(index, id)
            state.markEdited(index)
        }
    }
}
