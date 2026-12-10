package com.vayunmathur.maps.ui.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.maps.R as MapsR
import com.vayunmathur.maps.Route
import kotlinx.coroutines.launch

/** Result key: a contact address picked from the search sheet (delivered to its search actions). */
const val RESULT_CONTACT_ADDRESS_SEARCH = "maps.contact-address.search"

/** Result key: a contact address picked from the collapsed search bar (delivered to the map page). */
const val RESULT_CONTACT_ADDRESS_BAR = "maps.contact-address.bar"

/**
 * In-app chooser for when a contact pick resolves to several postal
 * addresses, hosted as the `Route.ContactAddressChooserDialog` destination
 * (`DialogPage()`). The candidates travel in the route; the picked address
 * returns through the result registry under the route's result key and the
 * destination pops after the result lands.
 */
@Composable
fun ContactAddressChooserDialog(
    backStack: NavBackStack<Route>,
    route: Route.ContactAddressChooserDialog,
) {
    val registry = LocalNavResultRegistry.current
    val scope = rememberCoroutineScope()
    ContactAddressChooserDialogContent(
        addresses = route.addresses,
        onPick = { picked ->
            scope.launch {
                registry.dispatchResult(route.resultKey, picked)
                backStack.pop()
            }
        },
        onDismiss = { backStack.pop() },
    )
}

/** The stateless address list, rendered directly by screenshot captures and tests. */
@Composable
internal fun ContactAddressChooserDialogContent(
    addresses: List<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MapsR.string.choose_address)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                items(addresses) { address ->
                    ListItem(
                        content = { Text(address, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.clickable { onPick(address) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) }
        },
    )
}
