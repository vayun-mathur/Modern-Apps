package com.vayunmathur.pdf.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode as ComposeBlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import com.vayunmathur.pdf.platform.PathOp
import com.vayunmathur.pdf.platform.PdfPrimitive

/** Stroke-path writer for [SafePdfDrawContext]. */
internal fun SafePdfDrawContext.drawStrokePath(prim: PdfPrimitive.StrokePath) {
    val path = reusePath
    path.reset()
    val ops = prim.pathOps
    val hasGeom = if (!ops.isNullOrEmpty()) {
        buildStrokeOpsPath(path, ops)
    } else {
        buildStrokePointsPath(path, prim.points, prim.closed)
    }
    if (!hasGeom) return

    // Rust emits width, dash lengths and dash phase all in page space
    // (draw.rs scales each by the CTM), so all three take the same
    // page->canvas factor. The miter limit is a ratio of miter length to
    // line width (PDF 32000-1 8.4.3.5) and must NOT be scaled.
    val pathEffect = if (prim.dash.size >= 2) {
        PathEffect.dashPathEffect(
            FloatArray(prim.dash.size) { prim.dash[it] * scale },
            prim.dashPhase * scale,
        )
    } else {
        null
    }
    val cap = when (prim.cap) {
        1 -> StrokeCap.Round
        2 -> StrokeCap.Square
        else -> StrokeCap.Butt
    }
    val join = when (prim.join) {
        1 -> StrokeJoin.Round
        2 -> StrokeJoin.Bevel
        else -> StrokeJoin.Miter
    }
    // PDF §8.4.3.2: `0 w` is a 1-device-pixel hairline regardless of zoom
    // (`Stroke.HairlineWidth` == 0f in Compose/Skia). Positive widths scale
    // with the page-to-canvas factor. Miter limit is clamped to >= 1.0.
    val strokeWidth = if (prim.hairline || prim.width == 0f) {
        Stroke.HairlineWidth
    } else {
        (prim.width * scale).coerceAtLeast(1f)
    }
    val style = Stroke(
        width = strokeWidth,
        miter = prim.miter.coerceAtLeast(1f),
        cap = cap,
        join = join,
        pathEffect = pathEffect,
    )
    with(scope) {
        if (inKnockoutGroup) {
            drawPath(path, Color.Black, style = style, blendMode = ComposeBlendMode.DstOut)
        }
        drawPath(
            path,
            Color(prim.color),
            style = style,
            blendMode = prim.blend.toCompose(),
        )
    }
}

private fun SafePdfDrawContext.buildStrokeOpsPath(
    path: androidx.compose.ui.graphics.Path,
    ops: List<PathOp>,
): Boolean {
    var any = false
    var subStartX = 0f
    var subStartY = 0f
    var subSegs = 0
    for (i in ops.indices) {
        when (val op = ops[i]) {
            is PathOp.Move -> {
                subStartX = op.x
                subStartY = op.y
                subSegs = 0
                val p = map(Offset(op.x, op.y))
                path.moveTo(p.x, p.y)
            }
            is PathOp.Line -> {
                // If an explicit closing Line back to Move is immediately followed by
                // Close, omit the redundant zero-length closing segment so Skia draws
                // a proper miter/round/bevel join at the start/end vertex.
                val nextIsClose = i + 1 < ops.size && ops[i + 1] === PathOp.Close
                if (!(nextIsClose && subSegs > 0 && op.x == subStartX && op.y == subStartY)) {
                    val p = map(Offset(op.x, op.y))
                    path.lineTo(p.x, p.y)
                }
                subSegs++
                any = true
            }
            is PathOp.Cubic -> {
                val a = map(Offset(op.x1, op.y1))
                val b = map(Offset(op.x2, op.y2))
                val c = map(Offset(op.x3, op.y3))
                path.cubicTo(a.x, a.y, b.x, b.y, c.x, c.y)
                subSegs++
                any = true
            }
            PathOp.Close -> {
                path.close()
                subSegs = 0
            }
        }
    }
    return any
}

private fun SafePdfDrawContext.buildStrokePointsPath(
    path: androidx.compose.ui.graphics.Path,
    points: List<Offset>,
    closed: Boolean,
): Boolean {
    if (points.size < 2) return false
    val start = map(points[0])
    path.moveTo(start.x, start.y)
    // For explicitly closed subpaths (`re S`, `h S`, `s`, `b`, `b*`), drop a
    // trailing vertex identical to the first before calling `path.close()` so
    // Skia renders a proper miter/bevel/round join at the start/end vertex
    // instead of two line caps.
    val endIdx = if (closed && points.size >= 3 && points.last() == points.first()) {
        points.size - 1
    } else {
        points.size
    }
    for (i in 1 until endIdx) {
        val p = map(points[i])
        path.lineTo(p.x, p.y)
    }
    if (closed) {
        path.close()
    }
    return true
}
