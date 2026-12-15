package com.vayunmathur.travel.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRemove
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.travel.R
import com.vayunmathur.travel.network.OfferDto
import com.vayunmathur.travel.network.SeatElementDto
import com.vayunmathur.travel.network.ServiceDto
import java.math.BigDecimal

@Composable
internal fun BaggageRow(
    service: ServiceDto,
    quantity: Long,
    passengerLabel: String?,
    onQuantity: (Long) -> Unit,
) {
    val label = service.title.ifBlank { stringResource(R.string.extra_bag) }
    val decreaseDesc = stringResource(R.string.decrease_count, label)
    val increaseDesc = stringResource(R.string.increase_count, label)
    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        formatMoney(service.totalAmount, service.totalCurrency),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(R.string.each).trimStart(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (passengerLabel != null) {
                    Text(
                        stringResource(R.string.for_passenger, passengerLabel),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            val max = service.maxQuantity.toInt().coerceAtLeast(1)
            IconButton(
                onClick = { onQuantity((quantity - 1).coerceAtLeast(0)) },
                enabled = quantity > 0,
                modifier = Modifier.semantics { contentDescription = decreaseDesc },
            ) { IconRemove() }
            Text(
                "$quantity",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            IconButton(
                onClick = { onQuantity((quantity + 1).coerceAtMost(max.toLong())) },
                enabled = quantity < max,
                modifier = Modifier.semantics { contentDescription = increaseDesc },
            ) { IconAdd() }
        }
    }
}

/** A non-baggage service (CFAR, priority boarding, …) as an on/off toggle. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExtraServiceRow(
    service: ServiceDto,
    quantity: Long,
    passengerLabel: String?,
    onQuantity: (Long) -> Unit,
) {
    val checked = quantity > 0
    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(
                    value = checked,
                    role = Role.Switch,
                    onValueChange = { onQuantity(if (it) 1L else 0L) },
                ).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    service.title.ifBlank { stringResource(R.string.extra) },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    formatMoney(service.totalAmount, service.totalCurrency),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (passengerLabel != null) {
                    Text(
                        stringResource(R.string.for_passenger, passengerLabel),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Switch(
                checked = checked,
                onCheckedChange = null,
            )
        }
    }
}

/** A human label for a passenger id, e.g. "Adult 1" / "Child 2". */
internal fun ancillaryPassengerLabel(
    offer: OfferDto,
    passengerId: String?,
): String? {
    if (passengerId == null) return null
    val index = offer.passengers.indexOfFirst { it.id == passengerId }
    if (index < 0) return null
    val kind =
        offer.passengers[index]
            .type
            .replace('_', ' ')
            .replaceFirstChar { it.uppercase() }
            .ifBlank { "Passenger" }
    return "$kind ${index + 1}"
}

@Composable
internal fun SeatMapsPendingCard(onRetry: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.seat_maps_still_loading),
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.retry))
            }
        }
    }
}

@Composable
internal fun ExtrasSummary(
    currency: String,
    services: List<ServiceDto>,
    selectedBaggage: Map<String, Long>,
    selectedExtras: Map<String, Long>,
    selectedSeats: Map<String, SeatElementDto>,
) {
    val total = sumExtrasTotal(services, selectedBaggage, selectedExtras, selectedSeats)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.extras),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        Text(
            formatMoney(total.toPlainString(), currency),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

internal fun sumExtrasTotal(
    services: List<ServiceDto>,
    selectedBaggage: Map<String, Long>,
    selectedExtras: Map<String, Long>,
    selectedSeats: Map<String, SeatElementDto>,
): BigDecimal {
    var total = BigDecimal.ZERO
    val byId = services.associateBy { it.id }

    fun addSelections(map: Map<String, Long>) {
        map.forEach { (id, qty) ->
            if (qty > 0) {
                val unit = byId[id]?.totalAmount?.trim()?.toBigDecimalOrNull() ?: BigDecimal.ZERO
                total = total.add(unit.multiply(BigDecimal.valueOf(qty)))
            }
        }
    }
    addSelections(selectedBaggage)
    addSelections(selectedExtras)
    selectedSeats.values.forEach { seat ->
        val price = seat.totalAmount?.trim()?.toBigDecimalOrNull() ?: BigDecimal.ZERO
        total = total.add(price)
    }
    return total
}
