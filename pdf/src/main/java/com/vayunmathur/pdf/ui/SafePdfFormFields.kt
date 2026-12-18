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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.CheckboxDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.RadioButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.pdf.R
import com.vayunmathur.pdf.platform.SafeFormField
import com.vayunmathur.pdf.platform.SafeFormFieldMeta
import com.vayunmathur.pdf.platform.SafePdfDocument
import com.vayunmathur.pdf.platform.SafePdfListings
import com.vayunmathur.pdf.platform.setCheckbox
import com.vayunmathur.pdf.platform.setChoiceField
import com.vayunmathur.pdf.platform.setTextField
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Which native setter a field type commits through. */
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
        val leftDp = with(density) { (xLo * scale).toDp() }
        val topDp = with(density) { (ch - yHi * scale).toDp() }
        val wDp = with(density) { ((xHi - xLo) * scale).toDp() }.coerceAtLeast(0.dp)
        val hDp = with(density) { ((yHi - yLo) * scale).toDp() }.coerceAtLeast(0.dp)
        val meta = SafePdfListings.formFieldMeta(field.id)

        when (field.type) {
            0 -> TextFormField(
                field = field,
                meta = meta,
                leftDp = leftDp,
                topDp = topDp,
                wDp = wDp,
                hDp = hDp,
                document = document,
                index = index,
                scope = scope,
                onEdited = onEdited,
            )
            1 -> {
                if (meta.isPushbutton) {
                    PushbuttonFormField(field, leftDp, topDp, wDp, hDp)
                } else {
                    CheckboxFormField(field, meta, leftDp, topDp, wDp, hDp, document, index, scope, onEdited)
                }
            }
            2 -> ChoiceFormField(
                field = field,
                meta = meta,
                leftDp = leftDp,
                topDp = topDp,
                wDp = wDp,
                hDp = hDp,
                document = document,
                index = index,
                scope = scope,
                onEdited = onEdited,
            )
            3, 4 -> SignatureFormField(leftDp, topDp, wDp, hDp)
            5 -> RadioFormField(field, meta, leftDp, topDp, wDp, hDp, document, index, scope, onEdited)
            6 -> PushbuttonFormField(field, leftDp, topDp, wDp, hDp)
        }
    }
}

@Composable
private fun TextFormField(
    field: SafeFormField,
    meta: SafeFormFieldMeta,
    leftDp: Dp,
    topDp: Dp,
    wDp: Dp,
    hDp: Dp,
    document: SafePdfDocument?,
    index: Int,
    scope: CoroutineScope,
    onEdited: () -> Unit,
) {
    var text by remember(field.id, field.value) { mutableStateOf(field.value) }
    var lastCommitted by remember(field.id, field.value) { mutableStateOf(field.value) }
    var hadFocus by remember(field.id) { mutableStateOf(false) }

    fun persist(value: String, notifyUi: Boolean) {
        if (meta.isReadOnly) return
        val changed = value != lastCommitted
        if (!changed && !notifyUi) return
        lastCommitted = value
        scope.launch {
            if (changed) {
                when (formFieldCommit(field.type)) {
                    FormFieldCommit.TEXT -> document?.setTextField(index, field.id, value)
                    FormFieldCommit.CHOICE -> document?.setChoiceField(index, field.id, value)
                    FormFieldCommit.NONE -> Unit
                }
            }
            if (notifyUi) onEdited()
        }
    }

    BasicTextField(
        value = text,
        onValueChange = { incoming ->
            if (meta.isReadOnly) return@BasicTextField
            val clamped = if (meta.maxLen > 0 && incoming.length > meta.maxLen) {
                incoming.take(meta.maxLen)
            } else {
                incoming
            }
            text = clamped
            // Persist immediately to native so Save never loses edits while focused.
            persist(clamped, notifyUi = false)
        },
        readOnly = meta.isReadOnly,
        enabled = !meta.isReadOnly,
        singleLine = !meta.isMultiline,
        visualTransformation = if (meta.isPassword) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        modifier = Modifier
            .offset(x = leftDp, y = topDp)
            .size(wDp, hDp)
            .onFocusChanged { focusState ->
                if (focusState.isFocused) {
                    hadFocus = true
                } else if (hadFocus) {
                    hadFocus = false
                    if (text != field.value || text != lastCommitted) {
                        persist(text, notifyUi = true)
                    }
                }
            }
            .background(if (meta.isReadOnly) Color(0x18000000) else Color(0x332196F3)),
    )
    DisposableEffect(field.id) {
        onDispose {
            if (!meta.isReadOnly && text != lastCommitted) {
                persist(text, notifyUi = true)
            }
        }
    }
}

@Composable
private fun CheckboxFormField(
    field: SafeFormField,
    meta: SafeFormFieldMeta,
    leftDp: Dp,
    topDp: Dp,
    wDp: Dp,
    hDp: Dp,
    document: SafePdfDocument?,
    index: Int,
    scope: CoroutineScope,
    onEdited: () -> Unit,
) {
    var checked by remember(field.id, field.checked) { mutableStateOf(field.checked) }
    Box(Modifier.offset(x = leftDp, y = topDp).size(wDp, hDp)) {
        Checkbox(
            checked = checked,
            enabled = !meta.isReadOnly,
            onCheckedChange = { next ->
                if (meta.isReadOnly) return@Checkbox
                checked = next
                scope.launch {
                    document?.setCheckbox(index, field.id, next)
                    onEdited()
                }
            },
            colors = CheckboxDefaults.colors(
                uncheckedColor = Color(0xFF49454F),
                checkedColor = Color(0xFF1F6FC0),
                checkmarkColor = Color.White,
            ),
        )
    }
}

@Composable
private fun RadioFormField(
    field: SafeFormField,
    meta: SafeFormFieldMeta,
    leftDp: Dp,
    topDp: Dp,
    wDp: Dp,
    hDp: Dp,
    document: SafePdfDocument?,
    index: Int,
    scope: CoroutineScope,
    onEdited: () -> Unit,
) {
    var selected by remember(field.id, field.checked) { mutableStateOf(field.checked) }
    Box(Modifier.offset(x = leftDp, y = topDp).size(wDp, hDp), contentAlignment = Alignment.Center) {
        RadioButton(
            selected = selected,
            enabled = !meta.isReadOnly,
            onClick = {
                if (meta.isReadOnly) return@RadioButton
                selected = true
                scope.launch {
                    document?.setCheckbox(index, field.id, true)
                    onEdited()
                }
            },
        )
    }
}

@Composable
private fun PushbuttonFormField(
    field: SafeFormField,
    leftDp: Dp,
    topDp: Dp,
    wDp: Dp,
    hDp: Dp,
) {
    // Pushbuttons (Reset/Submit/Print) are non-persistent action buttons;
    // render a subtle non-checkbox indicator rather than an interactive Checkbox.
    Box(
        Modifier
            .offset(x = leftDp, y = topDp)
            .size(wDp, hDp)
            .background(Color(0x14000000)),
        contentAlignment = Alignment.Center,
    ) {
        if (field.value.isNotEmpty()) {
            Text(
                field.value,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF49454F),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SignatureFormField(
    leftDp: Dp,
    topDp: Dp,
    wDp: Dp,
    hDp: Dp,
) {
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
