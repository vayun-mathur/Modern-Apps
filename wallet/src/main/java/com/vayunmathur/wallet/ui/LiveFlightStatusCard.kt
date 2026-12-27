package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.AviationCatalog
import com.vayunmathur.wallet.domain.FlightPhase
import com.vayunmathur.wallet.domain.LiveFlightStatus
import com.vayunmathur.wallet.platform.FlightRefreshUiState
import com.vayunmathur.wallet.platform.FlightStatusNote

/**
 * Opt-in live flight status card on boarding pass details, showing cached or
 * freshly fetched departure/arrival times, terminal/gate, aircraft, and
 * graceful offline/unavailable fallbacks.
 */
@Composable
fun LiveFlightStatusCard(
    status: LiveFlightStatus?,
    refreshState: FlightRefreshUiState,
    catalog: AviationCatalog,
    onRefresh: () -> Unit,
) {
    DetailSection(title = stringResource(R.string.flight_live_section)) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (status != null) {
                        FlightPhaseBadge(status.phase)
                    } else {
                        Text(
                            text = stringResource(R.string.flight_phase_unknown),
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                    FilledTonalButton(
                        onClick = onRefresh,
                        enabled = !refreshState.isRefreshing,
                    ) {
                        Text(
                            if (status == null) {
                                stringResource(R.string.flight_live_check)
                            } else {
                                stringResource(R.string.flight_live_refresh)
                            },
                        )
                    }
                }
                if (status != null) {
                    LiveStatusDetails(status = status, catalog = catalog)
                }
                when (refreshState.statusNote) {
                    FlightStatusNote.OFFLINE ->
                        Text(
                            text = stringResource(R.string.flight_live_offline),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    FlightStatusNote.UNAVAILABLE ->
                        Text(
                            text = stringResource(R.string.flight_live_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    FlightStatusNote.NONE -> Unit
                }
            }
        }
    }
}

@Composable
private fun LiveStatusDetails(
    status: LiveFlightStatus,
    catalog: AviationCatalog,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (status.delayMinutes != null && status.delayMinutes > 0) {
            Text(
                text = stringResource(R.string.flight_live_delay, status.delayMinutes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Medium,
            )
        }
        val depTimes = formatTimePair(status.scheduledDeparture, status.estimatedDeparture)
        if (depTimes.isNotBlank()) {
            EndpointLine(
                line = stringResource(R.string.flight_live_departure, depTimes),
                terminal = status.departureTerminal,
                gate = status.departureGate,
            )
        }
        val arrTimes = formatTimePair(status.scheduledArrival, status.estimatedArrival)
        if (arrTimes.isNotBlank()) {
            EndpointLine(
                line = stringResource(R.string.flight_live_arrival, arrTimes),
                terminal = status.arrivalTerminal,
                gate = status.arrivalGate,
            )
        }
        if (status.aircraft.isNotBlank()) {
            val resolvedAircraft = catalog.aircraft(status.aircraft)?.name ?: status.aircraft
            Text(
                text = stringResource(R.string.flight_live_aircraft, resolvedAircraft),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (status.altitudeFeet != null) {
            Text(
                text = stringResource(R.string.flight_live_altitude, status.altitudeFeet),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EndpointLine(
    line: String,
    terminal: String,
    gate: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(line, style = MaterialTheme.typography.bodyMedium)
        val gateText =
            when {
                terminal.isNotBlank() && gate.isNotBlank() ->
                    stringResource(R.string.flight_live_terminal_gate, terminal, gate)
                gate.isNotBlank() -> stringResource(R.string.flight_live_gate_only, gate)
                else -> ""
            }
        if (gateText.isNotBlank()) {
            Text(
                text = gateText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FlightPhaseBadge(phase: FlightPhase) {
    val (labelRes, isAlert) =
        when (phase) {
            FlightPhase.SCHEDULED -> R.string.flight_phase_scheduled to false
            FlightPhase.ON_TIME -> R.string.flight_phase_on_time to false
            FlightPhase.BOARDING -> R.string.flight_phase_boarding to false
            FlightPhase.DELAYED -> R.string.flight_phase_delayed to true
            FlightPhase.DEPARTED -> R.string.flight_phase_departed to false
            FlightPhase.LANDED -> R.string.flight_phase_landed to false
            FlightPhase.CANCELLED -> R.string.flight_phase_cancelled to true
            FlightPhase.UNKNOWN -> R.string.flight_phase_unknown to false
        }
    Surface(
        color = if (isAlert) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        contentColor =
            if (isAlert) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

private fun formatTimePair(
    scheduled: String,
    estimated: String,
): String =
    when {
        scheduled.isNotBlank() && estimated.isNotBlank() && scheduled != estimated -> "$scheduled → $estimated"
        estimated.isNotBlank() -> estimated
        else -> scheduled
    }
