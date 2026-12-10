package com.vayunmathur.emergency.ui

import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.emergency.R
import com.vayunmathur.emergency.data.BLOOD_TYPE_OPTIONS
import com.vayunmathur.emergency.data.ORGAN_DONOR_NO
import com.vayunmathur.emergency.data.ORGAN_DONOR_YES
import com.vayunmathur.emergency.platform.EmergencyActions
import com.vayunmathur.emergency.platform.EmergencyUiState
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSelectRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/** The editor: picked identity, medical fields, a Health Connect prompt, contacts add/remove. */
@Composable
fun EditInfoScreen(
    state: EmergencyUiState,
    actions: EmergencyActions,
    onPickContact: () -> Unit,
    onPickOwner: () -> Unit = {},
    onConnectHealth: () -> Unit = {},
) {
    // Local copies so selection changes do not wait for a repository round-trip; saved on
    // each change (SharedPreferences writes are cheap) so leaving mid-edit loses nothing.
    var bloodType by remember(state.info.bloodType) { mutableStateOf(state.info.bloodType) }
    var organDonor by remember(state.info.organDonor) { mutableStateOf(state.info.organDonor) }

    LazyListScaffold(
        title = stringResource(R.string.app_name),
        horizontalPadding = 0.dp,
        isRefreshing = state.loading,
    ) {
        item {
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
                    ErrorRow(
                        text = stringResource(R.string.fail_pick_owner),
                        onDismiss = actions::clearOwnerPickFailed,
                    )
                }
            }
        }

        item {
            val unknownLabel = stringResource(R.string.organ_donor_unknown)
            val donorYes = stringResource(R.string.organ_donor_yes)
            val donorNo = stringResource(R.string.organ_donor_no)
            val bloodOptions = remember(bloodType) {
                dropdownOptions(bloodType, BLOOD_TYPE_OPTIONS)
            }
            val donorOptions = remember(organDonor) {
                dropdownOptions(organDonor, listOf(ORGAN_DONOR_YES, ORGAN_DONOR_NO))
            }
            SettingsSection(title = stringResource(R.string.section_medical_info)) {
                SettingsSelectRow(
                    title = stringResource(R.string.field_blood_type),
                    selected = bloodType,
                    options = bloodOptions,
                    label = { it.ifBlank { unknownLabel } },
                    onSelect = {
                        bloodType = it
                        actions.saveMedicalInfo(it, organDonor)
                    },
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
                    onSelect = {
                        organDonor = it
                        actions.saveMedicalInfo(bloodType, it)
                    },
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

        item {
            SettingsSection(title = stringResource(R.string.section_emergency_contacts)) {
                if (!state.hasContactsAccess) {
                    SettingsRow(
                        title = stringResource(R.string.contacts_permission_title),
                        supportingText = stringResource(R.string.contacts_permission_hint),
                        onClick = onPickContact,
                    )
                } else if (state.loading) {
                    // Contacts loading is shown by the scaffold refresh indicator; a disabled text row holds the section.
                    SettingsRow(
                        title = stringResource(R.string.contacts_loading),
                        enabled = false,
                    )
                } else {
                    SettingsRow(
                        title = stringResource(R.string.add_emergency_contact),
                        onClick = onPickContact,
                    )
                }
                if (state.addFailed) {
                    ErrorRow(
                        text = stringResource(R.string.fail_add_contact),
                        onDismiss = actions::clearAddFailed,
                    )
                }
            }
        }

        for (contact in state.info.contacts) {
            item(key = contact.phoneUri.toString()) {
                val title = contact.displayName.ifBlank { contact.phoneNumber }
                val supporting = if (contact.displayName.isBlank()) {
                    contact.phoneType.ifBlank { null }
                } else {
                    contactSubtitle(contact.phoneType, contact.phoneNumber)
                }
                SettingsRow(
                    title = title,
                    supportingText = supporting,
                    trailingContent = {
                        TextButton(onClick = { actions.removeContact(contact.phoneUri) }) {
                            Text(stringResource(R.string.remove_contact))
                        }
                    },
                )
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
private fun ErrorRow(text: String, onDismiss: () -> Unit) {
    ListItem(
        headlineContent = {
            Text(
                text = text,
                color = MaterialTheme.colorScheme.error,
            )
        },
        trailingContent = { IconClose() },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onDismiss),
    )
}

/** Keeps a legacy free-text value outside [options] so dropdowns never silently drop stored data. */
private fun dropdownOptions(value: String, options: List<String>): List<String> =
    if (value.isBlank() || value in options) {
        listOf("") + options
    } else {
        listOf("") + options + value
    }

private fun contactSubtitle(type: String, number: String): String =
    if (type.isBlank()) number else "$type · $number"
