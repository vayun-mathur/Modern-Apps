package com.vayunmathur.contacts.ui

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.RadioButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.isCompactHeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.Route
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.platform.ContactAccount
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.clearParsedVcf
import com.vayunmathur.contacts.platform.createAccount
import com.vayunmathur.contacts.platform.defaultImportAccount
import com.vayunmathur.contacts.platform.importVcfContacts
import com.vayunmathur.contacts.platform.loadLastSelectedAccount
import com.vayunmathur.contacts.platform.parseVcfUris
import com.vayunmathur.contacts.platform.refreshNewContactRestriction
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.launch
import com.vayunmathur.library.ui.EmptyState

/** Import target choice on the vCard import screen: an existing account or a newly created one. */
enum class ImportMode { Existing, New }

/**
 * Completes navigation after a successful vCard import: pops back to the caller when
 * `Route.ImportVcf` was pushed on top of another destination (e.g. Settings), or lands
 * on [Route.ContactsList] when cold-launched as the sole root route from a VCF intent
 * so the back stack is never emptied.
 */
internal fun finishImportVcfAfterSuccess(backStack: NavBackStack<Route>) {
    if (backStack.backStack.size > 1) {
        backStack.pop()
    } else {
        backStack.reset(Route.ContactsList)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportVcfScreen(
    viewModel: ContactViewModel,
    backStack: NavBackStack<Route>,
    uris: List<String>,
    onExit: () -> Unit = { finishImportVcfAfterSuccess(backStack) },
) {
    val uriList = remember(uris) { uris.map { it.toUri() } }
    val parsedContacts by viewModel.parsedVcfContacts.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val simLabels by viewModel.simAccountLabels.collectAsStateWithLifecycle()
    val restriction by viewModel.newContactRestriction.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val messenger = rememberMessenger()

    var importMode by rememberSaveable { mutableStateOf(ImportMode.Existing) }
    var selectedAccount by rememberSaveable(
        stateSaver = Saver(
            save = { acc -> acc?.let { listOf(it.name, it.type) } },
            restore = { saved ->
                if (saved.size == 2) ContactAccount(saved[0], saved[1]) else null
            },
        ),
    ) { mutableStateOf<ContactAccount?>(null) }
    var newAccountName by rememberSaveable { mutableStateOf("") }
    var isImporting by remember { mutableStateOf(false) }

    // Kick off parsing
    LaunchedEffect(uriList) {
        viewModel.parseVcfUris(uriList)
    }

    // Clear on dispose
    DisposableEffect(Unit) {
        onDispose { viewModel.clearParsedVcf() }
    }

    // Always include On-Device so devices with no existing NULL-account contacts
    // (or fresh installs with an active SIM) still offer and default to On-Device
    // instead of auto-selecting a SIM/eSIM card.
    val importAccounts =
        remember(accounts) {
            if (accounts.any { it.name.isBlank() && it.type.isBlank() }) {
                accounts
            } else {
                listOf(ContactAccount("", "")) + accounts
            }
        }

    var accountContextReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        viewModel.loadLastSelectedAccount()
        viewModel.refreshNewContactRestriction()
        accountContextReady = true
    }

    // Auto-select a safe non-SIM destination (cloud default when restricted, else
    // eligible last-selected / On-Device / first non-SIM account).
    LaunchedEffect(accountContextReady, importAccounts, restriction) {
        if (!accountContextReady) return@LaunchedEffect
        val current = selectedAccount
        if (current == null || restriction?.blocks(current.name, current.type) == true) {
            selectedAccount = viewModel.defaultImportAccount(importAccounts)
        }
    }
    // A refused import stays on this screen with the reason so another account can be picked.
    val onImportDone: (String?) -> Unit = { error ->
        isImporting = false
        if (error != null) messenger.show(error) else finishImportVcfAfterSuccess(backStack)
    }

    val contacts = parsedContacts
    val selectedBlocked = selectedAccount?.let { restriction?.blocks(it.name, it.type) } == true
    val canImport = when (importMode) {
        ImportMode.Existing -> selectedAccount != null && !selectedBlocked &&
            contacts?.isNotEmpty() == true && !isImporting
        ImportMode.New -> newAccountName.isNotBlank() && contacts?.isNotEmpty() == true && !isImporting
    }

    AppScaffold(
        isRefreshing = contacts == null,
        title = stringResource(R.string.import_contacts),
        onNavigateBack = onExit,
        floatingActionButton = {
            if (canImport) {
                FloatingActionButton(onClick = {
                    val cnts = contacts ?: return@FloatingActionButton
                    when (importMode) {
                        ImportMode.Existing -> {
                            val account = selectedAccount ?: return@FloatingActionButton
                            isImporting = true
                            scope.launch {
                                viewModel.importVcfContacts(cnts, account.name, account.type, onImportDone)
                            }
                        }
                        ImportMode.New -> {
                            val trimmedName = newAccountName.trim()
                            if (trimmedName.isEmpty()) return@FloatingActionButton
                            isImporting = true
                            scope.launch {
                                // Create account, then import into the same trimmed account name.
                                viewModel.createAccount(
                                    name = trimmedName,
                                    type = "com.vayunmathur.contacts.local",
                                    onComplete = {
                                        viewModel.importVcfContacts(
                                            cnts, trimmedName, "com.vayunmathur.contacts.local", onImportDone
                                        )
                                    }
                                )
                            }
                        }
                    }
                }) {
                    IconSave()
                }
            }
        },
    ) { paddingValues ->
        when {
            contacts == null -> {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                )
            }
            contacts.isEmpty() -> {
                EmptyState(
                    title = stringResource(R.string.no_contacts_found),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                )
            }
            else -> {
                // Expanded windows centre the content at a readable measure
                // (560.dp, as before); short (landscape) windows tighten the gaps.
                DesktopMaxWidthContainer(
                    modifier = Modifier.padding(paddingValues),
                    maxWidth = 560.dp,
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 16.dp,
                            bottom = 16.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(if (isCompactHeight()) 8.dp else 16.dp)
                    ) {
                    item {
                        Text(
                            pluralStringResource(R.plurals.import_summary_contacts, contacts.size, contacts.size),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }

                    // Mode selector
                    item {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp).selectableGroup()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .selectable(
                                            selected = importMode == ImportMode.Existing,
                                            role = Role.RadioButton,
                                            onClick = { importMode = ImportMode.Existing },
                                        )
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = importMode == ImportMode.Existing,
                                        onClick = null,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.import_to_existing_account),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .selectable(
                                            selected = importMode == ImportMode.New,
                                            role = Role.RadioButton,
                                            onClick = { importMode = ImportMode.New },
                                        )
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(
                                        selected = importMode == ImportMode.New,
                                        onClick = null,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.create_new_account_option),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }

                    // Mode-specific inputs
                    item {
                        when (importMode) {
                            ImportMode.Existing -> {
                                AccountSelectorDropdown(
                                    accounts = importAccounts,
                                    selectedAccount = selectedAccount,
                                    simLabels = simLabels,
                                    restriction = restriction,
                                    onSelect = { selectedAccount = it },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            ImportMode.New -> {
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(16.dp)) {
                                        OutlinedTextField(
                                            value = newAccountName,
                                            onValueChange = { newAccountName = it },
                                            label = { Text(stringResource(R.string.account_name)) },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Contacts list
                    itemsIndexed(contacts, key = { index, contact -> "${contact.name.value}|${contact.details.phoneNumbers.firstOrNull()?.number ?: ""}|${contact.details.emails.firstOrNull()?.address ?: ""}|$index" }) { _, contact ->
                        ContactCard(contact = contact)
                    }

                    item {
                        // The tall FAB clearance is a portrait affordance; on short
                        // (landscape) windows the scaffold inset already clears it.
                        Spacer(Modifier.height(if (isCompactHeight()) 16.dp else 80.dp)) // FAB padding
                    }
                    }
                }
            }
        }
    }
}
