package com.vayunmathur.calculator.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.calculator.R
import com.vayunmathur.calculator.domain.AngleMode
import com.vayunmathur.calculator.platform.CalculatorActions
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ButtonDefaults
import com.vayunmathur.library.ui.IconReturn
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberHaptics

internal enum class KeyEmphasis { Digit, Operator, Primary, Function, Toggle }

/**
 * A keypad key. [second]/[secondPress] give an alternate label+action shown when the
 * "2nd" modifier is active (e.g. sin → sin⁻¹). [weight] lets a key span extra columns.
 *
 * [onPress] is last so the common single-action key reads as a trailing lambda:
 * `Key("7") { it.append("7") }`.
 */
internal class Key(
    val label: String,
    val emphasis: KeyEmphasis = KeyEmphasis.Digit,
    val weight: Float = 1f,
    val second: String? = null,
    val secondPress: ((CalculatorActions) -> Unit)? = null,
    /** True only for the `var` key: it opens the variable dropup instead of pressing. */
    val isVariablePicker: Boolean = false,
    /** True only for the Enter key: it renders the filled return icon, not a text label. */
    val isEnterKey: Boolean = false,
    /** Spoken accessibility label for [label] (math symbols/abbreviations); null uses [label]. */
    @param:StringRes val contentDescriptionRes: Int? = null,
    /** Spoken accessibility label for [second]; null falls back to [contentDescriptionRes] or [second]. */
    @param:StringRes val secondContentDescriptionRes: Int? = null,
    val onPress: (CalculatorActions) -> Unit,
)

@Composable
internal fun keyContentDescription(
    key: Key,
    showSecond: Boolean,
): String? {
    val res =
        if (showSecond) {
            key.secondContentDescriptionRes ?: key.contentDescriptionRes
        } else {
            key.contentDescriptionRes
        }
    return res?.let { stringResource(it) }
}

