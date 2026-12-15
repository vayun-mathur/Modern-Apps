package com.vayunmathur.calculator.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.calculator.R
import com.vayunmathur.calculator.domain.Expression
import com.vayunmathur.calculator.domain.ExpressionError
import com.vayunmathur.calculator.domain.FeatureKind
import com.vayunmathur.calculator.domain.GraphAnalysis
import com.vayunmathur.calculator.domain.GraphPoint
import com.vayunmathur.calculator.domain.formatResult
import com.vayunmathur.calculator.platform.CalculatorViewModel
import com.vayunmathur.calculator.platform.GraphActions
import com.vayunmathur.calculator.platform.GraphUiState
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/** Binds [CalculatorViewModel] to the stateless [GraphScreen]. */
@Composable
fun GraphPage(viewModel: CalculatorViewModel) {
    GraphScreen(state = viewModel.graphUiState, actions = viewModel)
}

/** How close a touch has to land, in dp, for a notable point to be revealed. */
private val TouchSlop = 28.dp

/** Upper bound on grid lines drawn per axis to guard against ULP stagnation at huge coordinates. */
private const val MAX_GRID_LINES = 64

internal fun parseExpressionOrNull(text: String): Expression? =
    try {
        Expression.parse(text)
    } catch (ignored: ExpressionError) {
        null
    }

