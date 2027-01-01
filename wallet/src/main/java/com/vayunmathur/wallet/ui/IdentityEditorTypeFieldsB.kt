package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.IdentityFields
import com.vayunmathur.wallet.domain.TaxSocialIdKind
import com.vayunmathur.wallet.domain.TrustedTravelerProgram
import com.vayunmathur.wallet.domain.VisaEntries
import com.vayunmathur.wallet.domain.VisaResidenceKind

/** Strictly typed editor inputs for Visa/Residence, Trusted Traveler, and Tax/Social/Civil IDs. */
@Composable
fun IdentityEditorTypeFieldsB(
    fields: IdentityFields,
    onChange: (IdentityFields) -> Unit,
    onPickDate: (String, String) -> Unit,
    onPickCountry: (String, String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (fields) {
            is IdentityFields.VisaResidence -> VisaResidenceEditorInputs(fields, onChange, onPickDate, onPickCountry)
            is IdentityFields.TrustedTraveler ->
                TrustedTravelerEditorInputs(
                    fields,
                    onChange,
                    onPickDate,
                    onPickCountry,
                )
            is IdentityFields.TaxSocialId -> TaxSocialEditorInputs(fields, onChange, onPickCountry)
            else -> Unit
        }
    }
}

@Composable
private fun VisaResidenceEditorInputs(
    f: IdentityFields.VisaResidence,
    onChange: (IdentityFields.VisaResidence) -> Unit,
    onPickDate: (String, String) -> Unit,
    onPickCountry: (String, String) -> Unit,
) {
    StructuredDropdownField(
        label = stringResource(R.string.id_field_document_kind),
        selected = f.kind,
        options = VisaResidenceKind.entries,
        optionLabel = { stringResource(IdentityTypeLabels.visaKindRes(it)) },
        onSelect = { onChange(f.copy(kind = it)) },
    )
    OutlinedTextField(
        value = f.fullName,
        onValueChange = { onChange(f.copy(fullName = it)) },
        label = { Text(stringResource(R.string.id_field_full_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    StructuredCountryField(
        label = stringResource(R.string.id_field_issuing_country),
        countryCode = f.issuingCountryCode,
        onPickCountry = { onPickCountry(IdentityPickerKeys.COUNTRY_PRIMARY, f.issuingCountryCode) },
    )
    OutlinedTextField(
        value = f.documentNumber,
        onValueChange = { onChange(f.copy(documentNumber = it)) },
        label = { Text(stringResource(R.string.id_field_document_number)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    StructuredDropdownField(
        label = stringResource(R.string.id_field_entries),
        selected = f.entries,
        options = VisaEntries.entries,
        optionLabel = { stringResource(IdentityTypeLabels.visaEntriesRes(it)) },
        onSelect = { onChange(f.copy(entries = it)) },
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_valid_from),
        isoDate = f.validFrom,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_VALID_FROM, f.validFrom) },
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_expiry_date),
        isoDate = f.expiryDate,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_EXPIRY, f.expiryDate) },
    )
}

@Composable
private fun TrustedTravelerEditorInputs(
    f: IdentityFields.TrustedTraveler,
    onChange: (IdentityFields.TrustedTraveler) -> Unit,
    onPickDate: (String, String) -> Unit,
    onPickCountry: (String, String) -> Unit,
) {
    StructuredDropdownField(
        label = stringResource(R.string.id_field_program),
        selected = f.program,
        options = TrustedTravelerProgram.entries,
        optionLabel = { stringResource(IdentityTypeLabels.trustedTravelerRes(it)) },
        onSelect = { onChange(f.copy(program = it)) },
    )
    OutlinedTextField(
        value = f.fullName,
        onValueChange = { onChange(f.copy(fullName = it)) },
        label = { Text(stringResource(R.string.id_field_full_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.travelerNumber,
        onValueChange = { onChange(f.copy(travelerNumber = it)) },
        label = { Text(stringResource(R.string.id_field_traveler_number)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    StructuredCountryField(
        label = stringResource(R.string.id_field_issuing_country),
        countryCode = f.issuingCountryCode,
        onPickCountry = { onPickCountry(IdentityPickerKeys.COUNTRY_PRIMARY, f.issuingCountryCode) },
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_expiry_date),
        isoDate = f.expiryDate,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_EXPIRY, f.expiryDate) },
    )
}

@Composable
private fun TaxSocialEditorInputs(
    f: IdentityFields.TaxSocialId,
    onChange: (IdentityFields.TaxSocialId) -> Unit,
    onPickCountry: (String, String) -> Unit,
) {
    StructuredCountryField(
        label = stringResource(R.string.id_field_country),
        countryCode = f.countryCode,
        onPickCountry = { onPickCountry(IdentityPickerKeys.COUNTRY_PRIMARY, f.countryCode) },
    )
    StructuredDropdownField(
        label = stringResource(R.string.id_field_document_kind),
        selected = f.kind,
        options = TaxSocialIdKind.entries,
        optionLabel = { stringResource(IdentityTypeLabels.taxSocialKindRes(it)) },
        onSelect = { onChange(f.copy(kind = it)) },
    )
    OutlinedTextField(
        value = f.fullName,
        onValueChange = { onChange(f.copy(fullName = it)) },
        label = { Text(stringResource(R.string.id_field_full_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.idNumber,
        onValueChange = { onChange(f.copy(idNumber = it)) },
        label = { Text(stringResource(R.string.id_field_id_number)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}
