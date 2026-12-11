package com.vayunmathur.emergency.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.emergency.R
import com.vayunmathur.emergency.data.BLOOD_TYPE_OPTIONS
import com.vayunmathur.emergency.data.ORGAN_DONOR_NO
import com.vayunmathur.emergency.data.ORGAN_DONOR_YES
import com.vayunmathur.emergency.platform.EmergencyActions
import com.vayunmathur.emergency.platform.EmergencyUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSelectRow
import com.vayunmathur.library.ui.isExpandedWidth

private val WideEditMaxWidth = 1040.dp

/** The editor: picked identity, medical fields, a Health Connect prompt, contacts add/remove. */
@Composable
fun EditInfoScreen(
    state: EmergencyUiState,
    actions: EmergencyActions,
    onPickContact: () -> Unit,
    onPickOwner: () -> Unit = {},
    onConnectHealth: () -> Unit = {},
) {
    // Saved across rotation/process death while matching repository updates on load.
    var bloodType by rememberSaveable(state.info.bloodType) { mutableStateOf(state.info.bloodType) }
    var organDonor by rememberSaveable(state.info.organDonor) { mutableStateOf(state.info.organDonor) }

    if (isExpandedWidth()) {
        AppScaffold(
            title = stringResource(R.string.app_name),
            isRefreshing = state.loading,
        ) { padding ->
            DesktopMaxWidthContainer(
                modifier = Modifier.padding(padding),
                maxWidth = WideEditMaxWidth,
            ) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        OwnerIdentitySection(
                            state = state,
                            onPickOwner = onPickOwner,
                            onDismissError = actions::clearOwnerPickFailed,
                        )
                        MedicalInfoSection(
                            state = state,
                            bloodType = bloodType,
                            organDonor = organDonor,
                            onBloodTypeSelect = {
                                bloodType = it
                                actions.saveMedicalInfo(it, organDonor)
                            },
                            onOrganDonorSelect = {
                                organDonor = it
                                actions.saveMedicalInfo(bloodType, it)
                            },
                            onConnectHealth = onConnectHealth,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        EmergencyContactEditorSection(
                            state = state,
                            onPickContact = onPickContact,
                            onRemoveContact = actions::removeContact,
                            onDismissError = actions::clearAddFailed,
                            includeContacts = true,
                        )
                    }
                }
            }
        }
    } else {
        LazyListScaffold(
            title = stringResource(R.string.app_name),
            horizontalPadding = 0.dp,
            isRefreshing = state.loading,
        ) {
            item {
                CenteredEditSlot {
                    OwnerIdentitySection(
                        state = state,
                        onPickOwner = onPickOwner,
                        onDismissError = actions::clearOwnerPickFailed,
                    )
                }
            }
            item {
                CenteredEditSlot {
                    MedicalInfoSection(
                        state = state,
                        bloodType = bloodType,
                        organDonor = organDonor,
                        onBloodTypeSelect = {
                            bloodType = it
                            actions.saveMedicalInfo(it, organDonor)
                        },
                        onOrganDonorSelect = {
                            organDonor = it
                            actions.saveMedicalInfo(bloodType, it)
                        },
                        onConnectHealth = onConnectHealth,
                    )
                }
            }
            item {
                CenteredEditSlot {
                    EmergencyContactEditorSection(
                        state = state,
                        onPickContact = onPickContact,
                        onRemoveContact = actions::removeContact,
                        onDismissError = actions::clearAddFailed,
                        includeContacts = false,
                    )
                }
            }
            for (contact in state.info.contacts) {
                item(key = contact.phoneUri.toString()) {
                    CenteredEditSlot {
                        EmergencyContactItemRow(
                            contact = contact,
                            onRemove = { actions.removeContact(contact.phoneUri) },
                        )
                    }
                }
            }
        }
    }

    val candidates = state.ownerCandidates
    if (candidates != null) {
        OwnerAddressDialog(
            name = candidates.name,
            addresses = candidates.addresses,
            onConfirm = actions::confirmOwnerAddress,
            onDismiss = actions::dismissOwnerPick,
        )
    }
}

@Composable
private fun CenteredEditSlot(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(modifier = Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun OwnerIdentitySection(
    state: EmergencyUiState,
    onPickOwner: () -> Unit,
    onDismissError: () -> Unit,
) {
    SettingsSection(title = stringResource(R.string.section_owner_identity)) {
        val name = state.info.name
        if (name.isBlank()) {
            SettingsRow(
                title = stringResource(R.string.choose_owner_contact),
                supportingText = stringResource(R.string.owner_identity_empty),
                onClick = onPickOwner,
            )
        } else {
            SettingsRow(
                title = name,
                supportingText = state.info.address.ifBlank { null },
                onClick = onPickOwner,
            )
            SettingsRow(
                title = stringResource(R.string.choose_owner_contact),
                onClick = onPickOwner,
            )
        }
        if (state.ownerPickFailed) {
            EditErrorRow(
                text = stringResource(R.string.fail_pick_owner),
                onDismiss = onDismissError,
            )
        }
    }
}

@Composable
private fun MedicalInfoSection(
    state: EmergencyUiState,
    bloodType: String,
    organDonor: String,
    onBloodTypeSelect: (String) -> Unit,
    onOrganDonorSelect: (String) -> Unit,
    onConnectHealth: () -> Unit,
) {
    val unknownLabel = stringResource(R.string.organ_donor_unknown)
    val donorYes = stringResource(R.string.organ_donor_yes)
    val donorNo = stringResource(R.string.organ_donor_no)
    val bloodOptions =
        remember(bloodType) {
            dropdownOptions(bloodType, BLOOD_TYPE_OPTIONS)
        }
    val donorOptions =
        remember(organDonor) {
            dropdownOptions(organDonor, listOf(ORGAN_DONOR_YES, ORGAN_DONOR_NO))
        }
    SettingsSection(title = stringResource(R.string.section_medical_info)) {
        SettingsSelectRow(
            title = stringResource(R.string.field_blood_type),
            selected = bloodType,
            options = bloodOptions,
            label = { it.ifBlank { unknownLabel } },
            onSelect = onBloodTypeSelect,
        )
        SettingsSelectRow(
            title = stringResource(R.string.field_organ_donor),
            selected = organDonor,
            options = donorOptions,
            label = {
                when (it) {
                    "" -> unknownLabel
                    ORGAN_DONOR_YES -> donorYes
                    ORGAN_DONOR_NO -> donorNo
                    else -> it
                }
            },
            onSelect = onOrganDonorSelect,
        )
        if (state.health.available) {
            if (!state.health.granted) {
                SettingsRow(
                    title = stringResource(R.string.health_connect_connect),
                    supportingText = stringResource(R.string.health_connect_hint),
                    onClick = onConnectHealth,
                )
            } else {
                SettingsRow(
                    title = stringResource(R.string.health_connect_connected),
                    supportingText = stringResource(R.string.health_connect_hint),
                )
            }
        }
    }
}

/** Keeps a legacy free-text value outside [options] so dropdowns never silently drop stored data. */
private fun dropdownOptions(
    value: String,
    options: List<String>,
): List<String> =
    if (value.isBlank() || value in options) {
        listOf("") + options
    } else {
        listOf("") + options + value
    }
