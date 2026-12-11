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
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.data.WearSnapshot
import com.vayunmathur.contacts.platform.WearDeviceCapabilities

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
                Scaffold(timeText = { TimeText() }) {
                    ScalingLazyColumn {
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
}
