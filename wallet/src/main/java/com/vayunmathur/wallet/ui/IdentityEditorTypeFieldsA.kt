package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconQrCode
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.DriversLicenseClass
import com.vayunmathur.wallet.domain.IdentityFields
import com.vayunmathur.wallet.domain.IdentityRules
import com.vayunmathur.wallet.domain.PersonSex

/** Shared navigation-result keys for structured date & country pickers in Identity editors. */
internal object IdentityPickerKeys {
    const val DATE_DOB = "id_date_dob"
    const val DATE_ISSUE = "id_date_issue"
    const val DATE_EXPIRY = "id_date_expiry"
    const val DATE_VALID_FROM = "id_date_valid_from"
    const val DATE_EFFECTIVE = "id_date_effective"
    const val COUNTRY_PRIMARY = "id_country_primary"
    const val COUNTRY_NATIONALITY = "id_country_nationality"
}

/** Strictly typed editor inputs for Passport, Driver's License, and National ID documents. */
@Composable
fun IdentityEditorTypeFieldsA(
    fields: IdentityFields,
    onChange: (IdentityFields) -> Unit,
    onPickDate: (String, String) -> Unit,
    onPickCountry: (String, String) -> Unit,
    onScanDriversLicense: (() -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (fields) {
            is IdentityFields.Passport ->
                PassportEditorInputs(fields, onChange, onPickDate, onPickCountry)
            is IdentityFields.DriversLicense ->
                DriversLicenseEditorInputs(fields, onChange, onPickDate, onPickCountry, onScanDriversLicense)
            is IdentityFields.NationalId ->
                NationalIdEditorInputs(fields, onChange, onPickDate, onPickCountry)
            else -> Unit
        }
    }
}

