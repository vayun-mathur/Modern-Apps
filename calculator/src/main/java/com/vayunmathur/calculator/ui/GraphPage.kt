package com.vayunmathur.calculator.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.calculator.R
import com.vayunmathur.calculator.domain.Expression
import com.vayunmathur.calculator.domain.FeatureKind
import com.vayunmathur.calculator.domain.GraphAnalysis
import com.vayunmathur.calculator.domain.GraphPoint
import com.vayunmathur.calculator.domain.formatResult
import com.vayunmathur.calculator.platform.CalculatorViewModel
import com.vayunmathur.calculator.platform.GraphActions
import com.vayunmathur.calculator.platform.GraphFunction
import com.vayunmathur.calculator.platform.GraphUiState
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconKeyboardArrowDown
import com.vayunmathur.library.ui.IconKeyboardArrowUp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.ToggleButton
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Binds [CalculatorViewModel] to the stateless [GraphScreen]. */
@Composable
fun GraphPage(viewModel: CalculatorViewModel) {
    GraphScreen(state = viewModel.graphUiState, actions = viewModel)
}

/** How close a touch has to land, in dp, for a notable point to be revealed. */
private val TouchSlop = 28.dp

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
    val colorOf = state.functions.associate { it.id to it.color }
    val kindLabels =
        mapOf(
            FeatureKind.ROOT to stringResource(R.string.feature_root),
            FeatureKind.Y_INTERCEPT to stringResource(R.string.feature_y_intercept),
            FeatureKind.MINIMUM to stringResource(R.string.feature_minimum),
            FeatureKind.MAXIMUM to stringResource(R.string.feature_maximum),
            FeatureKind.INTERSECTION to stringResource(R.string.feature_intersection),
        )

    // Compile each function once per edit, not once per frame; null means it doesn't parse yet.
    val compiled =
        state.functions.map { fn ->
            fn to
                if (fn.enabled && fn.text.isNotBlank()) runCatching { Expression.parse(fn.text) }.getOrNull() else null
        }

    Canvas(
        modifier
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
        while (gx <= maxX) {
            val x = px(gx)
            drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
            if (abs(gx) > step / 2) {
                val layout = textMeasurer.measure(formatResult(gx), TextStyle(color = labelColor, fontSize = 10.sp))
                drawText(layout, topLeft = Offset(x + 3f, (py(0.0) + 4f).coerceIn(0f, h - layout.size.height)))
            }
            gx += step
        }
        var gy = ceil(minY / step) * step
        while (gy <= maxY) {
            val y = py(gy)
            drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            if (abs(gy) > step / 2) {
                val layout = textMeasurer.measure(formatResult(gy), TextStyle(color = labelColor, fontSize = 10.sp))
                drawText(layout, topLeft = Offset((px(0.0) + 3f).coerceIn(0f, w - layout.size.width), y + 3f))
            }
            gy += step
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

        // ---- Markers the user has revealed ----
        for (m in state.markers) {
            val mx = px(m.point.x)
            val my = py(m.point.y)
            if (mx < -20 || mx > w + 20 || my < -20 || my > h + 20) continue
            // An intersection belongs to two curves, so it takes the neutral theme colour.
            val ringColor = m.curveIds.singleOrNull()?.let { colorOf[it] } ?: markerTextColor
            drawCircle(surface, radius = 7f, center = Offset(mx, my))
            drawCircle(ringColor, radius = 7f, center = Offset(mx, my), style = Stroke(width = 3f))

            val text = "${kindLabels[m.kind]} (${formatResult(m.point.x)}, ${formatResult(m.point.y)})"
            val layout = textMeasurer.measure(text, TextStyle(color = markerTextColor, fontSize = 11.sp))
            val tx = (mx + 10f).coerceIn(0f, (w - layout.size.width).coerceAtLeast(0f))
            val ty = (my - layout.size.height - 6f).coerceIn(0f, (h - layout.size.height).coerceAtLeast(0f))
            // A surface-coloured plate keeps the label readable where it overlaps a curve.
            drawRect(
                surface.copy(alpha = 0.85f),
                topLeft = Offset(tx - 3f, ty - 2f),
                size = Size(layout.size.width + 6f, layout.size.height + 4f),
            )
            drawText(layout, topLeft = Offset(tx, ty))
        }
    }
}

/** Roughly four rows; past that the list scrolls rather than eating the canvas. */
private val EditorListMaxHeight = 240.dp

@Composable
internal fun FunctionEditors(
    state: GraphUiState,
    actions: GraphActions,
    fillListHeight: Boolean = false,
) {
    var expanded by rememberSaveable { mutableStateOf(true) }
    Column(if (fillListHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AssistChip(
                onClick = {
                    actions.addFunction()
                    expanded = true
                },
                label = { Text(stringResource(R.string.add_function), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { IconAdd() },
            )
            Spacer(Modifier.weight(1f))
            IconButton({ expanded = !expanded }) {
                if (expanded) IconKeyboardArrowDown() else IconKeyboardArrowUp()
            }
        }
        if (expanded) {
            val listMod =
                if (fillListHeight) {
                    Modifier.fillMaxWidth().weight(1f)
                } else {
                    Modifier.fillMaxWidth().heightIn(max = EditorListMaxHeight)
                }
            LazyColumn(
                listMod,
                contentPadding = PaddingValues(start = 4.dp, end = 4.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(state.functions, key = { it.id }) { fn -> FunctionRow(actions, fn) }
            }
        }
    }
}

/** One curve on a single line: swatch, coordinate-system toggle, expression, delete. */
@Composable
private fun FunctionRow(
    actions: GraphActions,
    fn: GraphFunction,
) {
    val focusManager = LocalFocusManager.current
    val error = fn.text.isNotBlank() && runCatching { Expression.parse(fn.text) }.isFailure
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClickLabel = stringResource(R.string.toggle_curve_visibility)) {
                    actions.toggleFunction(fn.id)
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(20.dp).clip(CircleShape).then(
                    if (fn.enabled) {
                        Modifier.background(fn.color)
                    } else {
                        Modifier.border(2.dp, fn.color, CircleShape)
                    },
                ),
            )
        }
        ToggleButton(
            checked = fn.polar,
            onCheckedChange = { actions.togglePolar(fn.id) },
            modifier = Modifier.padding(end = 6.dp),
        ) { Text(if (fn.polar) "r=" else "y=", maxLines = 1, softWrap = false) }
        OutlinedTextField(
            value = fn.text,
            onValueChange = { actions.updateFunction(fn.id, it) },
            modifier = Modifier.weight(1f),
            singleLine = true,
            isError = error,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            placeholder = { Text(if (fn.polar) "f(θ)" else "f(x)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
        IconButton({ actions.removeFunction(fn.id) }) { IconClose() }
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
