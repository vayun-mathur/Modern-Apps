package com.vayunmathur.taxi.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.ResultEffect
import com.vayunmathur.taxi.R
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
    initialLyftSignedIn: Boolean? = null,
    onLyftSignedInChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val provider = remember { LyftProvider(context.applicationContext) }

    var authResolved by remember { mutableStateOf(initialLyftSignedIn != null) }
    var lyftSignedIn by remember { mutableStateOf(initialLyftSignedIn ?: false) }
    var loadingPayments by remember { mutableStateOf(initialLyftSignedIn == true) }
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
                onLyftSignedInChange(false)
            }
            is PaymentMethodsResult.Failed -> paymentError = result.message
            PaymentMethodsResult.Unsupported -> paymentError = null
        }
        loadingPayments = false
    }

    ResultEffect<String>(RESULT_ACCOUNTS_CHANGED) { change ->
        if (change == "signed-out") {
            lyftSignedIn = false
            authResolved = true
            loadingPayments = false
            accounts = emptyList()
            paymentError = null
            onLyftSignedInChange(false)
        } else {
            lyftSignedIn = LyftTokenStore(context.applicationContext).isSignedIn()
            authResolved = true
            onLyftSignedInChange(lyftSignedIn)
            if (lyftSignedIn) loadPayments() else loadingPayments = false
        }
    }

    LaunchedEffect(Unit) {
        val signedIn = LyftTokenStore(context.applicationContext).isSignedIn()
        lyftSignedIn = signedIn
        authResolved = true
        onLyftSignedInChange(signedIn)
        if (signedIn) loadPayments() else loadingPayments = false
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

    AccountsContent(
        authResolved = authResolved,
        lyftSignedIn = lyftSignedIn,
        loadingPayments = loadingPayments,
        accounts = accounts,
        paymentError = paymentError,
        busyId = busyId,
        onRefresh = { scope.launch { loadPayments() } },
        onConnectLyft = onConnectLyft,
        onSignOutRequest = onSignOutRequest,
        onAddCardRequest = onAddCardRequest,
        onSetDefault = { account ->
            busyId = account.id
            scope.launch {
                applyAction(provider.setDefaultPaymentMethod(account.id)) {
                    loadPayments()
                }
            }
        },
        onRemove = { account ->
            busyId = account.id
            scope.launch {
                applyAction(provider.removePaymentMethod(account.id)) {
                    loadPayments()
                }
            }
        },
    )
}

@Composable
internal fun AccountsContent(
    authResolved: Boolean,
    lyftSignedIn: Boolean,
    loadingPayments: Boolean,
    accounts: List<ChargeAccount>,
    paymentError: String?,
    busyId: String?,
    onRefresh: () -> Unit,
    onConnectLyft: () -> Unit,
    onSignOutRequest: () -> Unit,
    onAddCardRequest: () -> Unit,
    onSetDefault: (ChargeAccount) -> Unit,
    onRemove: (ChargeAccount) -> Unit,
) {
    AppScaffold(
        title = stringResource(R.string.settings),
        isRefreshing = !authResolved || loadingPayments,
        onRefresh = if (authResolved && lyftSignedIn) onRefresh else null,
        refreshEnabled = authResolved && lyftSignedIn,
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            if (!authResolved) return@DesktopMaxWidthContainer
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Card {
                    ListItem(
                        headlineContent = {
                            Text(
                                stringResource(R.string.provider_lyft),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Text(
                                stringResource(
                                    if (lyftSignedIn) R.string.signed_in else R.string.not_signed_in,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier.clickable(role = Role.Button, onClick = onConnectLyft),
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
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val currentError = paymentError
                when {
                    !lyftSignedIn -> InfoCard(stringResource(R.string.payment_sign_in))
                    loadingPayments -> Unit
                    currentError != null -> ErrorCard(
                        message = stringResource(R.string.payment_methods_error, currentError),
                        onRetry = onRefresh,
                    )
                    accounts.isEmpty() -> InfoCard(stringResource(R.string.payment_methods_none))
                    else -> Card {
                        val anyBusy = busyId != null
                        accounts.forEachIndexed { index, account ->
                            PaymentRow(
                                account = account,
                                enabled = !anyBusy,
                                onSetDefault = { onSetDefault(account) },
                                onRemove = { onRemove(account) },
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
}

@Composable
private fun PaymentRow(
    account: ChargeAccount,
    enabled: Boolean,
    onSetDefault: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                account.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (account.isDefault) {
                Text(
                    stringResource(R.string.payment_default),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!account.isDefault) {
            TextButton(onClick = onSetDefault, enabled = enabled) {
                Text(stringResource(R.string.card_set_default), maxLines = 1)
            }
        }
        TextButton(onClick = onRemove, enabled = enabled) {
            Text(
                stringResource(R.string.remove),
                color = MaterialTheme.colorScheme.error,
                maxLines = 1,
            )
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
private fun ErrorCard(message: String, onRetry: () -> Unit) {
    Card(
        Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, top = 8.dp, end = 6.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                message,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.retry), maxLines = 1)
            }
        }
    }
}
