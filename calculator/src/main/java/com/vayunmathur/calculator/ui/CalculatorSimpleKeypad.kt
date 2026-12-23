package com.vayunmathur.calculator.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.calculator.R
import com.vayunmathur.calculator.platform.CalculatorActions
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ButtonDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberHaptics

private fun ins(text: String): (CalculatorActions) -> Unit = { it.append(text) }

/**
 * Builds the 5-row × 4-column Simple Mode keypad:
 * utility row (`AC`, `%`, `⌫`, `÷`), digits `7–9`/`4–6`/`1–3` with basic operators (`×`, `−`, `+`),
 * and bottom row (`0`, `.`, and a double-wide `=` that evaluates).
 * Scientific functions, `ans`, and `nCr` stay in Advanced Mode.
 */
internal fun buildSimpleCalculatorRows(): List<List<Key>> =
    listOf(
        listOf(
            Key("AC", KeyEmphasis.Operator, contentDescriptionRes = R.string.key_desc_clear) { it.clear() },
            Key("%", KeyEmphasis.Operator, contentDescriptionRes = R.string.key_desc_modulo, onPress = ins("%")),
            Key("⌫", KeyEmphasis.Operator, contentDescriptionRes = R.string.key_desc_backspace) { it.backspace() },
            Key("÷", KeyEmphasis.Primary, contentDescriptionRes = R.string.key_desc_divide, onPress = ins("/")),
        ),
        listOf(
            Key("7", onPress = ins("7")),
            Key("8", onPress = ins("8")),
            Key("9", onPress = ins("9")),
            Key("×", KeyEmphasis.Primary, contentDescriptionRes = R.string.key_desc_multiply, onPress = ins("*")),
        ),
        listOf(
            Key("4", onPress = ins("4")),
            Key("5", onPress = ins("5")),
            Key("6", onPress = ins("6")),
            Key("−", KeyEmphasis.Primary, contentDescriptionRes = R.string.key_desc_minus, onPress = ins("-")),
        ),
        listOf(
            Key("1", onPress = ins("1")),
            Key("2", onPress = ins("2")),
            Key("3", onPress = ins("3")),
            Key("+", KeyEmphasis.Primary, contentDescriptionRes = R.string.key_desc_plus, onPress = ins("+")),
        ),
        listOf(
            Key("0", onPress = ins("0")),
            Key(".", contentDescriptionRes = R.string.key_desc_decimal, onPress = ins(".")),
            Key(
                "=",
                KeyEmphasis.Primary,
                weight = 2f,
                contentDescriptionRes = R.string.key_desc_equals,
            ) { it.evaluate() },
        ),
    )

/**
 * Pill-shaped mode toggle switching between Simple Mode (`scientificExpanded = false`)
 * and Advanced/Scientific Mode (`scientificExpanded = true`).
 */
@Composable
internal fun CalculatorModeToggle(
    scientificExpanded: Boolean,
    onScientificExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val haptics = rememberHaptics()
    val simpleLabel = stringResource(R.string.mode_simple)
    val advancedLabel = stringResource(R.string.mode_advanced)
    Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(
                modifier = Modifier.padding(3.dp).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ModeToggleOption(
                    label = simpleLabel,
                    selected = !scientificExpanded,
                    compact = compact,
                    onClick = {
                        if (scientificExpanded) {
                            haptics.keyPress()
                            onScientificExpandedChange(false)
                        }
                    },
                )
                ModeToggleOption(
                    label = advancedLabel,
                    selected = scientificExpanded,
                    compact = compact,
                    onClick = {
                        if (!scientificExpanded) {
                            haptics.keyPress()
                            onScientificExpandedChange(true)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun ModeToggleOption(
    label: String,
    selected: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val containerColor =
        if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    val contentColor =
        if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    Box(
        modifier =
            Modifier
                .clip(CircleShape)
                .background(containerColor)
                .selectable(
                    selected = selected,
                    role = Role.Tab,
                    onClick = onClick,
                ).padding(
                    horizontal = if (compact) 12.dp else 16.dp,
                    vertical = if (compact) 5.dp else 6.dp,
                ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = contentColor,
            fontSize = if (compact) 13.sp else 14.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The Simple Mode keypad: 5 rows stretched evenly (`weight(1f)`) across the available height
 * so keys are large, balanced, and easy to tap on phones, tablets, and landscape windows.
 */
@Composable
internal fun SimpleKeypadColumn(
    rows: List<List<Key>>,
    actions: CalculatorActions,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val horizontalPadding = if (compact) 4.dp else 8.dp
    val verticalPadding = if (compact) 2.dp else 6.dp
    val keyPadding = if (compact) 2.dp else 4.dp
    Column(
        modifier = modifier.padding(horizontal = horizontalPadding, vertical = verticalPadding),
    ) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth().weight(1f)) {
                row.forEach { key ->
                    SimpleKeyButton(
                        key = key,
                        actions = actions,
                        keyPadding = keyPadding,
                        compact = compact,
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.SimpleKeyButton(
    key: Key,
    actions: CalculatorActions,
    keyPadding: Dp,
    compact: Boolean,
) {
    val description = keyContentDescription(key, showSecond = false)
    val haptics = rememberHaptics()
    val colors =
        when (key.emphasis) {
            KeyEmphasis.Primary -> ButtonDefaults.buttonColors()
            KeyEmphasis.Operator ->
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            else -> ButtonDefaults.filledTonalButtonColors()
        }
    val fontSize =
        when {
            compact && key.label.length >= 2 -> 16.sp
            compact -> 20.sp
            key.label.length >= 2 -> 24.sp
            else -> 28.sp
        }
    Button(
        onClick = {
            haptics.keyPress()
            key.onPress(actions)
        },
        modifier =
            Modifier
                .weight(key.weight)
                .fillMaxHeight()
                .padding(keyPadding)
                .semantics {
                    if (description != null) contentDescription = description
                },
        shape = if (compact) MaterialTheme.shapes.largeIncreased else MaterialTheme.shapes.extraLarge,
        colors = colors,
        contentPadding = PaddingValues(0.dp),
    ) {
        Text(
            text = key.label,
            fontSize = fontSize,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
