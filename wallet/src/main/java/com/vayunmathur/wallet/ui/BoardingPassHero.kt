package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconFlight
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.AirportInfo
import com.vayunmathur.wallet.domain.AviationCatalog
import com.vayunmathur.wallet.domain.BcbpBoardingPass
import com.vayunmathur.wallet.domain.BcbpLeg

/** Visual IATA BCBP airline boarding pass hero with resolved airports, multi-leg tabs, and PNR copy. */
@Composable
fun BoardingPassHero(
    boardingPass: BcbpBoardingPass,
    selectedLegIndex: Int,
    catalog: AviationCatalog,
    onSelectLeg: (Int) -> Unit,
    onCopyValue: (String, String) -> Unit,
) {
    val leg = boardingPass.legs.getOrElse(selectedLegIndex) { boardingPass.primaryLeg }
    val origin = catalog.airport(leg.originIata)
    val destination = catalog.airport(leg.destinationIata)
    val airlineName = catalog.airline(leg.operatingCarrier)?.name ?: leg.operatingCarrier
    val distanceMiles = catalog.distanceMiles(leg.originIata, leg.destinationIata)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (boardingPass.legs.size > 1) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(boardingPass.legs) { index, item ->
                    FilterChip(
                        selected = index == selectedLegIndex,
                        onClick = { onSelectLeg(index) },
                        label = {
                            Text(
                                stringResource(
                                    R.string.flight_leg_label,
                                    index + 1,
                                    item.originIata,
                                    item.destinationIata,
                                ),
                            )
                        },
                    )
                }
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = listOf(airlineName, leg.fullFlightCode).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    if (distanceMiles != null) {
                        Text(
                            text = stringResource(R.string.flight_distance_miles, distanceMiles),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                RouteEndpointsRow(
                    originIata = leg.originIata,
                    origin = origin,
                    destinationIata = leg.destinationIata,
                    destination = destination,
                )
                HorizontalDivider()
                FlightMetaGrid(
                    passenger = boardingPass.passengerDisplayName,
                    leg = leg,
                    onCopyValue = onCopyValue,
                )
            }
        }
    }
}

@Composable
private fun RouteEndpointsRow(
    originIata: String,
    origin: AirportInfo?,
    destinationIata: String,
    destination: AirportInfo?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        AirportEndpoint(
            iata = originIata,
            info = origin,
            align = Alignment.Start,
            modifier = Modifier.weight(1f),
        )
        IconFlight(
            modifier = Modifier.padding(horizontal = 8.dp).size(28.dp),
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        AirportEndpoint(
            iata = destinationIata,
            info = destination,
            align = Alignment.End,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AirportEndpoint(
    iata: String,
    info: AirportInfo?,
    align: Alignment.Horizontal,
    modifier: Modifier = Modifier,
) {
    val textAlign = if (align == Alignment.End) TextAlign.End else TextAlign.Start
    Column(modifier = modifier, horizontalAlignment = align) {
        Text(
            text = iata,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        if (info != null) {
            Text(
                text = info.cityCountry(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                textAlign = textAlign,
            )
            Text(
                text = info.approxUtcOffset(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                textAlign = textAlign,
            )
        }
    }
}

@Composable
private fun FlightMetaGrid(
    passenger: String,
    leg: BcbpLeg,
    onCopyValue: (String, String) -> Unit,
) {
    val pnrChipText = stringResource(R.string.flight_pnr, leg.pnr)
    val copyPnrDesc = stringResource(R.string.pass_copy_field, leg.pnr)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            MetaCell(stringResource(R.string.flight_passenger), passenger, Modifier.weight(1f))
            if (leg.flightDate != null) {
                MetaCell(stringResource(R.string.flight_date), leg.flightDate.toString())
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leg.seatNumber.isNotBlank()) MetaCell(stringResource(R.string.flight_seat), leg.seatNumber)
            if (leg.cabinClass.isNotBlank()) MetaCell(stringResource(R.string.flight_cabin), leg.cabinClass)
            if (leg.checkInSequence.isNotBlank()) {
                MetaCell(stringResource(R.string.flight_sequence), leg.checkInSequence)
            }
            if (leg.pnr.isNotBlank()) {
                AssistChip(
                    onClick = { onCopyValue("PNR", leg.pnr) },
                    leadingIcon = { IconCopy(Modifier.size(16.dp)) },
                    label = { Text(pnrChipText) },
                    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = copyPnrDesc },
                )
            }
        }
    }
}

@Composable
private fun MetaCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}
