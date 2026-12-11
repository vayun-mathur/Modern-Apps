@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.fooddelivery.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.fooddelivery.data.AddressStore
import com.vayunmathur.fooddelivery.data.Customer
import com.vayunmathur.fooddelivery.data.CustomerSavings
import com.vayunmathur.fooddelivery.data.PlatformSavings
import com.vayunmathur.fooddelivery.data.Referral
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.network.BitesAuth
import com.vayunmathur.fooddelivery.network.BitesCustomers
import com.vayunmathur.fooddelivery.network.BitesRewards
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.ResultEffect
import kotlinx.coroutines.launch

@Composable
fun AccountScreen(
    onEditProfile: (Customer) -> Unit = {},
    onDeleteAccountRequest: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var customer by remember { mutableStateOf<Customer?>(null) }
    var savings by remember { mutableStateOf<CustomerSavings?>(null) }
    var referrals by remember { mutableStateOf<List<Referral>>(emptyList()) }
    var platformSavings by remember { mutableStateOf<PlatformSavings?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var loggedIn by remember { mutableStateOf(BitesAuth.isLoggedIn()) }
    // The saved token is restored by the background warm-up, so "signed out" isn't known to
    // be true until that has landed — don't offer the sign-in card before then.
    var authResolved by remember { mutableStateOf(BitesAuth.isLoggedIn()) }

    // Never persist OTP stateId or verification code to SavedState.
    var stateId by remember { mutableStateOf<String?>(null) }
    var phone by rememberSaveable { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var codeSent by remember { mutableStateOf(false) }
    var authLoading by remember { mutableStateOf(false) }

    ResultEffect<Customer>(RESULT_PROFILE_UPDATED) { saved ->
        customer = saved
        notice = "Profile updated"
    }
    ResultEffect<Boolean>(RESULT_ACCOUNT_DELETED) {
        loggedIn = false
        customer = null
        savings = null
        referrals = emptyList()
        platformSavings = null
        notice = null
        stateId = null
        code = ""
        codeSent = false
    }

    var addresses by remember { mutableStateOf<List<SavedAddress>>(emptyList()) }
    var addressesLoaded by remember { mutableStateOf(false) }
    var addressForm by rememberSaveable(stateSaver = AddressFormStateSaver) {
        mutableStateOf(AddressFormState())
    }

    fun resetAddressForm() {
        addressForm = AddressFormState()
    }

    LaunchedEffect(Unit) {
        addresses = AddressStore.getAll(context)
        addressesLoaded = true
    }

    // The saved token is restored by the background warm-up, so re-read the login state once
    // it has landed instead of assuming the initial (possibly pre-restore) answer.
    LaunchedEffect(Unit) {
        AppInit.awaitReady()
        if (!loggedIn) loggedIn = BitesAuth.isLoggedIn()
        authResolved = true
    }

    LaunchedEffect(loggedIn) {
        if (loggedIn) {
            customer = BitesCustomers.getCustomer()
            savings = BitesCustomers.getCustomerSavings()
            referrals = BitesCustomers.getReferrals()
            platformSavings = BitesRewards.getPlatformSavings()
        }
    }

    AccountContent(
        customer = customer,
        savings = savings,
        referrals = referrals,
        platformSavings = platformSavings,
        notice = notice,
        loggedIn = loggedIn,
        authResolved = authResolved,
        phone = phone,
        code = code,
        codeSent = codeSent,
        authLoading = authLoading,
        addresses = addresses,
        addressesLoaded = addressesLoaded,
        addressForm = addressForm,
        onPhoneChange = { phone = it },
        onCodeChange = { code = it },
        onAuthClick = {
            if (!codeSent && phone.isBlank()) return@AccountContent
            if (codeSent && code.isBlank()) return@AccountContent
            scope.launch {
                authLoading = true
                if (!codeSent) {
                    val sid = BitesAuth.verifyPhone(phone.trim())
                    if (sid != null) {
                        stateId = sid
                        codeSent = true
                    } else {
                        AppMessages.show("Couldn't send verification code")
                    }
                } else {
                    val sid = stateId
                    if (sid == null) {
                        authLoading = false
                        return@launch
                    }
                    val token = BitesAuth.exchangeOtpCodeForToken(sid, code.trim())
                    if (token != null && token.accessToken.isNotEmpty()) {
                        BitesAuth.setToken(token)
                        loggedIn = true
                    } else {
                        AppMessages.show("Invalid verification code")
                    }
                }
                authLoading = false
            }
        },
        onEditProfile = onEditProfile,
        onDeleteAccountRequest = onDeleteAccountRequest,
        onSendVerification = { c ->
            scope.launch {
                val ok = BitesCustomers.sendEmailVerification(c.email)
                notice =
                    if (ok) {
                        "Verification email sent to ${c.email}"
                    } else {
                        "Couldn't send verification email"
                    }
            }
        },
        onSignOut = {
            AppInit.clearPersistedToken(context)
            loggedIn = false
            customer = null
            savings = null
            referrals = emptyList()
            platformSavings = null
            notice = null
            stateId = null
            code = ""
            codeSent = false
        },
        onAddressesChange = { addresses = it },
        onAddressFormChange = { addressForm = it },
        onResetAddressForm = { resetAddressForm() },
    )
}
