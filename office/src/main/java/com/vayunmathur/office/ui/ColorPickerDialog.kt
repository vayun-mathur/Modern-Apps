package com.vayunmathur.office.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

private data class ColorSwatch(val value: Long?, val label: String)

private val ColorSwatches = listOf(
    ColorSwatch(null, "Default / None"),
    ColorSwatch(0xFF000000L, "Black"),
    ColorSwatch(0xFFFFFFFFL, "White"),
    ColorSwatch(0xFFFF0000L, "Red"),
    ColorSwatch(0xFF00FF00L, "Lime"),
    ColorSwatch(0xFF0000FFL, "Blue"),
    ColorSwatch(0xFFFFFF00L, "Yellow"),
    ColorSwatch(0xFFFF00FFL, "Magenta"),
    ColorSwatch(0xFF00FFFFL, "Cyan"),
    ColorSwatch(0xFF800000L, "Maroon"),
    ColorSwatch(0xFF008000L, "Green"),
    ColorSwatch(0xFF000080L, "Navy"),
    ColorSwatch(0xFF808000L, "Olive"),
    ColorSwatch(0xFF800080L, "Purple"),
    ColorSwatch(0xFF008080L, "Teal"),
    ColorSwatch(0xFF808080L, "Gray"),
    ColorSwatch(0xFFC0C0C0L, "Silver"),
    ColorSwatch(0xFFFF6600L, "Orange"),
    ColorSwatch(0xFF6633CCL, "Violet"),
    ColorSwatch(0xFF336699L, "Steel blue"),
    ColorSwatch(0xFF993366L, "Plum"),
    ColorSwatch(0xFF333300L, "Dark olive"),
    ColorSwatch(0xFF003300L, "Dark green"),
    ColorSwatch(0xFF003366L, "Dark blue"),
    ColorSwatch(0xFF660066L, "Dark purple"),
    ColorSwatch(0xFF333333L, "Charcoal"),
)

@Composable
fun ColorPickerDialog(title: String, onColorSelected: (Long?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (row in ColorSwatches.chunked(5)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        for (swatch in row) {
                            val bgColor = swatch.value?.let { Color(it.toInt()) } ?: Color.Transparent
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .semantics(mergeDescendants = true) { contentDescription = swatch.label }
                                    .clickable(role = Role.Button, onClickLabel = swatch.label) {
                                        onColorSelected(swatch.value)
                                        onDismiss()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .background(bgColor, CircleShape)
                                        .border(1.dp, Color.Gray, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (swatch.value == null) {
                                        Text("∅", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) } },
    )
}
