package com.vayunmathur.pdf.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.CheckboxDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.pdf.R
import com.vayunmathur.pdf.platform.SafeFormField
import com.vayunmathur.pdf.platform.SafePdfDocument
import com.vayunmathur.pdf.platform.setCheckbox
import com.vayunmathur.pdf.platform.setChoiceField
import com.vayunmathur.pdf.platform.setTextField
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Which native setter a field type commits through on dispose. */
internal enum class FormFieldCommit { TEXT, CHOICE, NONE }

/** Type 0 is a text field and type 2 a choice field (see SafeFormField). */
internal fun formFieldCommit(fieldType: Int): FormFieldCommit = when (fieldType) {
    0 -> FormFieldCommit.TEXT
    2 -> FormFieldCommit.CHOICE
    else -> FormFieldCommit.NONE
}

/** Interactive form fields positioned over the page. */
@Composable
internal fun FormFieldOverlay(
    fields: List<SafeFormField>,
    ch: Float,
    scale: Float,
    document: SafePdfDocument?,
    index: Int,
    scope: CoroutineScope,
    onEdited: () -> Unit,
) {
    val density = LocalDensity.current
    for (field in fields) {
        val xLo = minOf(field.x0, field.x1)
        val xHi = maxOf(field.x0, field.x1)
        val yLo = minOf(field.y0, field.y1)
        val yHi = maxOf(field.y0, field.y1)
        // A field rect can sit at/above the page top or off the left edge, making these
        // negative; use offset (which permits it) rather than padding (which throws).
        val leftDp = with(density) { (xLo * scale).toDp() }
        val topDp = with(density) { (ch - yHi * scale).toDp() }
        val wDp = with(density) { ((xHi - xLo) * scale).toDp() }.coerceAtLeast(0.dp)
        val hDp = with(density) { ((yHi - yLo) * scale).toDp() }.coerceAtLeast(0.dp)

        when (field.type) {
            0 -> { // text field
                var text by remember(field.id, field.value) { mutableStateOf(field.value) }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier
                        .offset(x = leftDp, y = topDp)
                        .size(wDp, hDp)
                        .background(Color(0x332196F3)),
                    singleLine = true,
                )
                DisposableEffect(field.id) {
                    onDispose {
                        if (text != field.value) {
                            scope.launch {
                                when (formFieldCommit(field.type)) {
                                    FormFieldCommit.TEXT -> document?.setTextField(index, field.id, text)
                                    FormFieldCommit.CHOICE -> document?.setChoiceField(index, field.id, text)
                                    FormFieldCommit.NONE -> Unit
                                }
                                onEdited()
                            }
                        }
                    }
                }
            }
            1 -> { // checkbox / button
                var checked by remember(field.id, field.checked) { mutableStateOf(field.checked) }
                Box(Modifier.offset(x = leftDp, y = topDp).size(wDp, hDp)) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = {
                            checked = it
                            scope.launch {
                                document?.setCheckbox(index, field.id, it)
                                onEdited()
                            }
                        },
                        // The page behind this is a fixed white sheet, so the
                        // control cannot follow the theme's on-surface roles.
                        colors = CheckboxDefaults.colors(
                            uncheckedColor = Color(0xFF49454F),
                            checkedColor = Color(0xFF1F6FC0),
                            checkmarkColor = Color.White,
                        ),
                    )
                }
            }
            2 -> { // choice / dropdown (editable combo): edit the value inline
                var text by remember(field.id, field.value) { mutableStateOf(field.value) }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier
                        .offset(x = leftDp, y = topDp)
                        .size(wDp, hDp)
                        .background(Color(0x3300B0FF)),
                    singleLine = true,
                )
                DisposableEffect(field.id) {
                    onDispose {
                        if (text != field.value) {
                            scope.launch {
                                when (formFieldCommit(field.type)) {
                                    FormFieldCommit.TEXT -> document?.setTextField(index, field.id, text)
                                    FormFieldCommit.CHOICE -> document?.setChoiceField(index, field.id, text)
                                    FormFieldCommit.NONE -> Unit
                                }
                                onEdited()
                            }
                        }
                    }
                }
            }
            3 -> { // signature / other: show a tappable placeholder
                Box(
                    Modifier
                        .offset(x = leftDp, y = topDp)
                        .size(wDp, hDp)
                        .background(Color(0x22000000)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.sign),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF49454F),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
