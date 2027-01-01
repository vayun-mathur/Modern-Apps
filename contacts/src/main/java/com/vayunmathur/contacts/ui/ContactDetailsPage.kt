package com.vayunmathur.contacts.ui
// DIALOG LOCAL EXCEPTION: MoveDialogHost is a two-step account-picker plus transfer-result flow over ViewModel account/contact flows, with a transferred-then-pop-detail side effect; it needs a result-registry contract before it can be a dialog route

import android.media.RingtoneManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.platform.ContactAccount
import com.vayunmathur.contacts.platform.ContactDetailsUiState
import com.vayunmathur.contacts.platform.ContactPlatforms
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.ContactsActions
import com.vayunmathur.contacts.platform.PackageUtils
import com.vayunmathur.contacts.platform.contactFlow
import com.vayunmathur.contacts.ui.dialogs.MoveDialogHost
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ringtonePickerIntent
import com.vayunmathur.library.ui.ringtonePickerResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Binds [ContactViewModel] to the stateless [ContactDetailsScreen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactDetailsPage(
    viewModel: ContactViewModel,
    contactId: Long,
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    onDelete: () -> Unit,
    showBackButton: Boolean = true,
) {
    val context = LocalContext.current
    val contactsList by viewModel.contacts.collectAsStateWithLifecycle()
    val hasLoadedContacts by viewModel.hasLoadedContacts.collectAsStateWithLifecycle()
    val contactFromFlow by remember(contactId) {
        viewModel.contactFlow(contactId)
    }.collectAsStateWithLifecycle(initialValue = null)
    val needsProviderLookup =
        contactId > 0L && (contactFromFlow == null || contactFromFlow?.hasFullDetails == false)
    val contactFromProvider by produceState<Contact?>(
        initialValue = null,
        contactId,
        contactsList.size,
        needsProviderLookup,
    ) {
        value =
            if (needsProviderLookup) {
                withContext(Dispatchers.IO) {
                    val cached = viewModel.getContact(contactId)
                    if (cached != null && cached.hasFullDetails) {
                        cached
                    } else {
                        Contact.getContact(context, contactId) ?: cached
                    }
                }
            } else {
                null
            }
    }
    val contact =
        when {
            contactFromFlow?.hasFullDetails == true -> contactFromFlow
            contactFromProvider != null -> contactFromProvider
            else -> contactFromFlow
        }

    if (contact == null) {
        val isLoading = !hasLoadedContacts && contactsList.isEmpty()
        AppScaffold(
            title = "",
            isRefreshing = isLoading,
            onNavigateBack = if (showBackButton) onBack else null,
        ) { padding ->
            if (isLoading) {
                Box(modifier = Modifier.fillMaxSize().padding(padding))
            } else {
                EmptyState(
                    title = stringResource(R.string.contact_not_found),
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
        return
    }

    val platforms by produceState(ContactPlatforms(), contactId, contact.details) {
        value = withContext(Dispatchers.IO) { PackageUtils.getContactPlatforms(context, contactId) }
    }
    val isGoogleMeetInstalled by produceState(false) {
        value = withContext(Dispatchers.IO) { PackageUtils.isGoogleMeetInstalled(context) }
    }
    val authenticatorLabels by produceState(emptyMap<String, String>()) {
        value = withContext(Dispatchers.IO) { PackageUtils.getAuthenticatorLabels(context) }
    }
    val linkedAccounts by produceState(
        emptyList<ContactAccount>(),
        contactId,
        contact.accountName,
        contact.accountType,
    ) {
        value = withContext(Dispatchers.IO) { PackageUtils.getAggregateAccounts(context, contactId) }
    }
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val simAccountLabels by viewModel.simAccountLabels.collectAsStateWithLifecycle()

    val scope = rememberCoroutineScope()

    val shareContactLabel = stringResource(R.string.share_contact)
    val ringtonePickerTitle = stringResource(R.string.select_ringtone)
    val ringtoneLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == android.app.Activity.RESULT_OK) {
                viewModel.saveContact(contact.copy(customRingtone = ringtonePickerResult(result.data)))
            }
        }

    var moveContactIds by rememberSaveable(contactId) { mutableStateOf<List<Long>?>(null) }

    moveContactIds?.let { ids ->
        MoveDialogHost(
            viewModel = viewModel,
            contactIds = ids,
            onDismiss = { moveContactIds = null },
            // The moved contact no longer exists: pop before the re-sync
            // flips this page to "contact not found".
            onTransferred = onBack,
        )
    }

    ContactDetailsScreen(
        state =
            ContactDetailsUiState(
                contact = contact,
                groups = groups,
                platforms = platforms,
                isGoogleMeetInstalled = isGoogleMeetInstalled,
                accountLabels = simAccountLabels,
                authenticatorLabels = authenticatorLabels,
                linkedAccounts = linkedAccounts,
            ),
        actions =
            object : ContactsActions by viewModel {
                override fun closeContact() = onBack()

                override fun editContact(contactId: Long) = onEdit(contactId)

                override fun confirmDeleteContact(contact: Contact) = onDelete()

                override fun moveContacts(contactIds: List<Long>) {
                    moveContactIds = contactIds
                }

                override fun shareContacts(
                    contacts: List<Contact>,
                    filename: String,
                ) {
                    shareContactsAsVcf(
                        scope,
                        context,
                        contacts,
                        filename,
                        shareContactLabel,
                        groups.associate { it.id to it.name },
                    )
                }

                override fun pickRingtone(contact: Contact) {
                    ringtoneLauncher.launch(
                        ringtonePickerIntent(
                            contact.customRingtone,
                            RingtoneManager.TYPE_RINGTONE,
                            ringtonePickerTitle,
                        ),
                    )
                }
            },
        showBackButton = showBackButton,
    )
}
