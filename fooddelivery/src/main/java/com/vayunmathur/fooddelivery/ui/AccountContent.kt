package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.paneContentMargin

/** Stateless local locations layout for [AccountScreen] and screenshot previews. */
@Composable
internal fun AccountContent(
    addresses: List<SavedAddress>,
    addressesLoaded: Boolean,
    addressForm: AddressFormState,
    onAddressesChange: (List<SavedAddress>) -> Unit = {},
    onAddressFormChange: (AddressFormState) -> Unit = {},
    onResetAddressForm: () -> Unit = {},
) {
    val margin = paneContentMargin()
    val addressScope = rememberCoroutineScope()
    val context = LocalContext.current

    AppScaffold(topBar = {}) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = margin, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            stringResource(R.string.tab_location),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            stringResource(R.string.local_location_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                AddressesHeader(
                    onAdd = { onAddressFormChange(AddressFormState(showing = true)) },
                )
                AccountAddressesSection(
                    scope = addressScope,
                    context = context,
                    addressesLoaded = addressesLoaded,
                    addresses = addresses,
                    onAddressesChange = onAddressesChange,
                    form = addressForm,
                    onFormChange = onAddressFormChange,
                    onResetForm = onResetAddressForm,
                )
            }
        }
    }
}

@Composable
private fun AddressesHeader(onAdd: () -> Unit) {
    val addLabel = stringResource(R.string.add_address)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.addresses),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )
        IconButton(
            onClick = onAdd,
            modifier = Modifier.semantics { contentDescription = addLabel },
        ) {
            IconAdd(tint = MaterialTheme.colorScheme.primary)
        }
    }
}
