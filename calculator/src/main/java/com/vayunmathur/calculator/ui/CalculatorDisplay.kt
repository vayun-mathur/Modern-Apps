package com.vayunmathur.calculator.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.calculator.R
import com.vayunmathur.calculator.domain.renderInputForDisplay
import com.vayunmathur.calculator.platform.CalculatorActions
import com.vayunmathur.calculator.platform.CalculatorUiState
import com.vayunmathur.calculator.platform.HistoryEntry
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * The readout column: shared by the compact (stacked) and expanded (side-by-side) layouts.
 * Past calculations stack above the current input, newest directly above it, each ringed by
 * dividers.
 */
@Composable
internal fun DisplayColumn(
    state: CalculatorUiState,
    actions: CalculatorActions,
    modifier: Modifier = Modifier,
) {
    val verticalScroll = rememberScrollState()
    val inputScroll = rememberScrollState()
    // New evaluations prepend to history; keep the current equation pinned in view.
    LaunchedEffect(state.history.size) { verticalScroll.scrollTo(verticalScroll.maxValue) }
    LaunchedEffect(state.input) { inputScroll.scrollTo(inputScroll.maxValue) }
    Column(
        modifier.padding(horizontal = 20.dp).verticalScroll(verticalScroll),
        verticalArrangement = Arrangement.Bottom,
        horizontalAlignment = Alignment.End,
    ) {
        if (state.variables.isNotEmpty()) {
            Text(
                state.variables.entries.joinToString("  ") { (name, value) -> "$name = $value" },
                color = MaterialTheme.colorScheme.primary,
                fontSize = 14.sp,
                maxLines = 2,
                softWrap = true,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (state.history.isNotEmpty()) {
            // Stored newest-first; reversed iteration lands the newest entry
            // directly above the current equation.
            state.history.reversed().forEach { entry ->
                HorizontalDivider()
                HistoryRow(entry, actions)
            }
            HorizontalDivider()
        }
        Text(
            renderInputForDisplay(state.input)
                .ifEmpty { "0" }
                .replace("*", "×")
                .replace("/", "÷")
                .replace("-", "−"),
            modifier = Modifier.fillMaxWidth().horizontalScroll(inputScroll),
            textAlign = TextAlign.End,
            fontSize = 38.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            state.preview,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            textAlign = TextAlign.End,
            fontSize = 24.sp,
            maxLines = 1,
            softWrap = false,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            overflow = TextOverflow.Ellipsis,
        )
        if (state.unitOptions.isNotEmpty()) {
            // Wrapping filter chips avoid ButtonGroup's single-row overflow crash on narrow widths.
            UnitOptionsRow(state, actions)
        }
    }
}

/**
 * One past calculation in the inline history stack: tapping reuses its result,
 * long-pressing loads its expression for editing (evaluating replaces the line).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryRow(
    entry: HistoryEntry,
    actions: CalculatorActions,
    modifier: Modifier = Modifier,
) {
    val historyDescription =
        stringResource(
            R.string.history_entry_content_description,
            entry.expression,
            entry.result,
        )
    Column(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .combinedClickable(
                role = Role.Button,
                onClick = { actions.useHistory(entry) },
                onLongClick = { actions.editHistory(entry) },
            ).semantics { contentDescription = historyDescription }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.End,
    ) {
        Text(
            entry.expression,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
            maxLines = 2,
            softWrap = true,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "= ${entry.result}",
            fontSize = 20.sp,
            maxLines = 2,
            softWrap = true,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Compatible output-unit selector chips for unit-bearing previews. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnitOptionsRow(
    state: CalculatorUiState,
    actions: CalculatorActions,
) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(
            stringResource(R.string.convert_to),
            modifier = Modifier.semantics { heading() },
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            state.unitOptions.forEach { unit ->
                FilterChip(
                    selected = unit == state.selectedUnit,
                    onClick = { actions.selectOutputUnit(unit.token) },
                    label = { Text(unit.symbol, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
    }
}
