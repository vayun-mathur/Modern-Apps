package com.vayunmathur.library.ink

import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView

private class InkViewHolder(
    val finishedStrokesView: FinishedStrokesView,
    val state: InkState,
)

/**
 * Interactive stylus and finger ink canvas displaying [finishedStrokes], optional
 * [textElements], selection indicators, and a live low-latency in-progress stroke overlay.
 */
@Composable
fun InkCanvasView(
    currentBrush: InkBrush,
    finishedStrokes: List<InkStroke>,
    onStrokeFinished: (InkStroke) -> Unit,
    modifier: Modifier = Modifier,
    onStrokeErased: ((InkStroke) -> Unit)? = null,
    eraserMode: Boolean = false,
    enabled: Boolean = true,
    textElements: List<CanvasTextElement> = emptyList(),
    selectedStrokeIndex: Int? = null,
    selectedTextIndex: Int? = null,
    selectionColor: Color = MaterialTheme.colorScheme.primary,
) {
    val canvasDescription =
        if (eraserMode) {
            "Drawing canvas, eraser active"
        } else {
            "Drawing canvas"
        }
    AndroidView(
        factory = { context ->
            val frameLayout = FrameLayout(context)
            val state = InkState()
            val finishedStrokesView = FinishedStrokesView(context)
            val inProgressView = InProgressStrokeView(context, finishedStrokesView, state)
            frameLayout.addView(finishedStrokesView)
            frameLayout.addView(inProgressView)
            frameLayout.tag = InkViewHolder(finishedStrokesView, state)
            frameLayout
        },
        update = { frameLayout ->
            val holder = frameLayout.tag as? InkViewHolder ?: return@AndroidView
            val finishedStrokesView = holder.finishedStrokesView
            val state = holder.state

            state.currentBrush = currentBrush
            state.enabled = enabled
            state.eraserMode = eraserMode
            state.onStrokeErased = onStrokeErased
            state.onStrokeFinished = onStrokeFinished

            finishedStrokesView.strokes = finishedStrokes
            finishedStrokesView.textElements = textElements
            finishedStrokesView.selectedStrokeIndex = selectedStrokeIndex
            finishedStrokesView.selectedTextIndex = selectedTextIndex
            finishedStrokesView.setSelectionColor(selectionColor.toArgb())
            finishedStrokesView.invalidate()
        },
        onRelease = { frameLayout ->
            val holder = frameLayout.tag as? InkViewHolder ?: return@AndroidView
            holder.state.onStrokeErased = null
            holder.state.onStrokeFinished = null
        },
        modifier =
            modifier
                .fillMaxSize()
                .semantics { contentDescription = canvasDescription },
    )
}
