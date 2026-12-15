package com.vayunmathur.calculator.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.calculator.R
import com.vayunmathur.calculator.platform.GraphActions
import com.vayunmathur.calculator.platform.GraphFunction
import com.vayunmathur.calculator.platform.GraphUiState
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconKeyboardArrowDown
import com.vayunmathur.library.ui.IconKeyboardArrowUp
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.ToggleButton

/** Roughly four rows; past that the list scrolls rather than eating the canvas. */
private val EditorListMaxHeight = 240.dp

@Composable
internal fun FunctionEditors(
    state: GraphUiState,
    actions: GraphActions,
    fillListHeight: Boolean = false,
    initialExpanded: Boolean = true,
) {
    var expanded by rememberSaveable { mutableStateOf(initialExpanded) }
    val toggleListDescription =
        stringResource(
            if (expanded) R.string.graph_collapse_functions else R.string.graph_expand_functions,
        )
    Column(if (fillListHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AssistChip(
                onClick = {
                    actions.addFunction()
                    expanded = true
                },
                label = { Text(stringResource(R.string.add_function), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { IconAdd() },
            )
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = { expanded = !expanded },
                modifier =
                    Modifier.clearAndSetSemantics {
                        role = Role.Button
                        contentDescription = toggleListDescription
                    },
            ) {
                if (expanded) IconKeyboardArrowDown() else IconKeyboardArrowUp()
            }
        }
        if (expanded) {
            val listMod =
                if (fillListHeight) {
                    Modifier.fillMaxWidth().weight(1f)
                } else {
                    Modifier.fillMaxWidth().heightIn(max = EditorListMaxHeight)
                }
            LazyColumn(
                listMod,
                contentPadding = PaddingValues(start = 4.dp, end = 4.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(state.functions, key = { it.id }) { fn -> FunctionRow(actions, fn) }
            }
        }
    }
}

/** One curve on a single line: swatch, coordinate-system toggle, expression, delete. */
@Composable
private fun FunctionRow(
    actions: GraphActions,
    fn: GraphFunction,
) {
    val focusManager = LocalFocusManager.current
    val error = remember(fn.text) { fn.text.isNotBlank() && parseExpressionOrNull(fn.text) == null }
    val visibilityLabel = stringResource(R.string.toggle_curve_visibility)
    val visibilityState = stringResource(if (fn.enabled) R.string.graph_curve_shown else R.string.graph_curve_hidden)
    val modeDescription = stringResource(if (fn.polar) R.string.graph_polar_mode else R.string.graph_cartesian_mode)
    val removeLabel = stringResource(R.string.graph_remove_function)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(
                    role = Role.Checkbox,
                    onClickLabel = visibilityLabel,
                ) {
                    actions.toggleFunction(fn.id)
                }.semantics {
                    contentDescription = visibilityLabel
                    stateDescription = visibilityState
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(20.dp).clip(CircleShape).then(
                    if (fn.enabled) {
                        Modifier.background(fn.color)
                    } else {
                        Modifier.border(2.dp, fn.color, CircleShape)
                    },
                ),
            )
        }
        ToggleButton(
            checked = fn.polar,
            onCheckedChange = { actions.togglePolar(fn.id) },
            modifier = Modifier.padding(end = 6.dp).semantics { contentDescription = modeDescription },
        ) { Text(if (fn.polar) "r=" else "y=", maxLines = 1, softWrap = false) }
        OutlinedTextField(
            value = fn.text,
            onValueChange = { actions.updateFunction(fn.id, it) },
            modifier = Modifier.weight(1f),
            singleLine = true,
            isError = error,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            placeholder = { Text(if (fn.polar) "f(θ)" else "f(x)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
        IconButton(
            onClick = { actions.removeFunction(fn.id) },
            modifier =
                Modifier.clearAndSetSemantics {
                    role = Role.Button
                    contentDescription = removeLabel
                },
        ) { IconClose() }
    }
}
