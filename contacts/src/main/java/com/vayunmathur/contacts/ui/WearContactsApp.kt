package com.vayunmathur.contacts.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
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
    var query by remember { mutableStateOf("") }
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
                WearContactDetailScreen(contact, capabilities)
            } else {
                // Contact left the snapshot (deleted/resynced): never a blank screen.
                ScalingLazyColumn {
                    item {
                        Text(
                            text = "This contact is no longer on this watch.",
                            style = MaterialTheme.typography.body2,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                    item {
                        Chip(
                            onClick = { navigate(WearRoute.ContactList) },
                            label = { Text("Back", maxLines = 1) },
                            colors = ChipDefaults.secondaryChipColors(),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
