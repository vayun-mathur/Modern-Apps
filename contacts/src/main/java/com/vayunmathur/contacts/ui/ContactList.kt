package com.vayunmathur.contacts.ui
// DIALOG LOCAL EXCEPTION: MoveDialogHost is a two-step account-picker plus transfer-result flow over ViewModel account/contact flows, with a transferred-then-pop-detail side effect; it needs a result-registry contract before it can be a dialog route

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.Route
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.ui.dialogs.MoveDialogHost
import com.vayunmathur.contacts.platform.ContactListUiState
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.ContactsActions
import com.vayunmathur.contacts.platform.refreshOnForeground
import com.vayunmathur.contacts.platform.loadAccounts
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.launch

/** Binds [ContactViewModel] to the stateless [ContactListScreen]. */
@Composable
fun ContactList(
    viewModel: ContactViewModel,
    backStack: NavBackStack<Route>,
    onContactClick: (Contact) -> Unit,
    onAddContactClick: () -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        if (viewModel.hasHydratedContacts.value) {
            viewModel.loadContacts()
            viewModel.loadAccounts()
        }
    }

    // External SIM edits fire no provider/subscription trigger (see
    // refreshOnForeground), so returning to the app re-reads the SIM (#934).
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshOnForeground()
    }

    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val simProfiles by viewModel.simProfiles.collectAsStateWithLifecycle()
    val showAccountLabels by viewModel.showAccountLabels.collectAsStateWithLifecycle()
    val simSlotLabels by viewModel.simSlotLabels.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val sortMode by viewModel.sortMode.collectAsStateWithLifecycle()
    val hasLoadedContacts by viewModel.hasLoadedContacts.collectAsStateWithLifecycle()

    val last = backStack.backStack.lastOrNull()

    var moveContactIds by rememberSaveable { mutableStateOf<List<Long>?>(null) }
    moveContactIds?.let { ids ->
        MoveDialogHost(
            viewModel = viewModel,
            contactIds = ids,
            onDismiss = { moveContactIds = null },
        )
    }

    ContactListScreen(
        state = ContactListUiState(
            contacts = contacts,
            groups = groups,
            simProfiles = simProfiles,
            searchQuery = searchQuery,
            showAccountLabels = showAccountLabels,
            accountLabels = simSlotLabels,
            openContactId = when (last) {
                is Route.ContactDetail -> last.contactId
                is Route.EditContact -> last.contactId
                else -> null
            },
            showAddButton = last !is Route.EditContact,
            isLoading = !hasLoadedContacts,
        ),
        sortMode = sortMode,
        actions = object : ContactsActions by viewModel {
            override fun refreshContacts() = viewModel.loadContacts()

            override fun openContact(contact: Contact) = onContactClick(contact)

            override fun addContact() = onAddContactClick()

            override fun addToGroup(contactIds: List<Long>) {
                backStack.add(Route.AddToGroupDialog(contactIds))
            }

            override fun openDeleteSelectedContacts(contactIds: List<Long>) {
                backStack.add(Route.DeleteSelectedContactsDialog(contactIds))
            }

            override fun moveContacts(contactIds: List<Long>) {
                moveContactIds = contactIds
            }

            override fun shareContacts(contacts: List<Contact>, filename: String) {
                shareContactsAsVcf(
                    scope, context, contacts, filename, resources.getString(R.string.share_contact),
                    groups.associate { it.id to it.name }
                )
            }
        },
    )
}