@Composable
internal fun RowScope.KeyButton(
    key: Key,
    actions: CalculatorActions,
    second: Boolean,
    onToggleSecond: () -> Unit,
    variables: Map<String, String> = emptyMap(),
) {
    if (key.isVariablePicker) {
        VariablePickerButton(key, actions, variables, Modifier.weight(key.weight))
        return
    }
    val showSecond = second && key.second != null
    val label = if (showSecond) key.second else key.label
    val secondActive = key.emphasis == KeyEmphasis.Toggle && second
    val description = keyContentDescription(key, showSecond)
    val toggleState =
        if (key.emphasis == KeyEmphasis.Toggle) {
            stringResource(if (second) R.string.key_state_active else R.string.key_state_inactive)
        } else {
            null
        }
    // A light key tick on every press. Scoped to KeyButton so only the keypad keys tick —
    // the toolbar, dialogs and unit chips stay silent.
    val haptics = rememberHaptics()
    val colors =
        when (key.emphasis) {
            KeyEmphasis.Digit -> ButtonDefaults.filledTonalButtonColors()
            KeyEmphasis.Operator ->
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            KeyEmphasis.Primary -> ButtonDefaults.buttonColors()
            KeyEmphasis.Function -> ButtonDefaults.textButtonColors()
            KeyEmphasis.Toggle -> if (secondActive) ButtonDefaults.buttonColors() else ButtonDefaults.textButtonColors()
        }
    Button(
        onClick = {
            haptics.keyPress()
            when {
                key.emphasis == KeyEmphasis.Toggle -> onToggleSecond()
                showSecond -> key.secondPress?.invoke(actions)
                else -> key.onPress(actions)
            }
        },
        modifier =
            Modifier
                .weight(key.weight)
                .padding(2.dp)
                .heightIn(min = 48.dp)
                .semantics {
                    if (description != null) contentDescription = description
                    if (toggleState != null) stateDescription = toggleState
                },
        shape = MaterialTheme.shapes.largeIncreased,
        colors = colors,
        contentPadding = PaddingValues(0.dp),
    ) {
        if (key.isEnterKey) {
            IconReturn()
        } else {
            Text(
                text = label,
                fontSize = if (label.length >= 4) 13.sp else 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun ins(text: String): (CalculatorActions) -> Unit = { it.append(text) }

private fun fnKey(
    label: String,
    @StringRes desc: Int,
    second: String? = null,
    @StringRes secondDesc: Int? = null,
    secondPress: ((CalculatorActions) -> Unit)? = null,
    onPress: (CalculatorActions) -> Unit,
) = Key(
    label = label,
    emphasis = KeyEmphasis.Function,
    second = second,
    secondPress = secondPress,
    contentDescriptionRes = desc,
    secondContentDescriptionRes = secondDesc,
    onPress = onPress,
)

/** Builds the 8-row keypad for the given angle mode. */
internal fun buildCalculatorRows(angleMode: AngleMode): List<List<Key>> {
    val isDeg = angleMode == AngleMode.DEGREES
    val angleDesc = if (isDeg) R.string.key_desc_angle_degrees else R.string.key_desc_angle_radians
    // Variable names come only from the `var` dropup; 2nd shifts function/
    // operator keys only, digit keys always stay digits. The literal `=`
    // builds an assignment; the Enter key (bottom-right) submits it.
    return listOf(
        listOf(
            Key("2nd", KeyEmphasis.Toggle, contentDescriptionRes = R.string.key_desc_second) {},
            fnKey("π", R.string.key_desc_pi, "φ", R.string.key_desc_phi, ins("phi"), ins("π")),
            fnKey("e", R.string.key_desc_euler, "τ", R.string.key_desc_tau, ins("tau"), ins("e")),
            fnKey("!", R.string.key_desc_factorial, onPress = ins("!")),
            Key("AC", KeyEmphasis.Operator, contentDescriptionRes = R.string.key_desc_clear) { it.clear() },
        ),
        listOf(
            fnKey("sin", R.string.key_desc_sin, "sin⁻¹", R.string.key_desc_asin, ins("asin("), ins("sin(")),
            fnKey("cos", R.string.key_desc_cos, "cos⁻¹", R.string.key_desc_acos, ins("acos("), ins("cos(")),
            fnKey("tan", R.string.key_desc_tan, "tan⁻¹", R.string.key_desc_atan, ins("atan("), ins("tan(")),
            fnKey("ln", R.string.key_desc_ln, "eˣ", R.string.key_desc_exp, ins("e^("), ins("ln(")),
            fnKey("log", R.string.key_desc_log, "10ˣ", R.string.key_desc_ten_pow, ins("10^("), ins("log(")),
        ),
        listOf(
            fnKey("^", R.string.key_desc_power, "x²", R.string.key_desc_square, ins("^2"), ins("^")),
            fnKey("√", R.string.key_desc_sqrt, "∛", R.string.key_desc_cbrt, ins("cbrt("), ins("√(")),
            fnKey("(", R.string.key_desc_open_paren, onPress = ins("(")),
            fnKey(")", R.string.key_desc_close_paren, onPress = ins(")")),
            fnKey(",", R.string.key_desc_comma, "EE", R.string.key_desc_ee, ins("E"), ins(",")),
        ),
        listOf(
            Key(
                "var",
                KeyEmphasis.Function,
                weight = 3f,
                isVariablePicker = true,
                contentDescriptionRes = R.string.key_desc_variables,
            ) {},
            fnKey("=", R.string.key_desc_assign_equals, onPress = ins("=")),
            fnKey(if (isDeg) "DEG" else "RAD", angleDesc) { it.toggleAngleMode() },
        ),
        listOf(
            Key("7", onPress = ins("7")),
            Key("8", onPress = ins("8")),
            Key("9", onPress = ins("9")),
            Key("÷", KeyEmphasis.Operator, contentDescriptionRes = R.string.key_desc_divide, onPress = ins("/")),
            Key("⌫", KeyEmphasis.Operator, contentDescriptionRes = R.string.key_desc_backspace) { it.backspace() },
        ),
        listOf(
            Key("4", onPress = ins("4")),
            Key("5", onPress = ins("5")),
            Key("6", onPress = ins("6")),
            Key("×", KeyEmphasis.Operator, contentDescriptionRes = R.string.key_desc_multiply, onPress = ins("*")),
            Key("%", KeyEmphasis.Operator, contentDescriptionRes = R.string.key_desc_modulo, onPress = ins("%")),
        ),
        listOf(
            Key("1", onPress = ins("1")),
            Key("2", onPress = ins("2")),
            Key("3", onPress = ins("3")),
            Key("−", KeyEmphasis.Operator, contentDescriptionRes = R.string.key_desc_minus, onPress = ins("-")),
            fnKey("nCr", R.string.key_desc_ncr, "nPr", R.string.key_desc_npr, ins("nPr("), ins("nCr(")),
        ),
        listOf(
            fnKey("ans", R.string.key_desc_ans, onPress = ins("ans")),
            Key("0", onPress = ins("0")),
            Key(".", contentDescriptionRes = R.string.key_desc_decimal, onPress = ins(".")),
            Key("+", KeyEmphasis.Operator, contentDescriptionRes = R.string.key_desc_plus, onPress = ins("+")),
            Key("", KeyEmphasis.Primary, isEnterKey = true) { it.evaluate() },
        ),
    )
}

/** The keypad column: shared by the compact (stacked) and expanded (side-by-side) layouts. */
@Composable
internal fun KeypadColumn(
    rows: List<List<Key>>,
    actions: CalculatorActions,
    second: Boolean,
    onToggleSecond: () -> Unit,
    modifier: Modifier = Modifier,
    variables: Map<String, String> = emptyMap(),
    scrollable: Boolean = false,
) {
    val columnModifier =
        if (scrollable) {
            modifier.verticalScroll(rememberScrollState()).padding(4.dp)
        } else {
            modifier.padding(4.dp)
        }
    Column(columnModifier, verticalArrangement = Arrangement.Center) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { key -> KeyButton(key, actions, second, { onToggleSecond() }, variables) }
            }
        }
    }
}
