package com.vayunmathur.fooddelivery.ui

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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.Customer
import com.vayunmathur.fooddelivery.data.CustomerSavings
import com.vayunmathur.fooddelivery.data.PlatformSavings
import com.vayunmathur.fooddelivery.data.Referral
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.paneContentMargin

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
    val expanded = isExpandedWidth()
    val margin = paneContentMargin()
    val addressScope = rememberCoroutineScope()
    val context = LocalContext.current

    AppScaffold(topBar = {}) { padding ->
        if (expanded) {
            DesktopMaxWidthContainer(maxWidth = 1040.dp, modifier = Modifier.padding(padding)) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = margin, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        AccountIdentityColumn(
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
                            onPhoneChange = onPhoneChange,
                            onCodeChange = onCodeChange,
                            onAuthClick = onAuthClick,
                            onEditProfile = onEditProfile,
                            onDeleteAccountRequest = onDeleteAccountRequest,
                            onSendVerification = onSendVerification,
                            onSignOut = onSignOut,
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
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
        } else {
            DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = margin, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    AccountIdentityColumn(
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
                        onPhoneChange = onPhoneChange,
                        onCodeChange = onCodeChange,
                        onAuthClick = onAuthClick,
                        onEditProfile = onEditProfile,
                        onDeleteAccountRequest = onDeleteAccountRequest,
                        onSendVerification = onSendVerification,
                        onSignOut = onSignOut,
                    )

                    HorizontalDivider()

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
}

@Composable
private fun AccountIdentityColumn(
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
    onPhoneChange: (String) -> Unit,
    onCodeChange: (String) -> Unit,
    onAuthClick: () -> Unit,
    onEditProfile: (Customer) -> Unit,
    onDeleteAccountRequest: () -> Unit,
    onSendVerification: (Customer) -> Unit,
    onSignOut: () -> Unit,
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
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() },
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
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        HorizontalDivider()

        OutlinedButton(
            onClick = onSignOut,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.sign_out))
        }

        TextButton(
            onClick = onDeleteAccountRequest,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(R.string.delete_account),
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun AddressesHeader(onAdd: () -> Unit) {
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
            modifier = Modifier.semantics { contentDescription = "Add address" },
        ) {
            IconAdd(tint = MaterialTheme.colorScheme.primary)
        }
    }
}
