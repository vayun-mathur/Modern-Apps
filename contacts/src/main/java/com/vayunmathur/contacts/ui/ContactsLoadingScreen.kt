package com.vayunmathur.contacts.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.domain.ContactSorting.ContactSortMode
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.OverflowMenu
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.ScaffoldSearch

/**
 * Startup loading screen for `Route.Loading`: keeps the home search bar, toolbar actions,
 * and add FAB visible inside [LazyListScaffold] with `isRefreshing = true` while leaving
 * the list body clean until the initial contacts load completes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsLoadingScreen(
    sortMode: ContactSortMode = ContactSortMode.FirstName,
    onSortModeChange: (ContactSortMode) -> Unit = {},
    onAddContact: () -> Unit = {},
) {
    LazyListScaffold(
        isRefreshing = true,
        refreshEnabled = false,
        search =
            ScaffoldSearch(
                query = "",
                onQueryChange = {},
                placeholder = stringResource(UiR.string.search),
                modifier = Modifier.focusProperties { canFocus = false },
            ),
        actions = {
            IconButton(onClick = {}, enabled = false) {
                IconShare()
            }
            OverflowMenu {
                Item(
                    text = stringResource(R.string.first_name),
                    trailingIcon =
                        if (sortMode == ContactSortMode.FirstName) {
                            { IconCheck() }
                        } else {
                            null
                        },
                    onClick = { onSortModeChange(ContactSortMode.FirstName) },
                )
                Item(
                    text = stringResource(R.string.last_name),
                    trailingIcon =
                        if (sortMode == ContactSortMode.LastName) {
                            { IconCheck() }
                        } else {
                            null
                        },
                    onClick = { onSortModeChange(ContactSortMode.LastName) },
                )
            }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAddContact) {
                IconAdd()
            }
        },
        horizontalPadding = 16.dp,
    ) {}
}
