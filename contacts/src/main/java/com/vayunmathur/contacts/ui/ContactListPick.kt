package com.vayunmathur.contacts.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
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
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ExtendedFloatingActionButton
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.contacts.domain.ContactSorting.groupKey
import com.vayunmathur.contacts.domain.SimIdentity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactListPick(
    mimeType: String?,
    contacts: List<Contact>,
    allowMultiple: Boolean = false,
    selectedUris: List<Uri> = emptyList(),
    onConfirm: () -> Unit = {},
    isLoading: Boolean = true,
    accountLabels: Map<String, String> = emptyMap(),
    onClick: (Uri) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(contacts, query) {
        if (query.isBlank()) contacts
        else {
            val trimmed = query.trim()
            val q = trimmed.lowercase()
            val qDigits = SimIdentity.normalizePhoneDigits(trimmed)
            contacts.filter { contact ->
                contact.name.value.lowercase().contains(q) ||
                    contact.details.phoneNumbers.any {
                        it.number.contains(trimmed) ||
                            (qDigits.isNotEmpty() && SimIdentity.normalizePhoneDigits(it.number).contains(qDigits))
                    } ||
                    contact.details.emails.any { it.address.lowercase().contains(q) }
            }
        }
    }
    val (favorites, otherContacts) = remember(filtered) { filtered.partition { it.isFavorite } }

    val groupedContacts = remember(otherContacts) {
        otherContacts
            .groupBy { groupKey(it.name.value) }
            .toSortedMap()
    }

    val selectedSet = selectedUris.toSet()

    LazyListScaffold(
        isRefreshing = isLoading,
        search = ScaffoldSearch(
            query = query,
            onQueryChange = { query = it },
            placeholder = stringResource(R.string.search),
        ),
        topBar = { TopAppBar(title = { Text(stringResource(R.string.app_name)) }) },
        floatingActionButton = {
            if (allowMultiple) {
                ExtendedFloatingActionButton(onClick = onConfirm) {
                    val label = stringResource(R.string.done) +
                        if (selectedUris.isNotEmpty()) " (${selectedUris.size})" else ""
                    Text(label)
                }
            }
        },
        horizontalPadding = 16.dp,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when {
            filtered.isEmpty() && isLoading -> {
                item(key = "pick-loading") {
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier.fillParentMaxSize(),
                    )
                }
            }
            filtered.isEmpty() -> {
                item(key = "pick-empty") {
                    if (query.isNotEmpty()) {
                        EmptyState(
                            title = stringResource(R.string.no_contacts_found),
                            modifier = Modifier.fillParentMaxSize(),
                        )
                    } else {
                        EmptyState(
                            title = stringResource(R.string.no_contacts_yet),
                            modifier = Modifier.fillParentMaxSize(),
                        )
                    }
                }
            }
            else -> {
                if (favorites.isNotEmpty()) {
                    item(key = "pick-favorites-header") {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                            Box(Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()) {
                                FavoritesHeader()
                            }
                        }
                    }
                    item(key = "pick-favorites-card") {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                            Box(Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()) {
                                GroupedContactSection(count = favorites.size) { idx ->
                                    ContactItemPick(favorites[idx], mimeType, selectedSet, accountLabels, onClick)
                                }
                            }
                        }
                    }
                }

                groupedContacts.forEach { (letter, contactsInGroup) ->
                    item(key = "pick-letter-header-$letter") {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                            Box(Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()) {
                                LetterHeader(letter)
                            }
                        }
                    }
                    item(key = "pick-letter-card-$letter") {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                            Box(Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()) {
                                GroupedContactSection(count = contactsInGroup.size) { idx ->
                                    ContactItemPick(contactsInGroup[idx], mimeType, selectedSet, accountLabels, onClick)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
