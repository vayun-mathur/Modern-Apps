package com.vayunmathur.education.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.education.R
import com.vayunmathur.education.domain.Band
import com.vayunmathur.education.domain.Grades
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.Text

@Composable
private fun gradeLabel(grade: Int): String =
    when {
        grade <= 0 -> stringResource(R.string.grade_kindergarten)
        else -> stringResource(R.string.grade_number, grade)
    }

@Composable
internal fun GradeDropdown(
    current: Int,
    onSelect: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val fieldLabel = stringResource(R.string.grade)
    val selectedText = gradeLabel(current)
    Box(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = selectedText,
            onValueChange = {},
            readOnly = true,
            label = { Text(fieldLabel) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = {
                Box(Modifier.clearAndSetSemantics {}) {
                    IconArrowDropDown()
                }
            },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Grades.all.forEach { g ->
                SelectableDropdownMenuItem(
                    selected = g == current,
                    onClick = {
                        onSelect(g)
                        expanded = false
                    },
                    text = { Text(gradeLabel(g)) },
                    selectedLeadingIcon = { IconCheck() },
                )
            }
        }
        Box(
            Modifier
                .matchParentSize()
                .semantics { contentDescription = "$fieldLabel: $selectedText" }
                .clickable(role = Role.DropdownList) { expanded = true },
        )
    }
}

@Composable
internal fun BandOverrideDropdown(
    current: String?,
    onSelect: (Band?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val fieldLabel = stringResource(R.string.band_override)
    val currentLabel =
        current
            ?.let { runCatching { Band.valueOf(it) }.getOrNull() }
            ?.let { bandLabel(it) } ?: stringResource(R.string.automatic_by_grade)
    Box(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = currentLabel,
            onValueChange = {},
            readOnly = true,
            label = { Text(fieldLabel) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = {
                Box(Modifier.clearAndSetSemantics {}) {
                    IconArrowDropDown()
                }
            },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            SelectableDropdownMenuItem(
                selected = current == null,
                onClick = {
                    onSelect(null)
                    expanded = false
                },
                text = { Text(stringResource(R.string.automatic_by_grade)) },
                selectedLeadingIcon = { IconCheck() },
            )
            Band.entries.forEach { band ->
                SelectableDropdownMenuItem(
                    selected = current == band.name,
                    onClick = {
                        onSelect(band)
                        expanded = false
                    },
                    text = { Text(bandLabel(band)) },
                    selectedLeadingIcon = { IconCheck() },
                )
            }
        }
        Box(
            Modifier
                .matchParentSize()
                .semantics { contentDescription = "$fieldLabel: $currentLabel" }
                .clickable(role = Role.DropdownList) { expanded = true },
        )
    }
}

@Composable
internal fun DailyGoalRow(
    goal: Int,
    onChange: (Int) -> Unit,
) {
    val decreaseDesc = stringResource(R.string.decrease_daily_goal)
    val increaseDesc = stringResource(R.string.increase_daily_goal)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            pluralStringResource(R.plurals.daily_goal_activities, goal, goal),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(
            onClick = { onChange((goal - 1).coerceAtLeast(1)) },
            enabled = goal > 1,
            modifier = Modifier.semantics { contentDescription = decreaseDesc },
        ) { Text("-") }
        Text(goal.toString(), style = MaterialTheme.typography.titleMedium)
        OutlinedButton(
            onClick = { onChange(goal + 1) },
            modifier = Modifier.semantics { contentDescription = increaseDesc },
        ) { Text("+") }
    }
}

@Composable
internal fun ChangePinRow(
    onSetPin: (String) -> Unit,
    initialSaved: Boolean = false,
) {
    // Keep PIN in ephemeral memory only — never persist to SavedState.
    var pin by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(initialSaved) }
    val savePin = {
        if (pin.length >= 4) {
            onSetPin(pin)
            pin = ""
            saved = true
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = pin,
            onValueChange = {
                if (it.length <= 6 && it.all(Char::isDigit)) {
                    pin = it
                    saved = false
                }
            },
            label = { Text(stringResource(R.string.new_pin)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done,
                ),
            keyboardActions = KeyboardActions(onDone = { savePin() }),
            modifier = Modifier.weight(1f),
        )
        Button(
            onClick = savePin,
            enabled = pin.length >= 4,
            modifier = Modifier.padding(start = 8.dp),
        ) { Text(if (saved) stringResource(R.string.saved) else stringResource(R.string.save)) }
    }
}
