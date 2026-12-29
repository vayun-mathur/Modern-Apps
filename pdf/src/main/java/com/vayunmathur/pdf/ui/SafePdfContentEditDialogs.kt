package com.vayunmathur.pdf.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextField
import com.vayunmathur.pdf.R
import com.vayunmathur.pdf.platform.EditablePageObject
import com.vayunmathur.pdf.platform.SafePdfDocument
import kotlin.math.roundToInt

private const val MIN_FONT_SIZE = 6f
private const val MAX_FONT_SIZE = 72f
private const val MIN_LINE_WIDTH = 1f
private const val MAX_LINE_WIDTH = 20f

private val CONTENT_PALETTE =
    listOf(
        Color.Black to R.string.color_black,
        Color.Gray to R.string.color_gray,
        Color.Red to R.string.red,
        Color(0xFFFF9800) to R.string.color_orange,
        Color.Yellow to R.string.color_yellow,
        Color(0xFF4CAF50) to R.string.green,
        Color.Blue to R.string.blue,
        Color(0xFF9C27B0) to R.string.color_purple,
        Color.White to R.string.color_white,
    )

/** Host for direct content-edit dialogs driven by [SafePdfViewerState]. */
@Composable
internal fun SafePdfContentEditDialogs(
    state: SafePdfViewerState,
    document: SafePdfDocument?,
) {
    val context = LocalContext.current

    state.editingTextObject?.let { (page, obj) ->
        ContentEditTextDialog(
            obj = obj,
            onConfirm = { newText, size, argb ->
                commitContentTextEdit(state, document, context, page, obj.id, newText, size, argb)
            },
            onDismiss = { state.editingTextObject = null },
        )
    }

    state.recoloringPathObject?.let { (page, obj) ->
        ContentRecolorPathDialog(
            obj = obj,
            onConfirm = { fillArgb, strokeArgb, lineWidth ->
                commitContentPathRecolor(state, document, context, page, obj.id, fillArgb, strokeArgb, lineWidth)
            },
            onDismiss = { state.recoloringPathObject = null },
        )
    }
}

/** Dialog for editing a baked-in PDF text run (text, font size, and fill color). */
@Composable
internal fun ContentEditTextDialog(
    obj: EditablePageObject,
    onConfirm: (text: String, fontSize: Float, argb: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(obj) { mutableStateOf(obj.text) }
    var fontSize by remember(obj) {
        mutableFloatStateOf(obj.fontSize.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE))
    }
    var argb by remember(obj) {
        mutableIntStateOf(if (obj.fillArgb != 0) obj.fillArgb else Color.Black.toArgb())
    }
    val sizeLabel = stringResource(R.string.font_size, fontSize.roundToInt())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_baked_text)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 4,
                    placeholder = { Text(stringResource(R.string.content_text_hint)) },
                )
                Text(
                    text = sizeLabel,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Slider(
                    value = fontSize,
                    onValueChange = { fontSize = it },
                    valueRange = MIN_FONT_SIZE..MAX_FONT_SIZE,
                    modifier = Modifier.semantics { contentDescription = sizeLabel },
                )
                Text(
                    text = stringResource(R.string.color),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ColorSwatchRow(
                    selectedArgb = argb,
                    allowNone = false,
                    onSelect = { argb = it },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text, fontSize, argb) }) {
                Text(stringResource(R.string.apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/** Dialog for recoloring and adjusting stroke width on a baked-in vector path. */
@Composable
internal fun ContentRecolorPathDialog(
    obj: EditablePageObject,
    onConfirm: (fillArgb: Int, strokeArgb: Int, lineWidth: Float) -> Unit,
    onDismiss: () -> Unit,
) {
    var fillArgb by remember(obj) { mutableIntStateOf(obj.fillArgb) }
    var strokeArgb by remember(obj) { mutableIntStateOf(obj.strokeArgb) }
    var lineWidth by remember(obj) {
        mutableFloatStateOf(
            if (obj.lineWidth > 0f) obj.lineWidth.coerceIn(MIN_LINE_WIDTH, MAX_LINE_WIDTH) else 2f,
        )
    }
    val widthLabel = stringResource(R.string.line_width, lineWidth.roundToInt())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.recolor_shape)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.fill_color),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ColorSwatchRow(
                    selectedArgb = fillArgb,
                    allowNone = true,
                    onSelect = { fillArgb = it },
                )
                Text(
                    text = stringResource(R.string.stroke_color),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ColorSwatchRow(
                    selectedArgb = strokeArgb,
                    allowNone = true,
                    onSelect = { strokeArgb = it },
                )
                Text(
                    text = widthLabel,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Slider(
                    value = lineWidth,
                    onValueChange = { lineWidth = it },
                    valueRange = MIN_LINE_WIDTH..MAX_LINE_WIDTH,
                    modifier = Modifier.semantics { contentDescription = widthLabel },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(fillArgb, strokeArgb, lineWidth) },
                enabled = fillArgb != 0 || strokeArgb != 0,
            ) {
                Text(stringResource(R.string.apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorSwatchRow(
    selectedArgb: Int,
    allowNone: Boolean,
    onSelect: (Int) -> Unit,
) {
    FlowRow(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        if (allowNone) {
            val noneSelected = selectedArgb == 0
            val noneLabel = stringResource(R.string.none)
            Box(
                modifier =
                    Modifier
                        .size(48.dp)
                        .selectable(
                            selected = noneSelected,
                            role = Role.RadioButton,
                            onClick = { onSelect(0) },
                        ).semantics { contentDescription = noneLabel },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .border(
                            width = if (noneSelected) 2.dp else 1.dp,
                            color =
                                if (noneSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = "∅", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        for ((color, labelRes) in CONTENT_PALETTE) {
            val cArgb = color.toArgb()
            val isSelected = selectedArgb != 0 && (selectedArgb and 0x00FFFFFF) == (cArgb and 0x00FFFFFF)
            val colorName = stringResource(labelRes)
            Box(
                modifier =
                    Modifier
                        .size(48.dp)
                        .selectable(
                            selected = isSelected,
                            role = Role.RadioButton,
                            onClick = { onSelect(cArgb) },
                        ).semantics { contentDescription = colorName },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(color)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFCCCCCC)))
                    }
                }
            }
        }
    }
}
