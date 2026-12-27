@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.vayunmathur.shop.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.ExposedDropdownMenu
import com.vayunmathur.library.ui.ExposedDropdownMenuAnchorType
import com.vayunmathur.library.ui.ExposedDropdownMenuBox
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.shop.R
import com.vayunmathur.shop.data.ManualShipment
import com.vayunmathur.shop.data.PlacedOrder
import com.vayunmathur.shop.domain.ManualShipmentStatus
import com.vayunmathur.shop.domain.ShipmentCarrier
import com.vayunmathur.shop.platform.trackingStatusRes

/**
 * Dialog for adding a new arbitrary shipment or editing an existing manual shipment.
 * Live-detects the carrier as the tracking number is typed while allowing manual override.
 */
@Composable
fun TrackShipmentDialog(
    existing: PlacedOrder?,
    onSave: (ManualShipment) -> Unit,
    onDismiss: () -> Unit,
    initialDraft: ManualShipment = existing?.manualShipment ?: ManualShipment(),
) {
    val stateKey = existing?.checkoutId ?: "new"
    var title by rememberSaveable(stateKey) { mutableStateOf(initialDraft.title) }
    var sender by rememberSaveable(stateKey) { mutableStateOf(initialDraft.sender) }
    var trackingNumber by rememberSaveable(stateKey) { mutableStateOf(initialDraft.trackingNumber) }
    var carrierOverrideId by rememberSaveable(stateKey) {
        mutableStateOf(existing?.manualShipment?.carrierId)
    }
    var statusWire by rememberSaveable(stateKey) {
        mutableStateOf(initialDraft.status.ifBlank { ManualShipmentStatus.IN_TRANSIT.wireValue })
    }
    var customTrackingUrl by rememberSaveable(stateKey) { mutableStateOf(initialDraft.customTrackingUrl) }
    var notes by rememberSaveable(stateKey) { mutableStateOf(initialDraft.notes) }
    var carrierExpanded by remember { mutableStateOf(false) }

    val detectedCarrier = remember(trackingNumber) { ShipmentCarrier.detect(trackingNumber) }
    val selectedCarrier = carrierOverrideId?.let(ShipmentCarrier::fromId) ?: detectedCarrier
    val customUrlInvalid =
        selectedCarrier == ShipmentCarrier.OTHER && !ShipmentCarrier.isValidOptionalCustomUrl(customTrackingUrl)
    val canSave = title.isNotBlank() && trackingNumber.isNotBlank() && !customUrlInvalid
    val dialogTitle = stringResource(if (existing != null) R.string.edit_shipment else R.string.track_shipment)
    val otherLabel = stringResource(R.string.carrier_other)

    val confirm = {
        if (canSave) {
            onSave(
                ManualShipment(
                    title = title.trim(),
                    sender = sender.trim(),
                    trackingNumber = trackingNumber.trim(),
                    carrierId = selectedCarrier.id,
                    status = statusWire,
                    customTrackingUrl = if (selectedCarrier == ShipmentCarrier.OTHER) customTrackingUrl.trim() else "",
                    notes = notes.trim(),
                ),
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.semantics { paneTitle = dialogTitle },
        title = { Text(dialogTitle) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.shipment_title_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                OutlinedTextField(
                    value = sender,
                    onValueChange = { sender = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.shipment_sender_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                OutlinedTextField(
                    value = trackingNumber,
                    onValueChange = { trackingNumber = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.tracking_number_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                val detectedBrand = detectedCarrier.brandName
                if (detectedBrand != null) {
                    AssistChip(
                        onClick = { carrierOverrideId = detectedCarrier.id },
                        label = {
                            Text(
                                text = stringResource(R.string.carrier_auto_detected, detectedBrand),
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        },
                    )
                }
                ExposedDropdownMenuBox(
                    expanded = carrierExpanded,
                    onExpandedChange = { carrierExpanded = it },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedTextField(
                        value = selectedCarrier.brandName ?: otherLabel,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(stringResource(R.string.carrier_label)) },
                        trailingIcon = { IconArrowDropDown() },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(
                        expanded = carrierExpanded,
                        onDismissRequest = { carrierExpanded = false },
                    ) {
                        ShipmentCarrier.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.brandName ?: otherLabel) },
                                onClick = {
                                    carrierOverrideId = option.id
                                    carrierExpanded = false
                                },
                            )
                        }
                    }
                }
                if (selectedCarrier == ShipmentCarrier.OTHER) {
                    OutlinedTextField(
                        value = customTrackingUrl,
                        onValueChange = { customTrackingUrl = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.custom_tracking_url_label)) },
                        singleLine = true,
                        isError = customUrlInvalid,
                        supportingText =
                            if (customUrlInvalid) {
                                { Text(stringResource(R.string.custom_url_invalid)) }
                            } else {
                                null
                            },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    )
                }
                Text(
                    text = stringResource(R.string.shipment_status_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ManualShipmentStatus.entries.forEach { option ->
                        FilterChip(
                            selected = statusWire == option.wireValue,
                            onClick = { statusWire = option.wireValue },
                            label = { Text(stringResource(trackingStatusRes(option.wireValue))) },
                        )
                    }
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.shipment_notes_label)) },
                    maxLines = 3,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = confirm, enabled = canSave) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
