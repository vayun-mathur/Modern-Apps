package com.vayunmathur.taxi.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.ResultEffect
import com.vayunmathur.taxi.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.taxi.data.ChargeAccount
import com.vayunmathur.taxi.data.PaymentActionResult
import com.vayunmathur.taxi.data.PaymentMethodsResult
import com.vayunmathur.taxi.network.lyft.LyftProvider
import com.vayunmathur.taxi.data.lyft.LyftTokenStore
import kotlinx.coroutines.launch

@Composable
fun AccountsScreen(
    onConnectLyft: () -> Unit,
    onSignOutRequest: () -> Unit = {},
    onAddCardRequest: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val provider = remember { LyftProvider(context.applicationContext) }

    var lyftSignedIn by remember { mutableStateOf(false) }
    var loadingPayments by remember { mutableStateOf(false) }
    var accounts by remember { mutableStateOf<List<ChargeAccount>>(emptyList()) }
    var paymentError by remember { mutableStateOf<String?>(null) }
    // The id of the account a live set-default/remove is currently running against.
    var busyId by remember { mutableStateOf<String?>(null) }
    // Sign-out and add-card are dialog routes (Route.SignOutDialog /
    // Route.AddCardDialog); they report back here so this screen reloads.

    suspend fun loadPayments() {
        loadingPayments = true
        paymentError = null
        when (val result = provider.paymentMethods()) {
            is PaymentMethodsResult.Success -> accounts = result.accounts
            is PaymentMethodsResult.NotSignedIn -> {
                accounts = emptyList()
                lyftSignedIn = false
            }
            is PaymentMethodsResult.Failed -> paymentError = result.message
            PaymentMethodsResult.Unsupported -> paymentError = null
        }
        loadingPayments = false
    }

    ResultEffect<String>(RESULT_ACCOUNTS_CHANGED) { change ->
        if (change == "signed-out") {
            lyftSignedIn = false
            accounts = emptyList()
            paymentError = null
        } else {
            lyftSignedIn = LyftTokenStore(context.applicationContext).isSignedIn()
            if (lyftSignedIn) loadPayments()
        }
    }

    LaunchedEffect(Unit) {
        lyftSignedIn = LyftTokenStore(context.applicationContext).isSignedIn()
        if (lyftSignedIn) loadPayments()
    }

    suspend fun applyAction(result: PaymentActionResult, onOk: suspend () -> Unit) {
        when (result) {
            is PaymentActionResult.Success ->
                if (result.accounts != null) accounts = result.accounts else onOk()
            is PaymentActionResult.Failed -> paymentError = result.message
            PaymentActionResult.Unsupported -> Unit
        }
        busyId = null
    }

    AppScaffold(title = stringResource(UiR.string.settings)) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.provider_lyft)) },
                    supportingContent = {
                        Text(
                            stringResource(
                                if (lyftSignedIn) R.string.signed_in else R.string.not_signed_in,
                            ),
                        )
                    },
                    modifier = Modifier.clickable(onClick = onConnectLyft),
                )
            }

            if (lyftSignedIn) {
                TextButton(
                    onClick = onSignOutRequest,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.sign_out), color = MaterialTheme.colorScheme.error)
                }
            }

            Text(
                stringResource(R.string.payment_methods),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            when {
                !lyftSignedIn -> InfoCard(stringResource(R.string.payment_sign_in))
                loadingPayments -> LoadingCard(stringResource(R.string.payment_methods_loading))
                paymentError != null -> InfoCard(
                    stringResource(R.string.payment_methods_error, paymentError.orEmpty()),
                )
                accounts.isEmpty() -> InfoCard(stringResource(R.string.payment_methods_none))
                else -> Card {
                    accounts.forEachIndexed { index, account ->
                        PaymentRow(
                            account = account,
                            busy = busyId == account.id,
                            onSetDefault = {
                                busyId = account.id
                                scope.launch {
                                    applyAction(provider.setDefaultPaymentMethod(account.id)) {
                                        loadPayments()
                                    }
                                }
                            },
                            onRemove = {
                                busyId = account.id
                                scope.launch {
                                    applyAction(provider.removePaymentMethod(account.id)) {
                                        loadPayments()
                                    }
                                }
                            },
                        )
                        if (index < accounts.lastIndex) HorizontalDivider()
                    }
                }
            }

            if (lyftSignedIn && !loadingPayments) {
                Button(
                    onClick = onAddCardRequest,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.add_card))
                }
            }
        }
    }
}

@Composable
private fun PaymentRow(
    account: ChargeAccount,
    busy: Boolean,
    onSetDefault: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(account.label, style = MaterialTheme.typography.bodyLarge)
            if (account.isDefault) {
                Text(
                    stringResource(R.string.payment_default),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (!busy) {
            if (!account.isDefault) {
                TextButton(onClick = onSetDefault) {
                    Text(stringResource(R.string.card_set_default))
                }
            }
            TextButton(onClick = onRemove) {
                Text(
                    stringResource(UiR.string.remove),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun InfoCard(message: String) {
    Card(Modifier.fillMaxWidth()) {
        Text(
            message,
            Modifier.padding(14.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LoadingCard(message: String) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
