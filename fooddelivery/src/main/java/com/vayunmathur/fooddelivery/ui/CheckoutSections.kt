package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.FulfillmentMode
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconLocationOn
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SegmentedButton
import com.vayunmathur.library.ui.SegmentedButtonDefaults
import com.vayunmathur.library.ui.SingleChoiceSegmentedButtonRow
import com.vayunmathur.library.ui.Text

@Composable
internal fun CheckoutOrderTypePicker(
    fulfillmentMode: FulfillmentMode,
    onFulfillmentChange: (FulfillmentMode) -> Unit,
    enabled: Boolean = true,
) {
    HorizontalDivider()
    Text(
        stringResource(R.string.order_type),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() },
    )
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        SegmentedButton(
            selected = fulfillmentMode == FulfillmentMode.DELIVERY,
            onClick = { onFulfillmentChange(FulfillmentMode.DELIVERY) },
            enabled = enabled,
            shape = SegmentedButtonDefaults.itemShape(0, 2),
            label = { Text(stringResource(R.string.delivery)) },
        )
        SegmentedButton(
            selected = fulfillmentMode == FulfillmentMode.PICKUP,
            onClick = { onFulfillmentChange(FulfillmentMode.PICKUP) },
            enabled = enabled,
            shape = SegmentedButtonDefaults.itemShape(1, 2),
            label = { Text(stringResource(R.string.pickup)) },
        )
    }
}

@Composable
internal fun CheckoutAddressPicker(
    addresses: List<SavedAddress>,
    addressesLoaded: Boolean,
    selectedAddress: SavedAddress?,
    onSelect: (SavedAddress) -> Unit,
    enabled: Boolean = true,
) {
    Text(
        stringResource(R.string.delivery_address),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() },
    )
    if (addresses.isEmpty()) {
        if (addressesLoaded) {
            Text(
                stringResource(R.string.no_saved_addresses_add_one_in_location),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        addresses.forEach { addr ->
            val isSelected = selectedAddress?.id == addr.id
            Card(
                onClick = { onSelect(addr) },
                enabled = enabled,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .semantics { selected = isSelected },
                shape = RoundedCornerShape(12.dp),
            ) {
                Row(
                    Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconLocationOn(
                        modifier = Modifier.size(20.dp),
                        tint =
                            if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            addr.label.ifEmpty { stringResource(R.string.address_fallback_label) },
                            fontWeight = FontWeight.Medium,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            addr.addressStreet,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val cityStateZip =
                            listOfNotNull(
                                addr.addressCity.ifEmpty { null },
                                addr.addressState.ifEmpty { null },
                                addr.addressZip.ifEmpty { null },
                            ).joinToString(", ")
                        if (cityStateZip.isNotEmpty()) {
                            Text(
                                cityStateZip,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (addr.aptUnit.isNotEmpty()) {
                            Text(
                                stringResource(R.string.apt_unit_2, addr.aptUnit),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (addr.gateCode.isNotEmpty()) {
                            Text(
                                stringResource(R.string.gate, addr.gateCode),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (isSelected) {
                        Spacer(Modifier.width(8.dp))
                        IconCheck(
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CheckoutSchedulePicker(
    scheduledAt: String,
    onScheduledAtChange: (String) -> Unit,
    enabled: Boolean = true,
) {
    HorizontalDivider()
    Spacer(Modifier.height(2.dp))
    Text(
        stringResource(R.string.schedule_optional_heading),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() },
    )
    OutlinedTextField(
        value = scheduledAt,
        onValueChange = onScheduledAtChange,
        enabled = enabled,
        label = { Text(stringResource(R.string.schedule_time_placeholder)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth(),
    )
}