@Composable
private fun PassportEditorInputs(
    f: IdentityFields.Passport,
    onChange: (IdentityFields.Passport) -> Unit,
    onPickDate: (String, String) -> Unit,
    onPickCountry: (String, String) -> Unit,
) {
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
    StructuredCountryField(
        label = stringResource(R.string.id_field_nationality),
        countryCode = f.nationalityCode,
        onPickCountry = { onPickCountry(IdentityPickerKeys.COUNTRY_NATIONALITY, f.nationalityCode) },
    )
    OutlinedTextField(
        value = f.passportNumber,
        onValueChange = { onChange(f.copy(passportNumber = IdentityRules.normalizePassportNumber(it))) },
        label = { Text(stringResource(R.string.id_field_passport_number)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_dob),
        isoDate = f.dateOfBirth,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_DOB, f.dateOfBirth) },
    )
    StructuredDropdownField(
        label = stringResource(R.string.id_field_sex),
        selected = f.sex,
        options = PersonSex.entries,
        optionLabel = { stringResource(IdentityTypeLabels.sexRes(it)) },
        onSelect = { onChange(f.copy(sex = it)) },
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_issue_date),
        isoDate = f.issueDate,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_ISSUE, f.issueDate) },
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_expiry_date),
        isoDate = f.expiryDate,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_EXPIRY, f.expiryDate) },
    )
    OutlinedTextField(
        value = f.placeOfBirth,
        onValueChange = { onChange(f.copy(placeOfBirth = it)) },
        label = { Text(stringResource(R.string.id_field_place_of_birth)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.issuingAuthority,
        onValueChange = { onChange(f.copy(issuingAuthority = it)) },
        label = { Text(stringResource(R.string.id_field_issuing_authority)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.mrzLine1,
        onValueChange = { onChange(f.copy(mrzLine1 = it)) },
        label = { Text(stringResource(R.string.id_field_mrz_line1)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.mrzLine2,
        onValueChange = { onChange(f.copy(mrzLine2 = it)) },
        label = { Text(stringResource(R.string.id_field_mrz_line2)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun DriversLicenseEditorInputs(
    f: IdentityFields.DriversLicense,
    onChange: (IdentityFields.DriversLicense) -> Unit,
    onPickDate: (String, String) -> Unit,
    onPickCountry: (String, String) -> Unit,
    onScanDriversLicense: (() -> Unit)?,
) {
    if (onScanDriversLicense != null) {
        FilledTonalButton(onClick = onScanDriversLicense, modifier = Modifier.fillMaxWidth()) {
            IconQrCode()
            Text(stringResource(R.string.identity_scan_license_action))
        }
    }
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
        value = f.regionOrState,
        onValueChange = { onChange(f.copy(regionOrState = it)) },
        label = { Text(stringResource(R.string.id_field_region_state)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.licenseNumber,
        onValueChange = { onChange(f.copy(licenseNumber = it)) },
        label = { Text(stringResource(R.string.id_field_license_number)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    StructuredDropdownField(
        label = stringResource(R.string.id_field_license_class),
        selected = f.licenseClass,
        options = DriversLicenseClass.entries,
        optionLabel = { stringResource(IdentityTypeLabels.driversLicenseClassRes(it)) },
        onSelect = { onChange(f.copy(licenseClass = it)) },
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_dob),
        isoDate = f.dateOfBirth,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_DOB, f.dateOfBirth) },
    )
    StructuredDropdownField(
        label = stringResource(R.string.id_field_sex),
        selected = f.sex,
        options = PersonSex.entries,
        optionLabel = { stringResource(IdentityTypeLabels.sexRes(it)) },
        onSelect = { onChange(f.copy(sex = it)) },
    )
    OutlinedTextField(
        value = f.address,
        onValueChange = { onChange(f.copy(address = it)) },
        label = { Text(stringResource(R.string.id_field_address)) },
        minLines = 2,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.endorsements,
        onValueChange = { onChange(f.copy(endorsements = it)) },
        label = { Text(stringResource(R.string.id_field_endorsements)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.restrictions,
        onValueChange = { onChange(f.copy(restrictions = it)) },
        label = { Text(stringResource(R.string.id_field_restrictions)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_issue_date),
        isoDate = f.issueDate,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_ISSUE, f.issueDate) },
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_expiry_date),
        isoDate = f.expiryDate,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_EXPIRY, f.expiryDate) },
    )
}

@Composable
private fun NationalIdEditorInputs(
    f: IdentityFields.NationalId,
    onChange: (IdentityFields.NationalId) -> Unit,
    onPickDate: (String, String) -> Unit,
    onPickCountry: (String, String) -> Unit,
) {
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
        value = f.idNumber,
        onValueChange = { onChange(f.copy(idNumber = it)) },
        label = { Text(stringResource(R.string.id_field_id_number)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_dob),
        isoDate = f.dateOfBirth,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_DOB, f.dateOfBirth) },
    )
    StructuredDropdownField(
        label = stringResource(R.string.id_field_sex),
        selected = f.sex,
        options = PersonSex.entries,
        optionLabel = { stringResource(IdentityTypeLabels.sexRes(it)) },
        onSelect = { onChange(f.copy(sex = it)) },
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_issue_date),
        isoDate = f.issueDate,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_ISSUE, f.issueDate) },
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_expiry_date),
        isoDate = f.expiryDate,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_EXPIRY, f.expiryDate) },
    )
    OutlinedTextField(
        value = f.issuingAuthority,
        onValueChange = { onChange(f.copy(issuingAuthority = it)) },
        label = { Text(stringResource(R.string.id_field_issuing_authority)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.mrzLine1,
        onValueChange = { onChange(f.copy(mrzLine1 = it)) },
        label = { Text(stringResource(R.string.id_field_mrz_line1)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.mrzLine2,
        onValueChange = { onChange(f.copy(mrzLine2 = it)) },
        label = { Text(stringResource(R.string.id_field_mrz_line2)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.mrzLine3,
        onValueChange = { onChange(f.copy(mrzLine3 = it)) },
        label = { Text(stringResource(R.string.id_field_mrz_line3)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}
