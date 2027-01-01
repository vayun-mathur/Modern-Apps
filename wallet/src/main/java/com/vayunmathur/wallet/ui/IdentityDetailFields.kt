package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.IdentityFields
import com.vayunmathur.wallet.domain.IsoCountries
import com.vayunmathur.wallet.domain.PersonSex

/**
 * Renders strictly typed detail rows for all 9 [IdentityFields] subtypes.
 * Sensitive document numbers render through [MaskedFieldRow] (masked by default with
 * Reveal toggle + one-tap Copy).
 */
@Composable
fun IdentityDetailFields(
    fields: IdentityFields,
    onCopyValue: (String, String) -> Unit,
) {
    DetailSection(title = stringResource(R.string.pass_details)) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                when (fields) {
                    is IdentityFields.Passport -> PassportDetailRows(fields, onCopyValue)
                    is IdentityFields.DriversLicense -> DriversLicenseDetailRows(fields, onCopyValue)
                    is IdentityFields.NationalId -> NationalIdDetailRows(fields, onCopyValue)
                    is IdentityFields.VisaResidence -> VisaResidenceDetailRows(fields, onCopyValue)
                    is IdentityFields.TrustedTraveler -> TrustedTravelerDetailRows(fields, onCopyValue)
                    is IdentityFields.TaxSocialId -> TaxSocialDetailRows(fields, onCopyValue)
                    is IdentityFields.HealthInsurance -> HealthInsuranceDetailRows(fields, onCopyValue)
                    is IdentityFields.VehicleInsuranceReg -> VehicleDetailRows(fields, onCopyValue)
                    is IdentityFields.OrgId -> OrgIdDetailRows(fields, onCopyValue)
                }
            }
        }
    }
    if (fields is IdentityFields.OrgId && fields.barcodeValue.isNotBlank()) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                PassBarcode(format = fields.barcodeFormat, message = fields.barcodeValue)
            }
        }
    }
}

@Composable
private fun PassportDetailRows(
    f: IdentityFields.Passport,
    onCopy: (String, String) -> Unit,
) {
    PlainFieldRow(stringResource(R.string.id_field_full_name), f.fullName, onCopy)
    MaskedFieldRow(stringResource(R.string.id_field_passport_number), f.passportNumber, onCopy)
    PlainFieldRow(
        stringResource(R.string.id_field_issuing_country),
        IsoCountries.displayName(f.issuingCountryCode),
        onCopy,
    )
    PlainFieldRow(stringResource(R.string.id_field_nationality), IsoCountries.displayName(f.nationalityCode), onCopy)
    PlainFieldRow(stringResource(R.string.id_field_dob), f.dateOfBirth, onCopy)
    if (f.sex != PersonSex.UNSPECIFIED) {
        PlainFieldRow(stringResource(R.string.id_field_sex), stringResource(IdentityTypeLabels.sexRes(f.sex)), onCopy)
    }
    PlainFieldRow(stringResource(R.string.id_field_issue_date), f.issueDate, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_expiry_date), f.expiryDate, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_place_of_birth), f.placeOfBirth, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_issuing_authority), f.issuingAuthority, onCopy)
    MaskedFieldRow(stringResource(R.string.id_field_mrz_line1), f.mrzLine1, onCopy)
    MaskedFieldRow(stringResource(R.string.id_field_mrz_line2), f.mrzLine2, onCopy)
}

