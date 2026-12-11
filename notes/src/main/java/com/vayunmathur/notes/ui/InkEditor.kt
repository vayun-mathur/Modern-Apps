package com.vayunmathur.notes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import androidx.ink.strokes.Stroke
import com.vayunmathur.library.ink.InkCanvasView
import com.vayunmathur.library.ink.SerializedStroke
import com.vayunmathur.library.ink.deserialize
import com.vayunmathur.library.ink.serialize
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.notes.R
import com.vayunmathur.library.ui.R as UiR

private const val TAG = "InkEditor"

/**
 * Full-screen handwriting editor for a single ink block. Supports pen /
 * highlighter / eraser, color and stroke-width selection, and undo / redo.
 * Returns the finished strokes through [onDone], or discards edits via [onCancel].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InkEditor(
    initialStrokes: List<SerializedStroke>,
    onDone: (List<SerializedStroke>) -> Unit,
    onCancel: () -> Unit,
) {
    val strokes = remember {
        mutableStateListOf<Stroke>().apply {
            addAll(
                initialStrokes.mapNotNull { stroke ->
                    try {
                        stroke.deserialize()
                    } catch (e: IllegalArgumentException) {
                        Log.status(TAG, "dropping malformed ink stroke", e)
                        null
                    }
                },
            )
        }
    }
    val redoStack = remember { mutableStateListOf<Stroke>() }

    var tool by rememberSaveable { mutableStateOf(InkTool.Pen) }
    var colorIndex by rememberSaveable { mutableIntStateOf(0) }
    var width by rememberSaveable { mutableFloatStateOf(6f) }
    val color = inkColors[colorIndex.coerceIn(0, inkColors.lastIndex)]
    val doneLabel = stringResource(UiR.string.done)

    val brush = remember(tool, color, width) {
        val family = if (tool == InkTool.Highlighter) StockBrushes.highlighter() else StockBrushes.pressurePen()
        Brush.createWithColorIntArgb(
            family = family,
            colorIntArgb = color.toArgb(),
            size = width,
            epsilon = 0.1f,
        )
    }

    AppScaffold(
        title = stringResource(R.string.drawing),
        onClose = onCancel,
        actions = {
            IconButton(
                onClick = { onDone(strokes.map { it.serialize() }) },
                modifier = Modifier.semantics { contentDescription = doneLabel },
            ) { IconCheck() }
        },
        bottomBar = {
            InkToolbar(
                tool = tool,
                onToolChange = { tool = it },
                color = color,
                onColorChange = { picked ->
                    val idx = inkColors.indexOf(picked)
                    if (idx >= 0) colorIndex = idx
                },
                width = width,
                onWidthChange = { width = it },
                canUndo = strokes.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                onUndo = { if (strokes.isNotEmpty()) redoStack.add(strokes.removeAt(strokes.size - 1)) },
                onRedo = { if (redoStack.isNotEmpty()) strokes.add(redoStack.removeAt(redoStack.size - 1)) },
            )
        },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface),
        ) {
            InkCanvasView(
                currentBrush = brush,
                finishedStrokes = strokes.toList(),
                onStrokeFinished = { strokes.add(it); redoStack.clear() },
                onStrokeErased = { strokes.remove(it) },
                eraserMode = tool == InkTool.Eraser,
                enabled = true,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
