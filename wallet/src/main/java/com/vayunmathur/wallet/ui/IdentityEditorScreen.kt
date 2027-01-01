package com.vayunmathur.wallet.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.IconAddPhoto
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.ResultEffect
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.IdentityDocument
import com.vayunmathur.wallet.domain.IdentityCodec
import com.vayunmathur.wallet.domain.IdentityDocumentType
import com.vayunmathur.wallet.domain.IdentityFields
import com.vayunmathur.wallet.domain.IdentityRules
import com.vayunmathur.wallet.domain.VinValidation
import com.vayunmathur.wallet.platform.IdentityDocumentDraft

/** Callbacks for [IdentityEditorScreen]. */
data class IdentityEditorActions(
    val onNavigateBack: () -> Unit,
    val onSave: (IdentityDocumentDraft) -> Unit,
    val onPickDate: ((String, String) -> Unit)? = null,
    val onPickCountry: ((String, String) -> Unit)? = null,
    val onImportPhoto: (Uri, (String?) -> Unit) -> Unit = { _, _ -> },
    val onScanDriversLicense: (() -> Unit)? = null,
)

/**
 * Strictly structured editor for all 9 [IdentityDocumentType]s.
 * Zero arbitrary key/value lists: every date uses `Route.WalletDatePickerDialog`, every country
 * uses `Route.CountryPickerDialog`, and photos copy strictly into app-private storage.
 */
