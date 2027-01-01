package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.HealthCoverageKind
import com.vayunmathur.wallet.domain.IdentityFields
import com.vayunmathur.wallet.domain.IdentityRules
import com.vayunmathur.wallet.domain.OrgIdKind
import com.vayunmathur.wallet.domain.VehicleDocKind
import com.vayunmathur.wallet.domain.VinValidation
import com.vayunmathur.wallet.domain.WalletBarcodeFormat
import java.util.Locale

/** Strictly typed editor inputs for Health Coverage, Vehicle Registration/Insurance, and Organization IDs. */
@Composable
fun IdentityEditorTypeFieldsC(
    fields: IdentityFields,
    onChange: (IdentityFields) -> Unit,
    onPickDate: (String, String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (fields) {
            is IdentityFields.HealthInsurance -> HealthEditorInputs(fields, onChange, onPickDate)
            is IdentityFields.VehicleInsuranceReg -> VehicleEditorInputs(fields, onChange, onPickDate)
            is IdentityFields.OrgId -> OrgIdEditorInputs(fields, onChange, onPickDate)
            else -> Unit
        }
    }
}

@Composable
private fun HealthEditorInputs(
    f: IdentityFields.HealthInsurance,
    onChange: (IdentityFields.HealthInsurance) -> Unit,
    onPickDate: (String, String) -> Unit,
) {
    StructuredDropdownField(
        label = stringResource(R.string.id_field_coverage_kind),
        selected = f.coverageKind,
        options = HealthCoverageKind.entries,
        optionLabel = { stringResource(IdentityTypeLabels.healthCoverageRes(it)) },
        onSelect = { onChange(f.copy(coverageKind = it)) },
    )
    OutlinedTextField(
        value = f.insurerName,
        onValueChange = { onChange(f.copy(insurerName = it)) },
        label = { Text(stringResource(R.string.id_field_insurer)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.planName,
        onValueChange = { onChange(f.copy(planName = it)) },
        label = { Text(stringResource(R.string.id_field_plan_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.policyholderName,
        onValueChange = { onChange(f.copy(policyholderName = it)) },
        label = { Text(stringResource(R.string.id_field_policyholder)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.memberId,
        onValueChange = { onChange(f.copy(memberId = it)) },
        label = { Text(stringResource(R.string.id_field_member_id)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.groupNumber,
        onValueChange = { onChange(f.copy(groupNumber = it)) },
        label = { Text(stringResource(R.string.id_field_group_number)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.rxBin,
        onValueChange = { onChange(f.copy(rxBin = it)) },
        label = { Text(stringResource(R.string.id_field_rx_bin)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.rxPcn,
        onValueChange = { onChange(f.copy(rxPcn = it)) },
        label = { Text(stringResource(R.string.id_field_rx_pcn)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.rxGroup,
        onValueChange = { onChange(f.copy(rxGroup = it)) },
        label = { Text(stringResource(R.string.id_field_rx_group)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.supportPhone,
        onValueChange = { onChange(f.copy(supportPhone = it)) },
        label = { Text(stringResource(R.string.id_field_support_phone)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        modifier = Modifier.fillMaxWidth(),
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_effective_date),
        isoDate = f.effectiveDate,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_EFFECTIVE, f.effectiveDate) },
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_expiry_date),
        isoDate = f.expiryDate,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_EXPIRY, f.expiryDate) },
    )
}

@Composable
private fun VehicleEditorInputs(
    f: IdentityFields.VehicleInsuranceReg,
    onChange: (IdentityFields.VehicleInsuranceReg) -> Unit,
    onPickDate: (String, String) -> Unit,
) {
    val vinValidation = IdentityRules.validateVin(f.vinOrChassis)
    val yearValid = IdentityRules.isValidVehicleYear(f.vehicleYear)
    StructuredDropdownField(
        label = stringResource(R.string.id_field_document_kind),
        selected = f.kind,
        options = VehicleDocKind.entries,
        optionLabel = { stringResource(IdentityTypeLabels.vehicleDocKindRes(it)) },
        onSelect = { onChange(f.copy(kind = it)) },
    )
    OutlinedTextField(
        value = f.insurerOrAgency,
        onValueChange = { onChange(f.copy(insurerOrAgency = it)) },
        label = { Text(stringResource(R.string.id_field_insurer_agency)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.policyOrRegNumber,
        onValueChange = { onChange(f.copy(policyOrRegNumber = it)) },
        label = { Text(stringResource(R.string.id_field_policy_reg_number)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.vinOrChassis,
        onValueChange = { onChange(f.copy(vinOrChassis = it.uppercase(Locale.US))) },
        label = { Text(stringResource(R.string.id_field_vin_chassis)) },
        singleLine = true,
        isError = vinValidation == VinValidation.INVALID_ISO_17_CHARS,
        supportingText =
            when (vinValidation) {
                VinValidation.INVALID_ISO_17_CHARS -> ({ Text(stringResource(R.string.id_error_vin_iso17)) })
                VinValidation.NON_STANDARD_CHASSIS -> ({ Text(stringResource(R.string.id_hint_vin_nonstandard)) })
                else -> null
            },
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.licensePlate,
        onValueChange = { onChange(f.copy(licensePlate = it.uppercase(Locale.US))) },
        label = { Text(stringResource(R.string.id_field_license_plate)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.vehicleYear,
        onValueChange = { input -> onChange(f.copy(vehicleYear = input.filter { it.isDigit() }.take(4))) },
        label = { Text(stringResource(R.string.id_field_vehicle_year)) },
        singleLine = true,
        isError = !yearValid,
        supportingText = if (!yearValid) ({ Text(stringResource(R.string.id_error_vehicle_year)) }) else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = f.vehicleMakeModel,
        onValueChange = { onChange(f.copy(vehicleMakeModel = it)) },
        label = { Text(stringResource(R.string.id_field_vehicle_make_model)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_effective_date),
        isoDate = f.effectiveDate,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_EFFECTIVE, f.effectiveDate) },
    )
    StructuredDateField(
        label = stringResource(R.string.id_field_expiry_date),
        isoDate = f.expiryDate,
        onPickDate = { onPickDate(IdentityPickerKeys.DATE_EXPIRY, f.expiryDate) },
    )
}

@Composable
private fun OrgIdEditorInputs(
    f: IdentityFields.OrgId,
    onChange: (IdentityFields.OrgId) -> Unit,
    onPickDate: (String, String) -> Unit,
) {
    val selectedFormat =
        WalletBarcodeFormat.fromStorageCode(
            f.barcodeFormat.ifBlank { WalletBarcodeFormat.QR.storageCode },
        )
    StructuredDropdownField(
        label = stringResource(R.string.id_field_document_kind),
        selected = f.kind,
        options = OrgIdKind.entries,
        optionLabel = { stringResource(IdentityTypeLabels.orgIdKindRes(it)) },
        onSelect = { onChange(f.copy(kind = it)) },
    )
    OutlinedTextField(
        value = f.organizationName,
        onValueChange = { onChange(f.copy(organizationName = it)) },
        label = { Text(stringResource(R.string.id_field_organization)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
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
    OutlinedTextField(
        value = f.departmentOrRole,
        onValueChange = { onChange(f.copy(departmentOrRole = it)) },
        label = { Text(stringResource(R.string.id_field_department_role)) },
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
    OutlinedTextField(
        value = f.barcodeValue,
        onValueChange = { onChange(f.copy(barcodeValue = it, barcodeFormat = selectedFormat.storageCode)) },
        label = { Text(stringResource(R.string.id_field_barcode_value)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    DetailSection(title = stringResource(R.string.loyalty_field_format)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(WalletBarcodeFormat.entries, key = { it.name }) { fmt ->
                val selected = fmt == selectedFormat
                FilterChip(
                    selected = selected,
                    onClick = { onChange(f.copy(barcodeFormat = fmt.storageCode)) },
                    leadingIcon = if (selected) ({ IconCheck() }) else null,
                    label = { Text(fmt.displayName) },
                )
            }
        }
    }
}
