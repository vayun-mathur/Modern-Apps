package com.vayunmathur.photos.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.vayunmathur.photos.domain.SimplePhotoEditState

/**
 * Direct axis-aligned crop overlay for Simple Photo Edit mode: dimmed outer scrim,
 * rule-of-thirds grid, 4 corner handles, 4 edge handles, and center drag-to-move.
 */
@Composable
internal fun SimplePhotoCropOverlay(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    onCropChange: (left: Float, top: Float, right: Float, bottom: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val width = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val height = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val onCropNow by rememberUpdatedState(onCropChange)
        val minSpan = SimplePhotoEditState.MIN_CROP_SPAN

        val lPx = left * width
        val tPx = top * height
        val rPx = right * width
        val bPx = bottom * height
        val cxPx = (lPx + rPx) / 2f
        val cyPx = (tPx + bPx) / 2f

        Canvas(modifier = Modifier.fillMaxSize()) {
            val cropRect = Rect(lPx, tPx, rPx, bPx)
            val dim = Path().apply {
                addRect(Rect(0f, 0f, width, height))
                addRect(cropRect)
                fillType = PathFillType.EvenOdd
            }
            drawPath(dim, Color.Black.copy(alpha = 0.55f))
            drawRect(
                color = Color.White,
                topLeft = Offset(lPx, tPx),
                size = androidx.compose.ui.geometry.Size(rPx - lPx, bPx - tPx),
                style = Stroke(width = 2.dp.toPx()),
            )
            val thirdW = (rPx - lPx) / 3f
            val thirdH = (bPx - tPx) / 3f
            val gridColor = Color.White.copy(alpha = 0.45f)
            val gridStroke = 1.dp.toPx()
            for (step in 1..2) {
                val gx = lPx + thirdW * step
                drawLine(gridColor, Offset(gx, tPx), Offset(gx, bPx), strokeWidth = gridStroke)
                val gy = tPx + thirdH * step
                drawLine(gridColor, Offset(lPx, gy), Offset(rPx, gy), strokeWidth = gridStroke)
            }
        }

        // Body drag moves the entire crop rectangle while keeping its size.
        Handle(Offset(cxPx, cyPx)) { d ->
            val dx = d.x / width
            val dy = d.y / height
            val spanX = right - left
            val spanY = bottom - top
            val nl = (left + dx).coerceIn(0f, 1f - spanX)
            val nt = (top + dy).coerceIn(0f, 1f - spanY)
            onCropNow(nl, nt, nl + spanX, nt + spanY)
        }

        // Corner handles.
        Handle(Offset(lPx, tPx)) { d ->
            val nl = (left + d.x / width).coerceIn(0f, right - minSpan)
            val nt = (top + d.y / height).coerceIn(0f, bottom - minSpan)
            onCropNow(nl, nt, right, bottom)
        }
        Handle(Offset(rPx, tPx)) { d ->
            val nr = (right + d.x / width).coerceIn(left + minSpan, 1f)
            val nt = (top + d.y / height).coerceIn(0f, bottom - minSpan)
            onCropNow(left, nt, nr, bottom)
        }
        Handle(Offset(lPx, bPx)) { d ->
            val nl = (left + d.x / width).coerceIn(0f, right - minSpan)
            val nb = (bottom + d.y / height).coerceIn(top + minSpan, 1f)
            onCropNow(nl, top, right, nb)
        }
        Handle(Offset(rPx, bPx)) { d ->
            val nr = (right + d.x / width).coerceIn(left + minSpan, 1f)
            val nb = (bottom + d.y / height).coerceIn(top + minSpan, 1f)
            onCropNow(left, top, nr, nb)
        }

        // Edge handles.
        Handle(Offset(lPx, cyPx)) { d ->
            onCropNow((left + d.x / width).coerceIn(0f, right - minSpan), top, right, bottom)
        }
        Handle(Offset(rPx, cyPx)) { d ->
            onCropNow(left, top, (right + d.x / width).coerceIn(left + minSpan, 1f), bottom)
        }
        Handle(Offset(cxPx, tPx)) { d ->
            onCropNow(left, (top + d.y / height).coerceIn(0f, bottom - minSpan), right, bottom)
        }
        Handle(Offset(cxPx, bPx)) { d ->
            onCropNow(left, top, right, (bottom + d.y / height).coerceIn(top + minSpan, 1f))
        }
    }
}
