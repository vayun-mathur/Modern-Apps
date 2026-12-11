package com.vayunmathur.notes.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ink.InkCanvasView
import com.vayunmathur.library.ink.deserialize
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.notes.R
import com.vayunmathur.notes.data.NoteBlock

private const val TAG = "InkBlock"

@Composable
fun InkBlock(
    block: NoteBlock.Ink,
    onEdit: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val strokes = remember(block) {
        block.strokes.mapNotNull { stroke ->
            try {
                stroke.deserialize()
            } catch (e: IllegalArgumentException) {
                Log.status(TAG, "dropping malformed ink stroke in preview", e)
                null
            }
        }
    }
    val drawingLabel = stringResource(R.string.drawing)
    val editDrawingLabel = stringResource(R.string.edit_drawing)

    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(block.heightDp.coerceIn(60, 2000).dp)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClickLabel = editDrawingLabel) { onEdit() }
                .semantics { contentDescription = drawingLabel },
        ) {
            InkCanvasView(
                currentBrush = previewBrush,
                finishedStrokes = strokes,
                onStrokeFinished = {},
                enabled = false,
                modifier = Modifier.fillMaxSize(),
            )
        }
        BlockControls(onMoveUp = onMoveUp, onMoveDown = onMoveDown, onDelete = onDelete)
    }
}
