package com.vayunmathur.pdf.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.vayunmathur.pdf.platform.EditablePageObject
import kotlin.math.roundToInt

private enum class ResizeCorner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

private const val HANDLE_HIT_PX = 36f
private const val HANDLE_RADIUS_PX = 10f
private const val MIN_BOX_PX = 16f
private const val MIN_SCALE_FACTOR = 0.15f
private const val MAX_SCALE_FACTOR = 8f
private val OUTLINE_COLOR = Color(0x661976D2)
private val SELECTED_COLOR = Color(0xFF1976D2)
private val SELECTED_FILL = Color(0x1E1976D2)
private val DASH_EFFECT = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)

private fun objectScreenRect(
    obj: EditablePageObject,
    ch: Float,
    scale: Float,
): Rect {
    val l = minOf(obj.x0, obj.x1) * scale
    val r = maxOf(obj.x0, obj.x1) * scale
    val t = ch - maxOf(obj.y0, obj.y1) * scale
    val b = ch - minOf(obj.y0, obj.y1) * scale
    return Rect(l, t, r, b)
}

private fun hitResizeCorner(
    pos: Offset,
    rect: Rect,
): ResizeCorner? =
    when {
        (pos - rect.topLeft).getDistance() <= HANDLE_HIT_PX -> ResizeCorner.TOP_LEFT
        (pos - rect.topRight).getDistance() <= HANDLE_HIT_PX -> ResizeCorner.TOP_RIGHT
        (pos - rect.bottomLeft).getDistance() <= HANDLE_HIT_PX -> ResizeCorner.BOTTOM_LEFT
        (pos - rect.bottomRight).getDistance() <= HANDLE_HIT_PX -> ResizeCorner.BOTTOM_RIGHT
        else -> null
    }

private fun resizedRect(
    orig: Rect,
    corner: ResizeCorner,
    pos: Offset,
): Rect =
    when (corner) {
        ResizeCorner.TOP_LEFT ->
            Rect(
                left = pos.x.coerceAtMost(orig.right - MIN_BOX_PX),
                top = pos.y.coerceAtMost(orig.bottom - MIN_BOX_PX),
                right = orig.right,
                bottom = orig.bottom,
            )
        ResizeCorner.TOP_RIGHT ->
            Rect(
                left = orig.left,
                top = pos.y.coerceAtMost(orig.bottom - MIN_BOX_PX),
                right = pos.x.coerceAtLeast(orig.left + MIN_BOX_PX),
                bottom = orig.bottom,
            )
        ResizeCorner.BOTTOM_LEFT ->
            Rect(
                left = pos.x.coerceAtMost(orig.right - MIN_BOX_PX),
                top = orig.top,
                right = orig.right,
                bottom = pos.y.coerceAtLeast(orig.top + MIN_BOX_PX),
            )
        ResizeCorner.BOTTOM_RIGHT ->
            Rect(
                left = orig.left,
                top = orig.top,
                right = pos.x.coerceAtLeast(orig.left + MIN_BOX_PX),
                bottom = pos.y.coerceAtLeast(orig.top + MIN_BOX_PX),
            )
    }

/**
 * Interactive overlay for [EditTool.CONTENT]: renders dashed outlines over
 * baked-in PDF objects, supports tap selection, drag-to-move, corner-handle
 * resizing, and a contextual action bar for editing text, replacing images,
 * recoloring vector paths, rotating, and deleting.
 */
