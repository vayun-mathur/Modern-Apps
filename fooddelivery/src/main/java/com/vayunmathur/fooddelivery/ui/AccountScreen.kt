@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.fooddelivery.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.fooddelivery.network.BitesAuth
import com.vayunmathur.fooddelivery.network.BitesCustomers
import com.vayunmathur.fooddelivery.network.BitesRewards
import com.vayunmathur.fooddelivery.data.AddressStore
import com.vayunmathur.fooddelivery.data.Customer
import com.vayunmathur.fooddelivery.data.CustomerSavings
import com.vayunmathur.fooddelivery.data.PlatformSavings
import com.vayunmathur.fooddelivery.data.Referral
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.ResultEffect
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch

private const val PREFS_NAME = "fooddelivery_prefs"
private const val KEY_TOKEN = "token_json"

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

    var stateId by remember { mutableStateOf<String?>(null) }
    var phone by remember { mutableStateOf("") }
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
    var addressForm by remember { mutableStateOf(AddressFormState()) }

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
                notice = if (ok) "Verification email sent to ${c.email}"
                else "Couldn't send verification email"
            }
        },
        onSignOut = {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit { remove(KEY_TOKEN) }
            BitesAuth.clearToken()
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

/** Stateless account layout for previews; [AccountScreen] owns state and effects. */
@Composable
internal fun AccountContent(
    customer: Customer?,
    savings: CustomerSavings?,
    referrals: List<Referral>,
    platformSavings: PlatformSavings?,
    notice: String?,
    loggedIn: Boolean,
    authResolved: Boolean,
    phone: String,
    code: String,
    codeSent: Boolean,
    authLoading: Boolean,
    addresses: List<SavedAddress>,
    addressesLoaded: Boolean,
    addressForm: AddressFormState,
    onPhoneChange: (String) -> Unit = {},
    onCodeChange: (String) -> Unit = {},
    onAuthClick: () -> Unit = {},
    onEditProfile: (Customer) -> Unit = {},
    onDeleteAccountRequest: () -> Unit = {},
    onSendVerification: (Customer) -> Unit = {},
    onSignOut: () -> Unit = {},
    onAddressesChange: (List<SavedAddress>) -> Unit = {},
    onAddressFormChange: (AddressFormState) -> Unit = {},
    onResetAddressForm: () -> Unit = {},
) {
    AppScaffold(topBar = {}) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (!loggedIn && authResolved) {
                AccountAuthCard(
                    phone = phone,
                    onPhoneChange = onPhoneChange,
                    code = code,
                    onCodeChange = onCodeChange,
                    codeSent = codeSent,
                    authLoading = authLoading,
                    onAuthClick = onAuthClick,
                )
            } else if (loggedIn) {
                AccountProfileCard(customer = customer, onEdit = { customer?.let { c -> onEditProfile(c) } })
                AccountSavingsCard(savings = savings)

                // Email verification — the account's email is unverified until the emailed
                // token is confirmed, so offer to (re)send it.
                customer?.let { c ->
                    if (c.email.isNotEmpty()) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    stringResource(R.string.email_verification),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = { onSendVerification(c) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(stringResource(R.string.send_verification_email)) }
                            }
                        }
                    }
                }

                AccountReferralsCard(referrals = referrals, platformSavings = platformSavings)

                notice?.let {
                    Text(
                        it, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                HorizontalDivider()

                OutlinedButton(
                    onClick = onSignOut,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.sign_out))
                }

                TextButton(
                    onClick = onDeleteAccountRequest,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(R.string.delete_account),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            HorizontalDivider()

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.addresses),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = {
                    onAddressFormChange(AddressFormState(showing = true))
                }) {
                    IconAdd(tint = MaterialTheme.colorScheme.primary)
                }
            }

            AccountAddressesSection(
                scope = rememberCoroutineScope(),
                context = LocalContext.current,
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
