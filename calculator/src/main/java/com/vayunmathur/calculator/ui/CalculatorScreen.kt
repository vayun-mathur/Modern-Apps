package com.vayunmathur.calculator.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import com.vayunmathur.calculator.R
import com.vayunmathur.calculator.platform.CalculatorActions
import com.vayunmathur.calculator.platform.CalculatorUiState
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRuler
import com.vayunmathur.library.ui.VerticalDivider
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth

/** Maximum keypad width on expanded windows so keys stay ergonomic on large tablets/desktops. */
private val ExpandedKeypadMaxWidth = 560.dp

/** Portrait Simple Mode vertical split between the display and the 5-row stretched keypad. */
private const val SIMPLE_DISPLAY_WEIGHT = 0.39f
private const val SIMPLE_KEYPAD_WEIGHT = 0.61f

/**
 * The keypad screen, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 */
@Composable
fun CalculatorScreen(
    state: CalculatorUiState,
    actions: CalculatorActions,
    /**
     * Seeds for the screen's own UI-only state (whether the "2nd" modifier is latched,
     * whether the unit picker sheet is open). The app always takes the defaults;
     * previews set them so a given screen can be captured without driving the UI to get there.
     */
    initialSecond: Boolean = false,
    initialShowUnitPicker: Boolean = false,
) {
    var second by rememberSaveable { mutableStateOf(initialSecond) }
    var showUnitPicker by rememberSaveable { mutableStateOf(initialShowUnitPicker) }

    val advancedRows: List<List<Key>> = remember(state.angleMode) { buildCalculatorRows(state.angleMode) }
    val simpleRows: List<List<Key>> = remember { buildSimpleCalculatorRows() }
    val insertUnitLabel = stringResource(R.string.insert_unit)

    AppScaffold(
        title = {},
        alignment = AppBarAlignment.Center,
        actions = {
            IconButton(
                onClick = { showUnitPicker = true },
                modifier =
                    Modifier.clearAndSetSemantics {
                        role = Role.Button
                        contentDescription = insertUnitLabel
                    },
            ) { IconRuler() }
        },
    ) { padding ->
        // Three genuinely different windows, not two:
        //
        // - Compact height (landscape phone, <480dp tall): vertical space is the
        //   scarce axis. The portrait stack (display over an 8-row keypad) needs
        //   ~500dp+ of height and clips; the old side-by-side branch squeezed all
        //   8 rows into ~300dp of content height, so the nav inset (~24dp) plus
        //   the fixed 50dp keys overflowed and the bottom row rendered half-cut.
        //   Instead the keypad goes full-bleed edge to edge with weight-distributed
        //   keys (no fixed height, no outer 16dp padding), and the readout
        //   collapses to a single compact line above the keys. No scrolling, no
        //   clipping, no lost row.
        // - Expanded width (tablet/desktop): room for the sibling-tools split —
        //   display/history beside a width-capped keypad so keys stay ergonomic.
        // - Everything else (portrait phone): the classic stacked layout.
        val compactHeight = isCompactHeight()
        val expandedWidth = isExpandedWidth()
        when {
            compactHeight -> {
                Column(Modifier.fillMaxSize().padding(padding)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CalculatorModeToggle(
                            scientificExpanded = state.scientificExpanded,
                            onScientificExpandedChange = actions::setScientificExpanded,
                            compact = true,
                        )
                        LandscapeDisplay(state, Modifier.weight(1f))
                    }
                    if (state.scientificExpanded) {
                        LandscapeKeypad(
                            advancedRows,
                            actions,
                            second,
                            { second = !second },
                            Modifier.fillMaxWidth().weight(1f),
                            state.variables,
                        )
                    } else {
                        SimpleKeypadColumn(
                            rows = simpleRows,
                            actions = actions,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            compact = true,
                        )
                    }
                }
            }
            expandedWidth -> {
                BoxWithConstraints(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                    val keypadWidth = (maxWidth * 0.5f).coerceAtMost(ExpandedKeypadMaxWidth)
                    Row(Modifier.fillMaxSize()) {
                        DisplayColumn(state, actions, Modifier.weight(1f).fillMaxHeight())
                        VerticalDivider()
                        Column(Modifier.width(keypadWidth).fillMaxHeight()) {
                            CalculatorModeToggle(
                                scientificExpanded = state.scientificExpanded,
                                onScientificExpandedChange = actions::setScientificExpanded,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                            if (state.scientificExpanded) {
                                KeypadColumn(
                                    rows = advancedRows,
                                    actions = actions,
                                    second = second,
                                    onToggleSecond = { second = !second },
                                    modifier = Modifier.fillMaxWidth().weight(1f),
                                    variables = state.variables,
                                    scrollable = true,
                                )
                            } else {
                                SimpleKeypadColumn(
                                    rows = simpleRows,
                                    actions = actions,
                                    modifier = Modifier.fillMaxWidth().weight(1f),
                                )
                            }
                        }
                    }
                }
            }
            else -> {
                Column(Modifier.fillMaxSize().padding(padding)) {
                    DisplayColumn(
                        state = state,
                        actions = actions,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .weight(if (state.scientificExpanded) 1f else SIMPLE_DISPLAY_WEIGHT),
                    )
                    HorizontalDivider()
                    CalculatorModeToggle(
                        scientificExpanded = state.scientificExpanded,
                        onScientificExpandedChange = actions::setScientificExpanded,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    if (state.scientificExpanded) {
                        KeypadColumn(
                            advancedRows,
                            actions,
                            second,
                            { second = !second },
                            Modifier.fillMaxWidth(),
                            state.variables,
                        )
                    } else {
                        SimpleKeypadColumn(
                            rows = simpleRows,
                            actions = actions,
                            modifier = Modifier.fillMaxWidth().weight(SIMPLE_KEYPAD_WEIGHT),
                        )
                    }
                }
            }
        }
    }

    if (showUnitPicker) UnitPickerSheet(state, actions) { showUnitPicker = false }
}
