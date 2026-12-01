package com.vayunmathur.astronomy.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.sp
import com.vayunmathur.astronomy.platform.VisibleDeepSky

/** Draws the projected deep-sky objects, labelled when bright enough to name at a glance. */
internal fun DrawScope.drawDeepSkyObjects(
    projectedDeep: List<Pair<VisibleDeepSky, Offset>>,
    textMeasurer: TextMeasurer,
) {
    projectedDeep.forEach { (vd, off) ->
        val color =
            when (vd.obj.type) {
                "galaxy" -> Color(0xFF90CAF9)
                "nebula" -> Color(0xFFCE93D8)
                "cluster" -> Color(0xFFFFCC80)
                else -> Color.White
            }
        drawCircle(color.copy(alpha = 0.8f), 6f, off)
        drawCircle(color, 6f, off, style = Stroke(1.5f))
        if (vd.obj.mag < 6) {
            drawText(
                textMeasurer,
                vd.obj.id,
                topLeft = off + Offset(8f, -8f),
                style = TextStyle(color, fontSize = 10.sp),
            )
        }
    }
}
