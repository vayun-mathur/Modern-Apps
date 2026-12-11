package com.vayunmathur.emergency.ui

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.emergency.R
import com.vayunmathur.emergency.data.EmergencyContact
import com.vayunmathur.emergency.platform.EmergencyUiState
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/** Emergency contacts editor section: permission/add controls, failure banner, and optional rows. */
@Composable
fun EmergencyContactEditorSection(
    state: EmergencyUiState,
    onPickContact: () -> Unit,
    onRemoveContact: (Uri) -> Unit,
    onDismissError: () -> Unit,
    includeContacts: Boolean = true,
) {
    Column {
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
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            } else {
                SettingsRow(
                    title = stringResource(R.string.add_emergency_contact),
                    onClick = onPickContact,
                )
            }
            if (state.addFailed) {
                EditErrorRow(
                    text = stringResource(R.string.fail_add_contact),
                    onDismiss = onDismissError,
                )
            }
        }
        if (includeContacts) {
            for (contact in state.info.contacts) {
                EmergencyContactItemRow(
                    contact = contact,
                    onRemove = { onRemoveContact(contact.phoneUri) },
                )
            }
        }
    }
}

@Composable
internal fun EmergencyContactItemRow(
    contact: EmergencyContact,
    onRemove: () -> Unit,
) {
    val title = contact.displayName.ifBlank { contact.phoneNumber }
    val supporting =
        if (contact.displayName.isBlank()) {
            contact.phoneType.ifBlank { null }
        } else {
            contactSubtitle(contact.phoneType, contact.phoneNumber)
        }
    val removeDescription = stringResource(R.string.remove_contact_description, title)
    SettingsRow(
        title = title,
        supportingText = supporting,
        trailingContent = {
            TextButton(
                onClick = onRemove,
                modifier =
                    Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = removeDescription },
            ) {
                Text(stringResource(R.string.remove_contact))
            }
        },
    )
}

private fun contactSubtitle(
    type: String,
    number: String,
): String = if (type.isBlank()) number else "$type · $number"
