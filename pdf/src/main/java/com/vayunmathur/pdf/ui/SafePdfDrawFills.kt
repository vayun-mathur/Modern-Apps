package com.vayunmathur.pdf.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode as ComposeBlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Fill
import com.vayunmathur.pdf.platform.PathOp
import com.vayunmathur.pdf.platform.PdfPrimitive

/** Fill-path writer for [SafePdfDrawContext]: all contours/subpaths in one path so holes cut out. */
internal fun SafePdfDrawContext.drawFillPath(prim: PdfPrimitive.FillPath) {
    val path = reusePath
    path.reset()
    val ops = prim.pathOps
    val any = if (!ops.isNullOrEmpty()) {
        buildFillOpsPath(path, ops)
    } else {
        buildFillContoursPath(path, prim.contours)
    }
    if (!any) return
    path.fillType = if (prim.evenOdd) PathFillType.EvenOdd else PathFillType.NonZero
    with(scope) {
        if (inKnockoutGroup) {
            drawPath(path, Color.Black, style = Fill, blendMode = ComposeBlendMode.DstOut)
        }
        drawPath(path, Color(prim.color), style = Fill, blendMode = prim.blend.toCompose())
    }
}

private fun SafePdfDrawContext.buildFillOpsPath(
    path: androidx.compose.ui.graphics.Path,
    ops: List<PathOp>,
): Boolean {
    var any = false
    for (op in ops) {
        when (op) {
            is PathOp.Move -> {
                val p = map(Offset(op.x, op.y))
                path.moveTo(p.x, p.y)
            }
            is PathOp.Line -> {
                val p = map(Offset(op.x, op.y))
                path.lineTo(p.x, p.y)
                any = true
            }
            is PathOp.Cubic -> {
                val a = map(Offset(op.x1, op.y1))
                val b = map(Offset(op.x2, op.y2))
                val c = map(Offset(op.x3, op.y3))
                path.cubicTo(a.x, a.y, b.x, b.y, c.x, c.y)
                any = true
            }
            PathOp.Close -> path.close()
        }
    }
    return any
}

private fun SafePdfDrawContext.buildFillContoursPath(
    path: androidx.compose.ui.graphics.Path,
    contours: List<List<Offset>>,
): Boolean {
    var any = false
    for (contour in contours) {
        if (contour.size < 2) continue
        val first = map(contour[0])
        path.moveTo(first.x, first.y)
        for (i in 1 until contour.size) {
            val p = map(contour[i])
            path.lineTo(p.x, p.y)
        }
        path.close()
        any = true
    }
    return any
}