@Composable
internal fun GraphCanvas(
    state: GraphUiState,
    actions: GraphActions,
    modifier: Modifier,
) {
    val axisColor = MaterialTheme.colorScheme.onSurface
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val surface = MaterialTheme.colorScheme.surface
    // Marker text uses the theme's foreground colour, not the curve's, so it stays legible
    // against the background whatever colour the curve happens to be.
    val markerTextColor = MaterialTheme.colorScheme.onSurface
    val textMeasurer = rememberTextMeasurer()
    // Both gesture handlers are keyed on Unit so a pinch isn't torn down mid-gesture, which
    // means they would otherwise capture the first composition's state forever.
    val currentState by rememberUpdatedState(state)

    // Colour lookup for markers, and the localised kind names, resolved outside the draw scope.
    val colorOf = remember(state.functions) { state.functions.associate { it.id to it.color } }
    val kindLabels =
        mapOf(
            FeatureKind.ROOT to stringResource(R.string.feature_root),
            FeatureKind.Y_INTERCEPT to stringResource(R.string.feature_y_intercept),
            FeatureKind.MINIMUM to stringResource(R.string.feature_minimum),
            FeatureKind.MAXIMUM to stringResource(R.string.feature_maximum),
            FeatureKind.INTERSECTION to stringResource(R.string.feature_intersection),
        )
    val canvasLabel = stringResource(R.string.graph_canvas_description)

    // Compile each function once per edit, not once per pan/zoom frame; null means it doesn't parse yet.
    val compiled =
        remember(state.functions) {
            state.functions.map { fn ->
                fn to if (fn.enabled && fn.text.isNotBlank()) parseExpressionOrNull(fn.text) else null
            }
        }

    BoxWithConstraints(modifier) {
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        Canvas(
            Modifier
                .fillMaxSize()
                .semantics { contentDescription = canvasLabel }
                .background(surface)
                .onSizeChanged { actions.setViewSize(it.width.toFloat(), it.height.toFloat()) }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val vp = currentState.viewport
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        val point = GraphPoint(vp.graphX(offset.x, w), vp.graphY(offset.y, h))
                        actions.tapGraph(point, TouchSlop.toPx() / vp.scale)
                    }
                }.pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val vp = currentState.viewport
                        actions.setViewport(
                            vp.transformed(
                                centroidX = centroid.x,
                                centroidY = centroid.y,
                                panX = pan.x,
                                panY = pan.y,
                                zoom = zoom,
                                widthPx = size.width.toFloat(),
                                heightPx = size.height.toFloat(),
                            ),
                        )
                    }
                },
        ) {
            val w = size.width
            val h = size.height
            val vp = state.viewport
            val scale = vp.scale

            fun px(gx: Double) = vp.screenX(gx, w)

            fun py(gy: Double) = vp.screenY(gy, h)

            val (minX, maxX, minY, maxY) = vp.bounds(w, h)
            val step = niceStep((w / 2) / scale)

            // ---- Grid + tick labels ----
            var gx = ceil(minX / step) * step
            var xLines = 0
            while (gx <= maxX && xLines < MAX_GRID_LINES) {
                val x = px(gx)
                drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                if (abs(gx) > step / 2) {
                    val layout = textMeasurer.measure(formatResult(gx), TextStyle(color = labelColor, fontSize = 10.sp))
                    drawText(layout, topLeft = Offset(x + 3f, (py(0.0) + 4f).coerceIn(0f, h - layout.size.height)))
                }
                val next = gx + step
                if (!next.isFinite() || next <= gx) break
                gx = next
                xLines++
            }
            var gy = ceil(minY / step) * step
            var yLines = 0
            while (gy <= maxY && yLines < MAX_GRID_LINES) {
                val y = py(gy)
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                if (abs(gy) > step / 2) {
                    val layout = textMeasurer.measure(formatResult(gy), TextStyle(color = labelColor, fontSize = 10.sp))
                    drawText(layout, topLeft = Offset((px(0.0) + 3f).coerceIn(0f, w - layout.size.width), y + 3f))
                }
                val next = gy + step
                if (!next.isFinite() || next <= gy) break
                gy = next
                yLines++
            }

            // ---- Axes ----
            drawLine(axisColor, Offset(px(0.0), 0f), Offset(px(0.0), h), strokeWidth = 2.5f)
            drawLine(axisColor, Offset(0f, py(0.0)), Offset(w, py(0.0)), strokeWidth = 2.5f)

            // ---- Curves ----
            // Drawn from the same sampler the analysis uses, so markers land on the drawn line.
            for ((fn, expr) in compiled) {
                if (expr == null) continue
                val curve =
                    GraphAnalysis.sample(
                        fn.id,
                        expr,
                        fn.polar,
                        state.angleMode,
                        minX,
                        maxX,
                        minY,
                        maxY,
                        w.toInt(),
                    )
                val path = Path()
                for (run in curve.runs) {
                    run.forEachIndexed { i, p ->
                        val sx = px(p.x)
                        val sy = py(p.y)
                        if (i == 0) path.moveTo(sx, sy) else path.lineTo(sx, sy)
                    }
                }
                drawPath(path, fn.color, style = Stroke(width = 3f))
            }

            // ---- Marker rings the user has revealed ----
            for (m in state.markers) {
                val mx = px(m.point.x)
                val my = py(m.point.y)
                if (mx < -20 || mx > w + 20 || my < -20 || my > h + 20) continue
                // An intersection belongs to two curves, so it takes the neutral theme colour.
                val ringColor = m.curveIds.singleOrNull()?.let { colorOf[it] } ?: markerTextColor
                drawCircle(surface, radius = 7f, center = Offset(mx, my))
                drawCircle(ringColor, radius = 7f, center = Offset(mx, my), style = Stroke(width = 3f))
            }
        }

        // ---- Marker labels as Compose text overlays (accessible + crisp text) ----
        val vp = state.viewport
        for (m in state.markers) {
            val mx = vp.screenX(m.point.x, boxW)
            val my = vp.screenY(m.point.y, boxH)
            if (mx < -20 || mx > boxW + 20 || my < -20 || my > boxH + 20) continue
            val kindLabel = kindLabels[m.kind].orEmpty()
            val coordsText = " (${formatResult(m.point.x)}, ${formatResult(m.point.y)})"
            val layout =
                textMeasurer.measure(
                    "$kindLabel$coordsText",
                    TextStyle(color = markerTextColor, fontSize = 11.sp),
                )
            val tx = (mx + 10f).coerceIn(0f, (boxW - layout.size.width).coerceAtLeast(0f))
            val ty = (my - layout.size.height - 6f).coerceIn(0f, (boxH - layout.size.height).coerceAtLeast(0f))
            Row(
                Modifier
                    .offset { IntOffset((tx - 3f).roundToInt().coerceAtLeast(0), (ty - 2f).roundToInt().coerceAtLeast(0)) }
                    .background(surface.copy(alpha = 0.85f))
                    .padding(horizontal = 3.dp, vertical = 1.dp),
            ) {
                Text(text = kindLabel, color = markerTextColor, fontSize = 11.sp, maxLines = 1)
                Text(text = coordsText, color = markerTextColor, fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}

/** Chooses a "nice" axis step (1, 2 or 5 × 10ⁿ) near [target] units. */
private fun niceStep(target: Double): Double {
    if (target <= 0 || target.isNaN() || target.isInfinite()) return 1.0
    val magnitude = 10.0.pow(floor(log10(target)))
    val normalized = target / magnitude
    val nice =
        when {
            normalized < 1.5 -> 1.0
            normalized < 3.5 -> 2.0
            normalized < 7.5 -> 5.0
            else -> 10.0
        }
    return nice * magnitude
}