@Composable
private fun DriversLicenseDetailRows(
    f: IdentityFields.DriversLicense,
    onCopy: (String, String) -> Unit,
) {
    PlainFieldRow(stringResource(R.string.id_field_full_name), f.fullName, onCopy)
    MaskedFieldRow(stringResource(R.string.id_field_license_number), f.licenseNumber, onCopy)
    PlainFieldRow(
        stringResource(R.string.id_field_issuing_country),
        IsoCountries.displayName(f.issuingCountryCode),
        onCopy,
    )
    PlainFieldRow(stringResource(R.string.id_field_region_state), f.regionOrState, onCopy)
    PlainFieldRow(
        stringResource(R.string.id_field_license_class),
        stringResource(IdentityTypeLabels.driversLicenseClassRes(f.licenseClass)),
        onCopy,
    )
    PlainFieldRow(stringResource(R.string.id_field_dob), f.dateOfBirth, onCopy)
    if (f.sex != PersonSex.UNSPECIFIED) {
        PlainFieldRow(stringResource(R.string.id_field_sex), stringResource(IdentityTypeLabels.sexRes(f.sex)), onCopy)
    }
    PlainFieldRow(stringResource(R.string.id_field_address), f.address, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_endorsements), f.endorsements, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_restrictions), f.restrictions, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_issue_date), f.issueDate, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_expiry_date), f.expiryDate, onCopy)
}

@Composable
private fun NationalIdDetailRows(
    f: IdentityFields.NationalId,
    onCopy: (String, String) -> Unit,
) {
    PlainFieldRow(stringResource(R.string.id_field_full_name), f.fullName, onCopy)
    MaskedFieldRow(stringResource(R.string.id_field_id_number), f.idNumber, onCopy)
    PlainFieldRow(
        stringResource(R.string.id_field_issuing_country),
        IsoCountries.displayName(f.issuingCountryCode),
        onCopy,
    )
    PlainFieldRow(stringResource(R.string.id_field_dob), f.dateOfBirth, onCopy)
    if (f.sex != PersonSex.UNSPECIFIED) {
        PlainFieldRow(stringResource(R.string.id_field_sex), stringResource(IdentityTypeLabels.sexRes(f.sex)), onCopy)
    }
    PlainFieldRow(stringResource(R.string.id_field_issue_date), f.issueDate, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_expiry_date), f.expiryDate, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_issuing_authority), f.issuingAuthority, onCopy)
    MaskedFieldRow(stringResource(R.string.id_field_mrz_line1), f.mrzLine1, onCopy)
    MaskedFieldRow(stringResource(R.string.id_field_mrz_line2), f.mrzLine2, onCopy)
    MaskedFieldRow(stringResource(R.string.id_field_mrz_line3), f.mrzLine3, onCopy)
}

@Composable
private fun VisaResidenceDetailRows(
    f: IdentityFields.VisaResidence,
    onCopy: (String, String) -> Unit,
) {
    PlainFieldRow(
        stringResource(R.string.id_field_document_kind),
        stringResource(IdentityTypeLabels.visaKindRes(f.kind)),
        onCopy,
    )
    PlainFieldRow(stringResource(R.string.id_field_full_name), f.fullName, onCopy)
    MaskedFieldRow(stringResource(R.string.id_field_document_number), f.documentNumber, onCopy)
    PlainFieldRow(
        stringResource(R.string.id_field_issuing_country),
        IsoCountries.displayName(f.issuingCountryCode),
        onCopy,
    )
    PlainFieldRow(
        stringResource(R.string.id_field_entries),
        stringResource(IdentityTypeLabels.visaEntriesRes(f.entries)),
        onCopy,
    )
    PlainFieldRow(stringResource(R.string.id_field_valid_from), f.validFrom, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_expiry_date), f.expiryDate, onCopy)
}

@Composable
private fun TrustedTravelerDetailRows(
    f: IdentityFields.TrustedTraveler,
    onCopy: (String, String) -> Unit,
) {
    PlainFieldRow(
        stringResource(R.string.id_field_program),
        stringResource(IdentityTypeLabels.trustedTravelerRes(f.program)),
        onCopy,
    )
    PlainFieldRow(stringResource(R.string.id_field_full_name), f.fullName, onCopy)
    MaskedFieldRow(stringResource(R.string.id_field_traveler_number), f.travelerNumber, onCopy)
    PlainFieldRow(
        stringResource(R.string.id_field_issuing_country),
        IsoCountries.displayName(f.issuingCountryCode),
        onCopy,
    )
    PlainFieldRow(stringResource(R.string.id_field_expiry_date), f.expiryDate, onCopy)
}

