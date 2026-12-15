package com.vayunmathur.pdf.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.pdf.R

/** Style picker: color palette + custom RGB, opacity, and line-width sliders.
 * Affects newly drawn annotations. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StyleDialog(
    color: Color,
    onColor: (Color) -> Unit,
    opacity: Float,
    onOpacity: (Float) -> Unit,
    strokeWidth: Float,
    onWidth: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette =
        listOf(
            Color.Red to R.string.red,
            Color(0xFFFF9800) to R.string.color_orange,
            Color.Yellow to R.string.color_yellow,
            Color(0xFF4CAF50) to R.string.green,
            Color.Cyan to R.string.color_cyan,
            Color.Blue to R.string.blue,
            Color(0xFF3F51B5) to R.string.color_indigo,
            Color(0xFF9C27B0) to R.string.color_purple,
            Color.Magenta to R.string.color_magenta,
            Color.Black to R.string.color_black,
            Color.Gray to R.string.color_gray,
            Color.White to R.string.color_white,
        )
    var r by remember(color) { mutableFloatStateOf(color.red) }
    var g by remember(color) { mutableFloatStateOf(color.green) }
    var b by remember(color) { mutableFloatStateOf(color.blue) }

    val redLabel = stringResource(R.string.red)
    val greenLabel = stringResource(R.string.green)
    val blueLabel = stringResource(R.string.blue)
    val opacityLabel = stringResource(R.string.opacity, (opacity * 100).toInt())
    val widthLabel = stringResource(R.string.line_width, strokeWidth.toInt())

    com.vayunmathur.library.ui.AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.done)) } },
        title = { Text(stringResource(R.string.style)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.color),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    for ((c, labelRes) in palette) {
                        val isSelected = c.copy(alpha = 1f) == color.copy(alpha = 1f)
                        val colorName = stringResource(labelRes)
                        Box(
                            modifier =
                                Modifier
                                    .size(48.dp)
                                    .selectable(
                                        selected = isSelected,
                                        role = Role.RadioButton,
                                        onClick = {
                                            r = c.red
                                            g = c.green
                                            b = c.blue
                                            onColor(Color(r, g, b))
                                        },
                                    ).semantics { contentDescription = colorName },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(c)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isSelected) {
                                    Box(Modifier.size(12.dp).clip(CircleShape).background(Color(0xFFCCCCCC)))
                                }
                            }
                        }
                    }
                }
                Text(
                    text = redLabel,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Slider(
                    value = r,
                    onValueChange = {
                        r = it
                        onColor(Color(r, g, b))
                    },
                    modifier = Modifier.semantics { contentDescription = redLabel },
                )
                Text(
                    text = greenLabel,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Slider(
                    value = g,
                    onValueChange = {
                        g = it
                        onColor(Color(r, g, b))
                    },
                    modifier = Modifier.semantics { contentDescription = greenLabel },
                )
                Text(
                    text = blueLabel,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Slider(
                    value = b,
                    onValueChange = {
                        b = it
                        onColor(Color(r, g, b))
                    },
                    modifier = Modifier.semantics { contentDescription = blueLabel },
                )
                Text(
                    text = opacityLabel,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Slider(
                    value = opacity,
                    onValueChange = onOpacity,
                    valueRange = 0.1f..1f,
                    modifier = Modifier.semantics { contentDescription = opacityLabel },
                )
                Text(
                    text = widthLabel,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Slider(
                    value = strokeWidth,
                    onValueChange = onWidth,
                    valueRange = 1f..20f,
                    modifier = Modifier.semantics { contentDescription = widthLabel },
                )
            }
        },
    )
}