@Composable
fun IdentityEditorScreen(
    existingDocument: IdentityDocument?,
    documentType: IdentityDocumentType,
    actions: IdentityEditorActions,
    prefillFields: IdentityFields? = null,
) {
    val startKey = existingDocument?.id ?: "${documentType.name}:${prefillFields != null}"
    var fieldsJson by rememberSaveable(startKey) {
        val initial =
            existingDocument?.fieldsJson?.takeIf { it.isNotBlank() }
                ?: IdentityCodec.encode(prefillFields ?: IdentityCodec.defaultFields(documentType))
        mutableStateOf(initial)
    }
    var frontPhotoName by rememberSaveable(startKey) { mutableStateOf(existingDocument?.frontPhotoFileName.orEmpty()) }
    var backPhotoName by rememberSaveable(startKey) { mutableStateOf(existingDocument?.backPhotoFileName.orEmpty()) }
    var notes by rememberSaveable(startKey) { mutableStateOf(existingDocument?.notes.orEmpty()) }

    val fields =
        remember(fieldsJson, documentType) {
            IdentityCodec.decode(fieldsJson) ?: IdentityCodec.defaultFields(documentType)
        }
    val updateFields: (IdentityFields) -> Unit = { next -> fieldsJson = IdentityCodec.encode(next) }

    if (actions.onPickDate != null) {
        ResultEffect<String>(
            IdentityPickerKeys.DATE_DOB,
        ) { iso -> updateFields(applyDateField(fields, IdentityPickerKeys.DATE_DOB, iso)) }
        ResultEffect<String>(
            IdentityPickerKeys.DATE_ISSUE,
        ) { iso -> updateFields(applyDateField(fields, IdentityPickerKeys.DATE_ISSUE, iso)) }
        ResultEffect<String>(
            IdentityPickerKeys.DATE_EXPIRY,
        ) { iso -> updateFields(applyDateField(fields, IdentityPickerKeys.DATE_EXPIRY, iso)) }
        ResultEffect<String>(
            IdentityPickerKeys.DATE_VALID_FROM,
        ) { iso -> updateFields(applyDateField(fields, IdentityPickerKeys.DATE_VALID_FROM, iso)) }
        ResultEffect<String>(
            IdentityPickerKeys.DATE_EFFECTIVE,
        ) { iso -> updateFields(applyDateField(fields, IdentityPickerKeys.DATE_EFFECTIVE, iso)) }
    }
    if (actions.onPickCountry != null) {
        ResultEffect<String>(
            IdentityPickerKeys.COUNTRY_PRIMARY,
        ) { code -> updateFields(applyCountryField(fields, false, code)) }
        ResultEffect<String>(
            IdentityPickerKeys.COUNTRY_NATIONALITY,
        ) { code -> updateFields(applyCountryField(fields, true, code)) }
    }

    val frontPhotoPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) actions.onImportPhoto(uri) { name -> if (name != null) frontPhotoName = name }
        }
    val backPhotoPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) actions.onImportPhoto(uri) { name -> if (name != null) backPhotoName = name }
        }

    val typeLabel = stringResource(IdentityTypeLabels.documentTypeRes(documentType))
    val title =
        if (existingDocument == null) {
            stringResource(R.string.identity_editor_new_title, typeLabel)
        } else {
            stringResource(R.string.identity_editor_edit_title, typeLabel)
        }
    val canSave = remember(fields) { canSaveIdentityFields(fields) }

    DetailScaffold(title = title, onNavigateBack = actions.onNavigateBack) {
        val pickDate: (String, String) -> Unit = { k, iso -> actions.onPickDate?.invoke(k, iso) }
        val pickCountry: (String, String) -> Unit = { k, code -> actions.onPickCountry?.invoke(k, code) }
        when (fields) {
            is IdentityFields.Passport,
            is IdentityFields.DriversLicense,
            is IdentityFields.NationalId,
            ->
                IdentityEditorTypeFieldsA(
                    fields = fields,
                    onChange = updateFields,
                    onPickDate = pickDate,
                    onPickCountry = pickCountry,
                    onScanDriversLicense = actions.onScanDriversLicense,
                )
            is IdentityFields.VisaResidence,
            is IdentityFields.TrustedTraveler,
            is IdentityFields.TaxSocialId,
            ->
                IdentityEditorTypeFieldsB(
                    fields = fields,
                    onChange = updateFields,
                    onPickDate = pickDate,
                    onPickCountry = pickCountry,
                )
            is IdentityFields.HealthInsurance,
            is IdentityFields.VehicleInsuranceReg,
            is IdentityFields.OrgId,
            ->
                IdentityEditorTypeFieldsC(
                    fields = fields,
                    onChange = updateFields,
                    onPickDate = pickDate,
                )
        }
        if (documentType.supportsFrontPhoto || documentType.supportsBackPhoto) {
            PrivatePhotosAttachSection(
                supportsFront = documentType.supportsFrontPhoto,
                supportsBack = documentType.supportsBackPhoto,
                hasFront = frontPhotoName.isNotBlank(),
                hasBack = backPhotoName.isNotBlank(),
                onAttachFront = { frontPhotoPicker.launch("image/*") },
                onRemoveFront = { frontPhotoName = "" },
                onAttachBack = { backPhotoPicker.launch("image/*") },
                onRemoveBack = { backPhotoName = "" },
            )
        }
        OutlinedTextField(
            value = notes,
            onValueChange = { notes = it },
            label = { Text(stringResource(R.string.loyalty_field_notes)) },
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                actions.onSave(
                    IdentityDocumentDraft(
                        existingId = existingDocument?.id,
                        fields = fields,
                        frontPhotoFileName = frontPhotoName,
                        backPhotoFileName = backPhotoName,
                        notes = notes,
                    ),
                )
            },
            enabled = canSave,
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
        ) {
            Text(stringResource(R.string.wallet_save))
        }
    }
}

@Composable
private fun PrivatePhotosAttachSection(
    supportsFront: Boolean,
    supportsBack: Boolean,
    hasFront: Boolean,
    hasBack: Boolean,
    onAttachFront: () -> Unit,
    onRemoveFront: () -> Unit,
    onAttachBack: () -> Unit,
    onRemoveBack: () -> Unit,
) {
    DetailSection(title = stringResource(R.string.id_photos_section)) {
        if (supportsFront) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onAttachFront, modifier = Modifier.weight(1f)) {
                    IconAddPhoto()
                    Text(stringResource(R.string.id_photo_attach_front))
                }
                if (hasFront) {
                    TextButton(onClick = onRemoveFront) { Text(stringResource(R.string.id_photo_remove)) }
                }
            }
        }
        if (supportsBack) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onAttachBack, modifier = Modifier.weight(1f)) {
                    IconAddPhoto()
                    Text(stringResource(R.string.id_photo_attach_back))
                }
                if (hasBack) {
                    TextButton(onClick = onRemoveBack) { Text(stringResource(R.string.id_photo_remove)) }
                }
            }
        }
    }
}

