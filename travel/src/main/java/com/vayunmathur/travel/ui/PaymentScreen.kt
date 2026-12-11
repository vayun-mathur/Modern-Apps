package com.vayunmathur.travel.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.travel.R
import com.vayunmathur.travel.network.OfferDto
import com.vayunmathur.travel.platform.CheckoutState
import com.vayunmathur.travel.platform.PaymentActions

/**
 * Stateless checkout: the total due (and the original vs new price when it
 * changed, requiring an explicit accept) plus the pay action. Rendered from
 * literals by previews; the card sheet itself is presented by the binder.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaymentScreen(
    offer: OfferDto?,
    checkout: CheckoutState,
    paying: Boolean,
    actions: PaymentActions,
) {
    val ready = (checkout as? CheckoutState.Ready)?.checkout
    val accepted = (checkout as? CheckoutState.Ready)?.acceptedNewPrice == true

    val loading = checkout is CheckoutState.Loading
    AppScaffold(
        title = stringResource(R.string.payment),
        onNavigateBack = { actions.back() },
        isRefreshing = loading,
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val total = ready?.totalAmount ?: offer?.totalAmount
                val currency = ready?.currency ?: offer?.currency ?: "USD"
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.total_due),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (total != null) formatMoney(total, currency) else "—",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                if (ready?.priceChanged == true) {
                    PriceChangeCard(
                        original = ready.originalAmount.orEmpty(),
                        current = ready.totalAmount,
                        currency = currency,
                        accepted = accepted,
                        onAccept = { actions.acceptNewPrice() },
                    )
                }

                (checkout as? CheckoutState.Error)?.let {
                    Text(
                        it.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    OutlinedButton(
                        onClick = { actions.retryCheckout() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(UiR.string.retry)) }
                }

                val payEnabled = ready != null && !loading && !paying &&
                    (!ready.priceChanged || accepted)
                Button(
                    onClick = { actions.pay() },
                    enabled = payEnabled,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (loading) {
                        Text(stringResource(R.string.preparing_checkout))
                    } else {
                        Text(stringResource(R.string.pay_securely))
                    }
                }
            }
        }
    }
}

@Composable
private fun PriceChangeCard(
    original: String,
    current: String,
    currency: String,
    accepted: Boolean,
    onAccept: () -> Unit,
) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.price_changed_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.original_price),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (original.isNotBlank()) formatMoney(original, currency) else "—",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.new_price),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    formatMoney(current, currency),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .toggleable(
                        value = accepted,
                        enabled = !accepted,
                        role = Role.Checkbox,
                        onValueChange = { if (it) onAccept() },
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = accepted, onCheckedChange = null)
                Text(
                    stringResource(R.string.accept_new_price),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
            }
        }
    }
}
