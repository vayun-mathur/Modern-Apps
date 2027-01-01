package com.vayunmathur.fooddelivery.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.fooddelivery.data.AddressStore
import com.vayunmathur.fooddelivery.data.SavedAddress

/** Local delivery locations screen backed solely by [AddressStore] (no server account required). */
@Composable
fun AccountScreen() {
    val context = LocalContext.current
    var addresses by remember { mutableStateOf<List<SavedAddress>>(emptyList()) }
    var addressesLoaded by remember { mutableStateOf(false) }
    var addressForm by rememberSaveable(stateSaver = AddressFormStateSaver) {
        mutableStateOf(AddressFormState())
    }

    LaunchedEffect(Unit) {
        addresses = AddressStore.getAll(context)
        addressesLoaded = true
    }

    AccountContent(
        addresses = addresses,
        addressesLoaded = addressesLoaded,
        addressForm = addressForm,
        onAddressesChange = { addresses = it },
        onAddressFormChange = { addressForm = it },
        onResetAddressForm = { addressForm = AddressFormState() },
    )
}
