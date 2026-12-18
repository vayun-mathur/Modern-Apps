package com.vayunmathur.pdf.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.pdf.platform.SafeFormField
import com.vayunmathur.pdf.platform.SafeFormFieldMeta
import com.vayunmathur.pdf.platform.SafePdfDocument
import com.vayunmathur.pdf.platform.setChoiceField
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun ChoiceFormField(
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
    var expanded by remember(field.id) { mutableStateOf(false) }

    fun commitChoice(value: String, notifyUi: Boolean) {
        if (meta.isReadOnly) return
        val changed = value != lastCommitted
        if (!changed && !notifyUi) return
        lastCommitted = value
        scope.launch {
            if (changed) {
                document?.setChoiceField(index, field.id, value)
            }
            if (notifyUi) onEdited()
        }
    }

    if (meta.options.isNotEmpty() && !(meta.isCombo && meta.isEdit)) {
        Box(
            Modifier
                .offset(x = leftDp, y = topDp)
                .size(wDp, hDp)
                .background(if (meta.isReadOnly) Color(0x18000000) else Color(0x3300B0FF))
                .then(
                    if (!meta.isReadOnly) {
                        Modifier.clickable(role = Role.DropdownList) { expanded = true }
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF1C1B1F),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                for (option in meta.options) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = option,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        onClick = {
                            expanded = false
                            text = option
                            commitChoice(option, notifyUi = true)
                        },
                    )
                }
            }
        }
    } else {
        // Editable combo box or choice field with no /Opt list.
        var hadFocus by remember(field.id) { mutableStateOf(false) }
        Box(Modifier.offset(x = leftDp, y = topDp).size(wDp, hDp)) {
            BasicTextField(
                value = text,
                onValueChange = { incoming ->
                    if (meta.isReadOnly) return@BasicTextField
                    text = incoming
                    commitChoice(incoming, notifyUi = false)
                },
                readOnly = meta.isReadOnly,
                enabled = !meta.isReadOnly,
                singleLine = true,
                modifier = Modifier
                    .fillMaxSize()
                    .onFocusChanged { focusState ->
                        if (focusState.isFocused) {
                            hadFocus = true
                            if (meta.options.isNotEmpty() && !meta.isReadOnly) {
                                expanded = true
                            }
                        } else if (hadFocus) {
                            hadFocus = false
                            if (text != field.value || text != lastCommitted) {
                                commitChoice(text, notifyUi = true)
                            }
                        }
                    }
                    .background(if (meta.isReadOnly) Color(0x18000000) else Color(0x3300B0FF)),
            )
            if (meta.options.isNotEmpty()) {
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                ) {
                    for (option in meta.options) {
                        DropdownMenuItem(
                            text = { Text(option, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            onClick = {
                                expanded = false
                                text = option
                                commitChoice(option, notifyUi = true)
                            },
                        )
                    }
                }
            }
        }
        DisposableEffect(field.id) {
            onDispose {
                if (!meta.isReadOnly && text != lastCommitted) {
                    commitChoice(text, notifyUi = true)
                }
            }
        }
    }
}