@Composable
private fun TaxSocialDetailRows(
    f: IdentityFields.TaxSocialId,
    onCopy: (String, String) -> Unit,
) {
    PlainFieldRow(
        stringResource(R.string.id_field_document_kind),
        stringResource(IdentityTypeLabels.taxSocialKindRes(f.kind)),
        onCopy,
    )
    PlainFieldRow(stringResource(R.string.id_field_country), IsoCountries.displayName(f.countryCode), onCopy)
    PlainFieldRow(stringResource(R.string.id_field_full_name), f.fullName, onCopy)
    MaskedFieldRow(stringResource(R.string.id_field_id_number), f.idNumber, onCopy)
}

@Composable
private fun HealthInsuranceDetailRows(
    f: IdentityFields.HealthInsurance,
    onCopy: (String, String) -> Unit,
) {
    PlainFieldRow(
        stringResource(R.string.id_field_coverage_kind),
        stringResource(IdentityTypeLabels.healthCoverageRes(f.coverageKind)),
        onCopy,
    )
    PlainFieldRow(stringResource(R.string.id_field_insurer), f.insurerName, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_plan_name), f.planName, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_policyholder), f.policyholderName, onCopy)
    MaskedFieldRow(stringResource(R.string.id_field_member_id), f.memberId, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_group_number), f.groupNumber, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_rx_bin), f.rxBin, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_rx_pcn), f.rxPcn, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_rx_group), f.rxGroup, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_support_phone), f.supportPhone, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_effective_date), f.effectiveDate, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_expiry_date), f.expiryDate, onCopy)
}

@Composable
private fun VehicleDetailRows(
    f: IdentityFields.VehicleInsuranceReg,
    onCopy: (String, String) -> Unit,
) {
    PlainFieldRow(
        stringResource(R.string.id_field_document_kind),
        stringResource(IdentityTypeLabels.vehicleDocKindRes(f.kind)),
        onCopy,
    )
    PlainFieldRow(stringResource(R.string.id_field_insurer_agency), f.insurerOrAgency, onCopy)
    MaskedFieldRow(stringResource(R.string.id_field_policy_reg_number), f.policyOrRegNumber, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_vin_chassis), f.vinOrChassis, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_license_plate), f.licensePlate, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_vehicle_year), f.vehicleYear, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_vehicle_make_model), f.vehicleMakeModel, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_effective_date), f.effectiveDate, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_expiry_date), f.expiryDate, onCopy)
}

@Composable
private fun OrgIdDetailRows(
    f: IdentityFields.OrgId,
    onCopy: (String, String) -> Unit,
) {
    PlainFieldRow(
        stringResource(R.string.id_field_document_kind),
        stringResource(IdentityTypeLabels.orgIdKindRes(f.kind)),
        onCopy,
    )
    PlainFieldRow(stringResource(R.string.id_field_organization), f.organizationName, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_full_name), f.fullName, onCopy)
    MaskedFieldRow(stringResource(R.string.id_field_id_number), f.idNumber, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_department_role), f.departmentOrRole, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_issue_date), f.issueDate, onCopy)
    PlainFieldRow(stringResource(R.string.id_field_expiry_date), f.expiryDate, onCopy)
}

@Composable
private fun PlainFieldRow(
    label: String,
    value: String,
    onCopy: (String, String) -> Unit,
) {
    if (value.isBlank()) return
    val copyDesc = stringResource(R.string.pass_copy_field, label)
    ListItem(
        headlineContent = { Text(value) },
        supportingContent = { Text(label) },
        trailingContent = {
            IconButton(
                onClick = { onCopy(label, value) },
                modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = copyDesc },
            ) { IconCopy(Modifier.size(18.dp)) }
        },
    )
}
