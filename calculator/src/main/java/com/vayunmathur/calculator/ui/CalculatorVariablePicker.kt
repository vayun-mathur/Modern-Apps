package com.vayunmathur.calculator.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.calculator.R
import com.vayunmathur.calculator.domain.Expression
import com.vayunmathur.calculator.platform.CalculatorActions
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ButtonDefaults
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberHaptics

/**
 * The `var` key and its dropup: a menu anchored to the key (opening above it
 * when the keypad leaves no room below), following the app's
 * `Button` + `DropdownMenu` pattern from the unit converter. Each row shows
 * the variable's current value when one is assigned; selecting a row inserts
 * just the variable name (see [CalculatorActions.insertVariable]).
 */
@Composable
internal fun VariablePickerButton(
    key: Key,
    actions: CalculatorActions,
    variables: Map<String, String>,
    modifier: Modifier = Modifier,
    fillHeight: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    val haptics = rememberHaptics()
    val description = keyContentDescription(key, showSecond = false) ?: stringResource(R.string.key_desc_variables)
    Box(modifier.padding(2.dp)) {
        Button(
            onClick = {
                haptics.keyPress()
                expanded = true
            },
            modifier =
                (
                    if (fillHeight) {
                        Modifier.fillMaxWidth().fillMaxHeight()
                    } else {
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    }
                ).semantics { contentDescription = description },
            shape = MaterialTheme.shapes.largeIncreased,
            colors = ButtonDefaults.textButtonColors(),
            contentPadding = PaddingValues(0.dp),
        ) {
            Text(key.label, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Expression.assignableVariableNames.forEach { name ->
                val value = variables[name]
                DropdownMenuItem(
                    text = {
                        Text(
                            if (value != null) "$name = $value" else name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    onClick = {
                        actions.insertVariable(name)
                        expanded = false
                    },
                )
            }
        }
    }
}
