package com.vayunmathur.astronomy.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.sp
import com.vayunmathur.astronomy.data.model.SatelliteCategory
import com.vayunmathur.astronomy.platform.VisibleSatellite

private val SAT_VISIBLE_COLOR = Color(0xFF22D3EE)
private val SAT_SUNLIT_COLOR = Color(0xFF7DD3FC)
private val SAT_ECLIPSED_COLOR = Color(0xFF94A3B8)
private val SAT_ARC_GLOW_COLOR = Color(0x4422D3EE)
private val SAT_ARC_CORE_COLOR = Color(0xDD22D3EE)

/** Draws a glowing cyan orbital arc for a selected satellite across the sky map. */
internal fun DrawScope.drawSatelliteArc(points: List<Offset>) {
    if (points.size < 2) return
    val path = Path()
    points.forEachIndexed { idx, off ->
        if (idx == 0) path.moveTo(off.x, off.y) else path.lineTo(off.x, off.y)
    }
    drawPath(path, SAT_ARC_GLOW_COLOR, style = Stroke(width = 6f))
    drawPath(path, SAT_ARC_CORE_COLOR, style = Stroke(width = 2.2f))
}

/**
 * Draws above-horizon artificial satellites with a crisp solar-panel icon and label,
 * visually distinguishing naked-eye visible sunlit passes from eclipsed satellites.
 */
internal fun DrawScope.drawSatellites(
    projectedSatellites: List<Pair<VisibleSatellite, Offset>>,
    selectedId: String?,
    fovDeg: Float,
    textMeasurer: TextMeasurer,
) {
    projectedSatellites.forEach { (sat, off) ->
        val id = "SAT_${sat.entry.noradId}"
        val isSelected = id == selectedId
        val color =
            when {
                sat.state.isVisible -> SAT_VISIBLE_COLOR
                sat.state.isSunlit -> SAT_SUNLIT_COLOR
                else -> SAT_ECLIPSED_COLOR
            }

        if (sat.state.isVisible) {
            drawCircle(SAT_VISIBLE_COLOR.copy(alpha = 0.25f), radius = 12f, center = off)
        }

        // Crisp geometric satellite icon: angled solar-panel wings + central body diamond.
        val wingHalf = if (sat.entry.categoryEnum == SatelliteCategory.STATION) 8.5f else 6.5f
        val bodyRadius = if (sat.entry.categoryEnum == SatelliteCategory.STATION) 3.8f else 2.8f
        val wingDx = wingHalf * 0.78f
        val wingDy = wingHalf * 0.55f
        drawLine(
            color = color,
            start = Offset(off.x - wingDx, off.y - wingDy),
            end = Offset(off.x + wingDx, off.y + wingDy),
            strokeWidth = 2.2f,
        )
        // Crossbar solar-panel tips for clear satellite silhouette.
        val barDx = 2.4f
        val barDy = -3.2f
        drawLine(
            color = color,
            start = Offset(off.x - wingDx - barDx, off.y - wingDy - barDy),
            end = Offset(off.x - wingDx + barDx, off.y - wingDy + barDy),
            strokeWidth = 1.6f,
        )
        drawLine(
            color = color,
            start = Offset(off.x + wingDx - barDx, off.y + wingDy - barDy),
            end = Offset(off.x + wingDx + barDx, off.y + wingDy + barDy),
            strokeWidth = 1.6f,
        )
        drawCircle(color = color, radius = bodyRadius, center = off)

        val shouldLabel =
            isSelected ||
                sat.state.isVisible ||
                sat.entry.categoryEnum == SatelliteCategory.STATION ||
                sat.entry.categoryEnum == SatelliteCategory.TELESCOPE ||
                fovDeg < 55f
        if (shouldLabel) {
            drawText(
                textMeasurer,
                sat.entry.name,
                topLeft = off + Offset(10f, -9f),
                style = TextStyle(color, fontSize = 10.sp),
            )
        }
    }
}
