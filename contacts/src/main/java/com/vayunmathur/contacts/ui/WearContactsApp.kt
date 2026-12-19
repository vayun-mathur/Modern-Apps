package com.vayunmathur.contacts.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.data.WearSnapshot
import com.vayunmathur.contacts.platform.WearDeviceCapabilities
import com.vayunmathur.library.wearlink.WearListScaffold

/** Wear app root: [WearRoute] dispatch (list -> detail carrying the contact id). */
@Composable
fun WearContactsApp(
    snapshot: WearSnapshot,
    capabilities: WearDeviceCapabilities,
    route: WearRoute,
    navigate: (WearRoute) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    when (route) {
        WearRoute.ContactList -> WearContactListScreen(
            snapshot = snapshot,
            query = query,
            onQueryChange = { query = it },
            onContactClick = { navigate(WearRoute.ContactDetail(it.id)) },
        )
        is WearRoute.ContactDetail -> {
            val contact = snapshot.contacts.firstOrNull { it.id == route.contactId }
            if (contact != null) {
                WearContactDetailScreen(
                    contact, capabilities,
                    onDeleted = { navigate(WearRoute.ContactList) },
                )
            } else {
                // Contact left the snapshot (deleted/resynced): never a blank screen.
                WearListScaffold(title = stringResource(R.string.app_name)) {
                    item {
                        Text(
                            text = stringResource(R.string.contact_not_found),
                            style = MaterialTheme.typography.body2,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
