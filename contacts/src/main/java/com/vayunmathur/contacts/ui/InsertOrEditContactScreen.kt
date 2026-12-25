package com.vayunmathur.contacts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.Route
import com.vayunmathur.contacts.domain.ContactSorting.groupKey
import com.vayunmathur.contacts.domain.ContactSorting.sortedLocale
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.addPhoneNumberToContact
import com.vayunmathur.contacts.platform.findSavedSimContactId
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.ui.ScaffoldSearch

/**
 * Shown for ACTION_INSERT_OR_EDIT / SHOW_OR_CREATE_CONTACT (Fossify dialer "Add number to contact").
 * Lets the user:
 *  - Pick an existing contact → appends the phone number to that contact
 *  - Create new contact → navigates to EditContact with the number prefilled
 */
@Composable
fun InsertOrEditContactScreen(
    viewModel: ContactViewModel,
    backStack: NavBackStack<Route>,
    insertOrEditRoute: Route.InsertOrEditContact,
    onExit: () -> Unit
) {
    val phone = insertOrEditRoute.prefill?.primaryPhone
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val simSlotLabels by viewModel.simSlotLabels.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val hasLoadedContacts by viewModel.hasLoadedContacts.collectAsStateWithLifecycle()
    var isSaving by remember { mutableStateOf(false) }

    // Cold-launched via external intent (dialer "Add to contacts"), _allContacts starts
    // empty and was previously loaded only after a 500ms debounce, so the UI rendered
    // an empty LazyColumn that looked like "empty contact list". Trigger a load and
    // show a spinner while waiting.
    LaunchedEffect(Unit) {
        viewModel.loadContacts()
    }

    AppScaffold(
        isRefreshing = !hasLoadedContacts,
        title = {
            Column {
                Text(
                    text = stringResource(R.string.add_number_to_contact),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!phone.isNullOrBlank()) {
                    Text(
                        text = phone,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        onClose = onExit,
        search = ScaffoldSearch(
            query = searchQuery,
            onQueryChange = { viewModel.setSearchQuery(it) },
            placeholder = stringResource(R.string.search),
        ),
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onExit) {
                    Text(
                        text = stringResource(R.string.cancel),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(onClick = {
                    backStack.setLast(
                        Route.EditContact(
                            contactId = null,
                            prefill = insertOrEditRoute.prefill,
                        )
                    )
                }) {
                    Text(
                        text = stringResource(R.string.create_new_contact),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
        Column(Modifier.fillMaxSize()) {
            if (!phone.isNullOrBlank()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        text = stringResource(R.string.add_number_to_contact),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = phone,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            when {
                contacts.isEmpty() && searchQuery.isEmpty() && !hasLoadedContacts -> {
                    Box(Modifier.fillMaxSize())
                }
                contacts.isEmpty() && searchQuery.isEmpty() -> {
                    EmptyState(
                        title = stringResource(R.string.no_contacts_yet),
                        action = {
                            Button(onClick = {
                                backStack.setLast(
                                    Route.EditContact(
                                        contactId = null,
                                        prefill = insertOrEditRoute.prefill
                                    )
                                )
                            }) {
                                Text(stringResource(R.string.create_new_contact))
                            }
                        },
                    )
                }
                contacts.isEmpty() && searchQuery.isNotEmpty() -> {
                    EmptyState(title = stringResource(R.string.no_contacts_found))
                }
                else -> {
                    val grouped = remember(contacts) {
                        contacts.groupBy { groupKey(it.name.value) }
                            .mapValues { (_, c) -> c.sortedLocale() }
                            .toSortedMap()
                    }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        grouped.forEach { (letter, contactsInGroup) ->
                            item(key = "insedit-header-$letter") { LetterHeader(letter) }
                            item(key = "insedit-card-$letter") {
                                GroupedContactSection(count = contactsInGroup.size) { idx ->
                                    val contact = contactsInGroup[idx]
                                    ContactItem(
                                        contact = contact,
                                        isSelected = false,
                                        showAccountLabels = true,
                                        accountLabels = simSlotLabels,
                                        allGroups = groups,
                                        decodePhoto = viewModel::decodePhoto,
                                        embeddedInCard = true,
                                        onClick = {
                                            if (isSaving) return@ContactItem
                                            if (phone.isNullOrBlank()) {
                                                backStack.setLast(Route.ContactDetail(contact.id))
                                                return@ContactItem
                                            }
                                            isSaving = true
                                            viewModel.addPhoneNumberToContact(contact.id, phone) {
                                                isSaving = false
                                                val targetId = if (com.vayunmathur.contacts.data.isSimAccountType(contact.accountType)) {
                                                    val updated = contact.copy(
                                                        details = contact.details.copy(
                                                            phoneNumbers = listOf(
                                                                com.vayunmathur.contacts.data.PhoneNumber(
                                                                    0,
                                                                    phone,
                                                                    com.vayunmathur.contacts.data.CDKPhone.TYPE_MOBILE,
                                                                )
                                                            )
                                                        )
                                                    )
                                                    viewModel.findSavedSimContactId(updated) ?: contact.id
                                                } else {
                                                    contact.id
                                                }
                                                backStack.setLast(Route.ContactDetail(targetId))
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }
}
