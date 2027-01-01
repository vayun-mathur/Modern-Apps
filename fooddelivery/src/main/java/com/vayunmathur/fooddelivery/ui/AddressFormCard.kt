package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text

@Composable
internal fun AddressFormCard(
    form: AddressFormState,
    onFormChange: (AddressFormState) -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                if (form.editing != null) {
                    stringResource(R.string.edit_address)
                } else {
                    stringResource(R.string.add_address)
                },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
            OutlinedTextField(
                value = form.label,
                onValueChange = { onFormChange(form.copy(label = it)) },
                label = { Text(stringResource(R.string.label_e_g_home_work)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = form.street,
                onValueChange = { onFormChange(form.copy(street = it, error = null)) },
                label = { Text(stringResource(R.string.street_address)) },
                singleLine = true,
                isError = form.triedSubmit && form.street.isBlank(),
                supportingText =
                    if (form.triedSubmit && form.street.isBlank()) {
                        { Text(stringResource(R.string.required)) }
                    } else {
                        null
                    },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.PostalAddress,
                        imeAction = ImeAction.Next,
                    ),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = form.city,
                    onValueChange = { onFormChange(form.copy(city = it, error = null)) },
                    label = { Text(stringResource(R.string.city)) },
                    singleLine = true,
                    isError = form.triedSubmit && form.city.isBlank(),
                    supportingText =
                        if (form.triedSubmit && form.city.isBlank()) {
                            { Text(stringResource(R.string.required)) }
                        } else {
                            null
                        },
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.PostalAddress,
                            imeAction = ImeAction.Next,
                        ),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = form.state,
                    onValueChange = { onFormChange(form.copy(state = it, error = null)) },
                    label = { Text(stringResource(R.string.state)) },
                    singleLine = true,
                    isError = form.triedSubmit && form.state.isBlank(),
                    supportingText =
                        if (form.triedSubmit && form.state.isBlank()) {
                            { Text(stringResource(R.string.required)) }
                        } else {
                            null
                        },
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.PostalAddress,
                            imeAction = ImeAction.Next,
                        ),
                    modifier = Modifier.weight(0.45f),
                )
            }
            OutlinedTextField(
                value = form.zip,
                onValueChange = { onFormChange(form.copy(zip = it, error = null)) },
                label = { Text(stringResource(R.string.zip_code)) },
                singleLine = true,
                isError = form.triedSubmit && form.zip.isBlank(),
                supportingText =
                    if (form.triedSubmit && form.zip.isBlank()) {
                        { Text(stringResource(R.string.required)) }
                    } else {
                        null
                    },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next,
                    ),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = form.aptUnit,
                    onValueChange = { onFormChange(form.copy(aptUnit = it)) },
                    label = { Text(stringResource(R.string.apt_unit)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = form.gateCode,
                    onValueChange = { onFormChange(form.copy(gateCode = it)) },
                    label = { Text(stringResource(R.string.gate_code)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.weight(1f),
                )
            }
            OutlinedTextField(
                value = form.instructions,
                onValueChange = { onFormChange(form.copy(instructions = it)) },
                label = { Text(stringResource(R.string.delivery_instructions_optional)) },
                maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            if (form.error != null) {
                Text(
                    form.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.cancel))
                }
                Button(
                    onClick = onSave,
                    enabled = !form.saving,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.save))
                }
            }
        }
    }
}
