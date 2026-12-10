package com.vayunmathur.globalesim.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.vayunmathur.globalesim.R
import com.vayunmathur.globalesim.domain.QuoteMath
import com.vayunmathur.globalesim.domain.buildActivationCode
import com.vayunmathur.globalesim.network.ProfileDto
import com.vayunmathur.globalesim.platform.EsimUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger

/**
 * Purchase tab: your global eSIM at a glance — balance, top-up, install,
 * and Copy SIM ID for moving to another phone. Without an eSIM it shows
 * the setup terms, the first top-up, and Claim for an eSIM copied from
 * another phone. Pull down anywhere to refresh status and balance.
 *
 * Card top-ups use our own form ([CardPaymentSheet]) confirmed via Stripe's
 * [PaymentLauncher]; Google Pay goes through [GooglePayLauncher]. The
 * ViewModel still owns secret fetch + credit watch — this screen only
 * presents and confirms.
 */
@Composable
fun HomeScreen(
    state: EsimUiState,
    launchers: CardPaymentLaunchers? = null,
    onStartCardPurchase: (amountCents: Long, publishableKey: String?, onKey: (String) -> Unit) -> Unit,
    onStartCryptoPurchase: (Long) -> Unit,
    onClearCryptoInvoice: () -> Unit,
    onClaim: (simId: String) -> Unit,
    onRefresh: () -> Unit,
    /**
     * Presents the custom card sheet for a client secret. Hoisted so previews
     * can render without it: production passes the activity-created
     * [launchers]; previews pass neither and render launcher-free.
     */
    onPresentPaymentSheet: ((secret: String) -> Unit)? = null,
    /** Clear a pending card secret that nothing can confirm anymore. */
    onAbandonCardPurchase: () -> Unit = {},
) {
    val messenger = rememberMessenger()
    val context = LocalContext.current
    val noEsimInstaller = stringResource(R.string.no_esim_installer)
    val simIdCopied = stringResource(R.string.sim_id_copied)
    // Amount chosen in TopUpCard; the host shows the sheet and confirms.
    var sheetAmountCents by rememberSaveable { mutableStateOf<Long?>(null) }
    CardPaymentHost(
        state = state,
        launchers = launchers,
        sheetAmountCents = sheetAmountCents,
        onDismissSheet = { sheetAmountCents = null },
        onSheetAmountConsumed = { sheetAmountCents = null },
        onStartCardPurchase = onStartCardPurchase,
        onPresentPaymentSheet = onPresentPaymentSheet,
        onAbandonCardPurchase = onAbandonCardPurchase,
    )
    AppScaffold(
        title = stringResource(R.string.purchase_title),
        isRefreshing = state.refreshing || !state.statusLoaded,
        onRefresh = onRefresh,
    ) { padding ->
        DesktopMaxWidthContainer {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(16.dp),
            ) {
                val profile = state.profile
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        when {
                            !state.statusLoaded -> Text(
                                stringResource(R.string.loading),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            profile == null && state.pendingCreditCents > 0 -> {
                                Text(
                                    stringResource(R.string.payment_received),
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    stringResource(R.string.creating_esim),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            profile == null -> SetupTerms()
                            else -> BalanceSummary(profile, state.balanceStale, state.pendingCreditCents)
                        }
                    }
                }
                if (state.statusLoaded) {
                    TopUpCard(
                        busy = state.loading || state.pendingClientSecret != null,
                        onBuyWithCard = { cents -> sheetAmountCents = cents },
                        onBuyWithCrypto = onStartCryptoPurchase,
                        pendingInvoiceUrl = state.pendingInvoiceUrl,
                        onClearCryptoInvoice = onClearCryptoInvoice,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                if (state.statusLoaded && profile == null && state.pendingCreditCents == 0L) {
                    ClaimCard(
                        busy = state.loading,
                        onClaim = onClaim,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                if (profile != null) {
                    // The vendor stores SM-DP+ and matching ID separately; the
                    // LPA needs the full LPA:1$<smdp>$<code> string, and a bare
                    // or blank-segment one fails validation into a blank
                    // manual-entry page. The server sometimes fuses smdp+code
                    // with the `$` missing, so normalize first; a profile whose
                    // activation fields have not arrived yet builds no code,
                    // and Install stays disabled rather than handing the
                    // installer a fabricated string.
                    val activationCode = buildActivationCode(profile.activationCode, profile.smdpAddress)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                activationCode?.let { full ->
                                    val url = "https://esimsetup.android.com/esim_qrcode_provisioning?carddata=$full"
                                    val intent = Intent(Intent.ACTION_VIEW, url.toUri())
                                    try {
                                        context.startActivity(intent)
                                    } catch (_: ActivityNotFoundException) {
                                        messenger.show(noEsimInstaller)
                                    }
                                }
                            },
                            enabled = activationCode != null,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                stringResource(R.string.install_esim),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                state.simId?.let {
                                    copySimId(context, it)
                                    messenger.show(simIdCopied)
                                }
                            },
                            enabled = state.simId != null,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                stringResource(R.string.copy_sim_id),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Setup terms for a phone with no eSIM yet. The $3 fee gets its own line. */
@Composable
private fun SetupTerms() {
    Text(
        stringResource(R.string.setup_headline),
        style = MaterialTheme.typography.titleMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    Text(
        stringResource(R.string.setup_subtitle),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 4.dp),
    )
    Text(
        stringResource(R.string.setup_fee_title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 12.dp),
    )
    Text(
        stringResource(R.string.setup_fee_detail),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 2.dp),
    )
}

@Composable
private fun BalanceSummary(profile: ProfileDto, stale: Boolean, pendingCreditCents: Long) {
    // A stale read with no history is a placeholder zero, not a real balance.
    val unknown = stale && profile.status == "unknown" && profile.walletUsdCents == 0L
    Text(
        if (unknown) "—" else QuoteMath.formatCents(profile.walletUsdCents),
        style = MaterialTheme.typography.headlineMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Text(
        if (stale && !unknown) {
            stringResource(R.string.balance_with_status_last_known, statusLabel(profile.status))
        } else {
            stringResource(R.string.balance_with_status, statusLabel(profile.status))
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    if (pendingCreditCents > 0) {
        Text(
            stringResource(R.string.pending_credit_on_its_way, QuoteMath.formatCents(pendingCreditCents)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun statusLabel(status: String): String = when (status) {
    "pending" -> stringResource(R.string.status_activating)
    "active" -> stringResource(R.string.status_active)
    "suspended" -> stringResource(R.string.status_paused)
    "terminated" -> stringResource(R.string.status_terminated)
    "unknown" -> stringResource(R.string.status_checking)
    else -> status.replaceFirstChar { it.uppercase() }
}

/** The SIM ID is the account's only credential: flag the clip as sensitive so it isn't previewed. */
@SuppressLint("InlinedApi") // Before Android 13 the extra is ignored; the copy still works.
private fun copySimId(context: Context, simId: String) {
    val clip = ClipData.newPlainText(context.getString(R.string.sim_id), simId).apply {
        description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}
