package com.vayunmathur.notes.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconZoomIn
import com.vayunmathur.library.ui.IconZoomOut
import com.vayunmathur.notes.R
import com.vayunmathur.notes.data.NoteBlock
import java.io.File

@Composable
fun ImageBlock(
    block: NoteBlock.Image,
    file: File,
    onResize: (Float) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val safeFraction = (if (block.widthFraction.isFinite()) block.widthFraction else 1f).coerceIn(0.1f, 1f)
    val imageDescription = stringResource(R.string.note_image)
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        AsyncImage(
            model = file,
            contentDescription = imageDescription,
            modifier = Modifier
                .fillMaxWidth(safeFraction)
                .defaultMinSize(minHeight = 48.dp)
                .clip(RoundedCornerShape(8.dp))
                .semantics { contentDescription = imageDescription },
        )
        BlockControls(onMoveUp = onMoveUp, onMoveDown = onMoveDown, onDelete = onDelete) {
            // Step image width between quarter and full width.
            IconButton(
                onClick = { onResize((safeFraction - 0.25f).coerceAtLeast(0.25f)) },
                enabled = safeFraction > 0.25f,
            ) {
                IconZoomOut()
            }
            IconButton(
                onClick = { onResize((safeFraction + 0.25f).coerceAtMost(1f)) },
                enabled = safeFraction < 1f,
            ) {
                IconZoomIn()
            }
        }
    }
}

// A read-only ink preview needs some brush, but strokes carry their own; this is unused for drawing.
val previewBrush by lazy {
    Brush.createWithColorIntArgb(StockBrushes.pressurePen(), 0xFF000000.toInt(), 6f, 0.1f)
}
