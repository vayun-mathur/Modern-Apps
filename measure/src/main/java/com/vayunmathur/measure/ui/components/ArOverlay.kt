package com.vayunmathur.measure.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.measure.R
import com.vayunmathur.measure.domain.ArFlowState
import com.vayunmathur.measure.domain.Units
import com.vayunmathur.measure.domain.segmentsOf
import com.vayunmathur.measure.platform.ArMeasureUiState

/**
 * Anchor/edge overlay with a continuous centre reticle. The reticle is
 * the placement point: any tap places at the reticle hit, never at the
 * finger's raw ray, so what the user sees centred is exactly what gets
 * measured. Each segment carries its length at its mid-point.
 */
@Composable
fun ArOverlay(
    state: ArMeasureUiState,
    screenPoints: List<Offset?>,
    onCanvasSized: (Size) -> Unit,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val surface = MaterialTheme.colorScheme.surface
    val onSurface = MaterialTheme.colorScheme.onSurface
    val error = MaterialTheme.colorScheme.error
    val ready = state.flowState is ArFlowState.Ready
    val searching = state.flowState is ArFlowState.Searching
    val segmentLabels =
        segmentsOf(state.anchors).map {
            Units.formatLength(it.lengthM, state.unitSystem, state.useFractionalInches)
        }
    val overlayDescription =
        when {
            ready -> pluralStringResource(R.plurals.ar_overlay_ready, state.anchors.size, state.anchors.size)
            searching -> pluralStringResource(R.plurals.ar_overlay_searching, state.anchors.size, state.anchors.size)
            else -> pluralStringResource(R.plurals.ar_overlay_scanning, state.anchors.size, state.anchors.size)
        }

    Canvas(
        modifier
            .semantics { contentDescription = overlayDescription }
            .onSizeChanged { onCanvasSized(Size(it.width.toFloat(), it.height.toFloat())) }
            .pointerInput(ready) {
                if (!ready) return@pointerInput
                detectTapGestures { onTap() }
            },
    ) {
        // Reticle at the centre: filled when a sane hit is selected,
        // hollow while searching, hidden until tracking starts.
        if (ready || searching) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val reticleColor = if (ready) primary else error
            drawCircle(reticleColor.copy(alpha = 0.9f), 6f, c)
            drawCircle(reticleColor.copy(alpha = 0.4f), 22f, c, style = Stroke(2f))
        }

        val labelStyle = TextStyle(fontSize = 13.sp, color = onSurface)
        for (i in 0 until screenPoints.size - 1) {
            val a = screenPoints[i]
            val b = screenPoints[i + 1]
            if (a != null && b != null) {
                drawLine(primary, a, b, 4f)
                val label = segmentLabels.getOrNull(i)
                if (label != null) {
                    val mid = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)
                    val layout = measurer.measure(label, labelStyle)
                    val padX = 12f
                    val padY = 6f
                    val topLeft =
                        Offset(
                            mid.x - layout.size.width / 2f,
                            mid.y - layout.size.height - 14f,
                        )
                    drawRoundRect(
                        color = surface.copy(alpha = 0.85f),
                        topLeft = Offset(topLeft.x - padX, topLeft.y - padY),
                        size = Size(layout.size.width + padX * 2, layout.size.height + padY * 2),
                        cornerRadius = CornerRadius(12f, 12f),
                    )
                    drawText(layout, topLeft = topLeft)
                }
            }
        }
        if (state.polygonClosed && screenPoints.size >= 3) {
            val a = screenPoints.last()
            val b = screenPoints.first()
            if (a != null && b != null) drawLine(primary, a, b, 4f)
        }
        for (p in screenPoints) {
            if (p == null) continue
            drawCircle(primary, 12f, p)
            drawCircle(onPrimary, 5f, p)
        }
    }
}
