package com.vayunmathur.measure.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.measure.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.measure.data.model.MeasurementKind
import com.vayunmathur.measure.data.model.SavedMeasurement
import com.vayunmathur.measure.data.model.UnitSystem
import com.vayunmathur.measure.domain.Units
import com.vayunmathur.measure.platform.SavedActions
import com.vayunmathur.measure.platform.SavedUiState

@Composable
fun SavedMeasurementsContent(
    state: SavedUiState,
    actions: SavedActions,
    onBack: () -> Unit = {},
) {
    AppScaffold(
        title = stringResource(UiR.string.saved),
        onNavigateBack = onBack,
    ) { padding ->
        // Single-pane list; letterboxed on expanded windows so rows keep a
        // readable measure on desktop.
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            if (state.measurements.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.saved_empty_title),
                    message = stringResource(R.string.saved_empty_body),
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(state.measurements, key = { it.id }) { m ->
                        SettingsRow(
                            title = m.label,
                            supportingText = formatMeasurement(
                                m,
                                state.unitSystem,
                                state.useFractionalInches,
                            ),
                            trailingContent = {
                                IconButton(onClick = { actions.delete(m.id) }) { IconDelete() }
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun formatMeasurement(
    m: SavedMeasurement,
    system: UnitSystem,
    fractionalInches: Boolean,
): String = when (m.kind) {
    MeasurementKind.Area -> Units.formatArea(m.value, system)
    MeasurementKind.Angle -> Units.formatAngle(m.value)
    else -> Units.formatLength(m.value, system, fractionalInches)
}