private fun canSaveIdentityFields(fields: IdentityFields): Boolean {
    if (fields is IdentityFields.VehicleInsuranceReg) {
        if (IdentityRules.validateVin(fields.vinOrChassis) == VinValidation.INVALID_ISO_17_CHARS) return false
        if (!IdentityRules.isValidVehicleYear(fields.vehicleYear)) return false
    }
    return IdentityRules.summaryTitle(fields).isNotBlank() ||
        IdentityRules.primaryMaskedNumber(fields).isNotBlank()
}

private fun applyDateField(
    fields: IdentityFields,
    key: String,
    iso: String,
): IdentityFields =
    when (fields) {
        is IdentityFields.Passport ->
            when (key) {
                IdentityPickerKeys.DATE_DOB -> fields.copy(dateOfBirth = iso)
                IdentityPickerKeys.DATE_ISSUE -> fields.copy(issueDate = iso)
                IdentityPickerKeys.DATE_EXPIRY -> fields.copy(expiryDate = iso)
                else -> fields
            }
        is IdentityFields.DriversLicense ->
            when (key) {
                IdentityPickerKeys.DATE_DOB -> fields.copy(dateOfBirth = iso)
                IdentityPickerKeys.DATE_ISSUE -> fields.copy(issueDate = iso)
                IdentityPickerKeys.DATE_EXPIRY -> fields.copy(expiryDate = iso)
                else -> fields
            }
        is IdentityFields.NationalId ->
            when (key) {
                IdentityPickerKeys.DATE_DOB -> fields.copy(dateOfBirth = iso)
                IdentityPickerKeys.DATE_ISSUE -> fields.copy(issueDate = iso)
                IdentityPickerKeys.DATE_EXPIRY -> fields.copy(expiryDate = iso)
                else -> fields
            }
        is IdentityFields.VisaResidence ->
            when (key) {
                IdentityPickerKeys.DATE_VALID_FROM -> fields.copy(validFrom = iso)
                IdentityPickerKeys.DATE_EXPIRY -> fields.copy(expiryDate = iso)
                else -> fields
            }
        is IdentityFields.TrustedTraveler ->
            if (key == IdentityPickerKeys.DATE_EXPIRY) fields.copy(expiryDate = iso) else fields
        is IdentityFields.TaxSocialId -> fields
        is IdentityFields.HealthInsurance ->
            when (key) {
                IdentityPickerKeys.DATE_EFFECTIVE -> fields.copy(effectiveDate = iso)
                IdentityPickerKeys.DATE_EXPIRY -> fields.copy(expiryDate = iso)
                else -> fields
            }
        is IdentityFields.VehicleInsuranceReg ->
            when (key) {
                IdentityPickerKeys.DATE_EFFECTIVE -> fields.copy(effectiveDate = iso)
                IdentityPickerKeys.DATE_EXPIRY -> fields.copy(expiryDate = iso)
                else -> fields
            }
        is IdentityFields.OrgId ->
            when (key) {
                IdentityPickerKeys.DATE_ISSUE -> fields.copy(issueDate = iso)
                IdentityPickerKeys.DATE_EXPIRY -> fields.copy(expiryDate = iso)
                else -> fields
            }
    }

private fun applyCountryField(
    fields: IdentityFields,
    isNationality: Boolean,
    code: String,
): IdentityFields =
    when (fields) {
        is IdentityFields.Passport ->
            if (isNationality) fields.copy(nationalityCode = code) else fields.copy(issuingCountryCode = code)
        is IdentityFields.DriversLicense -> fields.copy(issuingCountryCode = code)
        is IdentityFields.NationalId -> fields.copy(issuingCountryCode = code)
        is IdentityFields.VisaResidence -> fields.copy(issuingCountryCode = code)
        is IdentityFields.TrustedTraveler -> fields.copy(issuingCountryCode = code)
        is IdentityFields.TaxSocialId -> fields.copy(countryCode = code)
        else -> fields
    }