@Composable
internal fun SafePdfContentEditOverlay(
    objects: List<EditablePageObject>,
    selectedId: Int?,
    cw: Float,
    ch: Float,
    scale: Float,
    pageIndex: Int,
    onSelect: (Int?) -> Unit,
    onTransform: (objIdx: Int, dx: Float, dy: Float, sx: Float, sy: Float, rotDeg: Float) -> Unit,
    onEditText: (EditablePageObject) -> Unit,
    onReplaceImage: (EditablePageObject) -> Unit,
    onRecolorPath: (EditablePageObject) -> Unit,
    onDelete: (EditablePageObject) -> Unit,
) {
    var moveDelta by remember(pageIndex) { mutableStateOf(Offset.Zero) }
    var previewRect by remember(pageIndex) { mutableStateOf<Rect?>(null) }

    val latestObjects by rememberUpdatedState(objects)
    val latestSelectedId by rememberUpdatedState(selectedId)
    val latestCh by rememberUpdatedState(ch)
    val latestScale by rememberUpdatedState(scale)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestOnTransform by rememberUpdatedState(onTransform)

    fun hitObject(screen: Offset): EditablePageObject? {
        val s = latestScale.coerceAtLeast(0.001f)
        val px = screen.x / s
        val py = (latestCh - screen.y) / s
        val pad = 4f / s
        return latestObjects
            .filter { o ->
                px in (minOf(o.x0, o.x1) - pad)..(maxOf(o.x0, o.x1) + pad) &&
                    py in (minOf(o.y0, o.y1) - pad)..(maxOf(o.y0, o.y1) + pad)
            }.minByOrNull { o ->
                kotlin.math.abs((o.x1 - o.x0) * (o.y1 - o.y0))
            }
    }

    val gestures =
        Modifier.pointerInput(pageIndex) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val start = down.position
                val curSel = latestObjects.firstOrNull { it.id == latestSelectedId }
                val selRect = curSel?.let { objectScreenRect(it, latestCh, latestScale) }
                val corner = selRect?.let { hitResizeCorner(start, it) }
                val hit = if (corner != null) curSel else hitObject(start)
                val canDrag = corner != null || (hit != null && hit.id == latestSelectedId)

                var dragging = false
                var lastPos = start
                moveDelta = Offset.Zero
                previewRect = null

                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    val pos = change.position
                    if (!dragging && (pos - start).getDistance() > viewConfiguration.touchSlop) {
                        dragging = true
                        if (canDrag) {
                            down.consume()
                            change.consume()
                        }
                    }
                    if (dragging && canDrag) {
                        change.consume()
                        if (corner != null) {
                            previewRect = resizedRect(selRect, corner, pos)
                        } else {
                            moveDelta += (pos - lastPos)
                        }
                    }
                    lastPos = pos
                }

                if (!dragging) {
                    latestOnSelect(hit?.id)
                } else if (canDrag && curSel != null) {
                    val s = latestScale.coerceAtLeast(0.001f)
                    val pRect = previewRect
                    if (corner != null && pRect != null) {
                        val sx =
                            (pRect.width / selRect.width.coerceAtLeast(1f))
                                .coerceIn(MIN_SCALE_FACTOR, MAX_SCALE_FACTOR)
                        val sy =
                            (pRect.height / selRect.height.coerceAtLeast(1f))
                                .coerceIn(MIN_SCALE_FACTOR, MAX_SCALE_FACTOR)
                        val dxCenter = (pRect.center.x - selRect.center.x) / s
                        val dyCenter = -(pRect.center.y - selRect.center.y) / s
                        latestOnTransform(curSel.id, dxCenter, dyCenter, sx, sy, 0f)
                    } else if (moveDelta != Offset.Zero) {
                        latestOnTransform(curSel.id, moveDelta.x / s, -moveDelta.y / s, 1f, 1f, 0f)
                    }
                }
                moveDelta = Offset.Zero
                previewRect = null
            }
        }

    val selectedObj = objects.firstOrNull { it.id == selectedId }
    val selectedScreenRect =
        selectedObj?.let { obj ->
            previewRect ?: objectScreenRect(obj, ch, scale).translate(moveDelta)
        }

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize().then(gestures)) {
            for (obj in objects) {
                val r =
                    if (obj.id == selectedId && selectedScreenRect != null) {
                        selectedScreenRect
                    } else {
                        objectScreenRect(obj, ch, scale)
                    }
                val isSelected = obj.id == selectedId
                if (isSelected) {
                    drawRect(color = SELECTED_FILL, topLeft = r.topLeft, size = Size(r.width, r.height))
                    drawRect(
                        color = SELECTED_COLOR,
                        topLeft = r.topLeft,
                        size = Size(r.width, r.height),
                        style = Stroke(width = 3f),
                    )
                    for (c in listOf(r.topLeft, r.topRight, r.bottomLeft, r.bottomRight)) {
                        drawCircle(color = Color.White, radius = HANDLE_RADIUS_PX, center = c)
                        drawCircle(
                            color = SELECTED_COLOR,
                            radius = HANDLE_RADIUS_PX,
                            center = c,
                            style = Stroke(width = 3f),
                        )
                    }
                } else {
                    drawRect(
                        color = OUTLINE_COLOR,
                        topLeft = r.topLeft,
                        size = Size(r.width, r.height),
                        style = Stroke(width = 1.5f, pathEffect = DASH_EFFECT),
                    )
                }
            }
        }

        if (selectedObj != null && selectedScreenRect != null && moveDelta == Offset.Zero && previewRect == null) {
            val density = LocalDensity.current
            val barHeightPx = with(density) { 48.dp.toPx() }
            val marginPx = with(density) { 8.dp.toPx() }
            val topY =
                if (selectedScreenRect.top - barHeightPx - marginPx >= 0f) {
                    selectedScreenRect.top - barHeightPx - marginPx
                } else {
                    (selectedScreenRect.bottom + marginPx).coerceAtMost((ch - barHeightPx).coerceAtLeast(0f))
                }
            val leftX = selectedScreenRect.left.coerceIn(marginPx, (cw - marginPx * 24f).coerceAtLeast(marginPx))
            ContentObjectActionBar(
                obj = selectedObj,
                modifier = Modifier.offset { IntOffset(leftX.roundToInt(), topY.roundToInt()) },
                onEditText = { onEditText(selectedObj) },
                onReplaceImage = { onReplaceImage(selectedObj) },
                onRotate90 = { onTransform(selectedObj.id, 0f, 0f, 1f, 1f, -90f) },
                onRecolorPath = { onRecolorPath(selectedObj) },
                onDelete = { onDelete(selectedObj) },
            )
        }
    }
}
