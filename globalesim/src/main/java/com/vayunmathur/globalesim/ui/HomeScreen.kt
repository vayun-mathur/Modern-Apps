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
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.vayunmathur.globalesim.R
import com.vayunmathur.globalesim.domain.QuoteMath
import com.vayunmathur.globalesim.domain.buildActivationCode
import com.vayunmathur.globalesim.network.ProfileDto
import com.vayunmathur.globalesim.platform.EsimUiState
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.rememberMessenger

private const val TAG = "GlobalEsimHome"
private val EXPANDED_HOME_MAX_WIDTH = 960.dp
private val MIN_TOUCH_TARGET = 48.dp

/**
 * Purchase tab: your global eSIM at a glance — balance, top-up, install,
 * and Copy SIM ID for moving to another phone. Without an eSIM it shows
 * the setup terms, the first top-up, and Claim for an eSIM copied from
 * another phone. Pull down anywhere to refresh status and balance.
 *
 * Uses a single centered column on phones/medium windows and a balanced
 * two-column layout on expanded tablet/desktop windows.
 */
@Composable
fun HomeScreen(
    state: EsimUiState,
    onStartCardPurchase: (amountCents: Long, publishableKey: String?, onKey: (String) -> Unit) -> Unit,
    onStartCryptoPurchase: (Long) -> Unit,
    onClearCryptoInvoice: () -> Unit,
    onClaim: (simId: String) -> Unit,
    onRefresh: () -> Unit,
    onCardPaymentCompleted: () -> Unit = {},
    onCardPaymentCanceled: () -> Unit = {},
    onCardPaymentFailed: (String) -> Unit = {},
    /**
     * Optional test/preview seam called when a pending client secret is ready
     * to present instead of opening the native card checkout sheet.
     */
    onPresentPaymentSheet: ((secret: String) -> Unit)? = null,
    /** Clear a pending card secret that nothing can confirm anymore. */
    onAbandonCardPurchase: () -> Unit = {},
    /** Optional action to request READ_PHONE_STATE for secondary eSIM detection on multi-SIM phones. */
    onRequestSimPermission: (() -> Unit)? = null,
) {
    val messenger = rememberMessenger()
    val context = LocalContext.current
    val noEsimInstaller = stringResource(R.string.no_esim_installer)
    val simIdCopied = stringResource(R.string.sim_id_copied)
    val simIdCopyFailed = stringResource(R.string.sim_id_copy_failed)
    // Amount chosen in TopUpCard; the host fetches the intent and presents native card checkout.
    var sheetAmountCents by rememberSaveable { mutableStateOf<Long?>(null) }
    CardPaymentHost(
        state = state,
        pendingAmountCents = sheetAmountCents,
        onAmountConsumed = { sheetAmountCents = null },
        onStartCardPurchase = onStartCardPurchase,
        onCardPaymentCompleted = onCardPaymentCompleted,
        onCardPaymentCanceled = onCardPaymentCanceled,
        onCardPaymentFailed = onCardPaymentFailed,
        onPresentPaymentSheet = onPresentPaymentSheet,
        onAbandonCardPurchase = onAbandonCardPurchase,
    )
    val expanded = isExpandedWidth()
    AppScaffold(
        title = stringResource(R.string.purchase_title),
        isRefreshing = state.refreshing || !state.statusLoaded,
        onRefresh = onRefresh,
    ) { padding ->
        DesktopMaxWidthContainer(
            maxWidth = if (expanded) EXPANDED_HOME_MAX_WIDTH else DesktopContentMaxWidth,
        ) {
            val onInstall: (String) -> Unit = { full ->
                val url = "https://esimsetup.android.com/esim_qrcode_provisioning?carddata=$full"
                val intent = Intent(Intent.ACTION_VIEW, url.toUri())
                try {
                    context.startActivity(intent)
                } catch (expected: ActivityNotFoundException) {
                    Log.error(TAG, "No eSIM installer activity available", expected)
                    messenger.show(noEsimInstaller)
                } catch (expected: SecurityException) {
                    Log.error(TAG, "Denied launching eSIM installer", expected)
                    messenger.show(noEsimInstaller)
                }
            }
            val onCopySimId: (String) -> Unit = { id ->
                if (copySimId(context, id)) {
                    messenger.show(simIdCopied)
                } else {
                    messenger.show(simIdCopyFailed)
                }
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(padding)
                    .padding(16.dp),
            ) {
                if (state.statusLoaded) {
                    val trackerProfile =
                        state.profile?.takeUnless {
                            state.balanceStale && it.status == "unknown" && it.walletUsdCents == 0L
                        }
                    val showDataRemaining = trackerProfile != null && state.rates.isNotEmpty()
                    if (expanded) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                ProfileStatusCard(state)
                                if (showDataRemaining) {
                                    DataRemainingCard(
                                        walletBalanceCents = trackerProfile.walletUsdCents,
                                        rates = state.rates,
                                        activeNetwork = state.activeNetwork,
                                        modifier = Modifier.padding(top = 12.dp),
                                        onRequestSimPermission = onRequestSimPermission,
                                    )
                                }
                                state.profile?.let { profile ->
                                    ProfileActionButtons(
                                        profile = profile,
                                        simId = state.simId,
                                        onInstall = onInstall,
                                        onCopySimId = onCopySimId,
                                    )
                                }
                                ApnSetupCard(modifier = Modifier.padding(top = 12.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                PurchaseActionsSection(
                                    state = state,
                                    onBuyWithCard = { cents -> sheetAmountCents = cents },
                                    onBuyWithCrypto = onStartCryptoPurchase,
                                    onClearCryptoInvoice = onClearCryptoInvoice,
                                    onClaim = onClaim,
                                    topSpacing = false,
                                )
                            }
                        }
                    } else {
                        ProfileStatusCard(state)
                        if (showDataRemaining) {
                            DataRemainingCard(
                                walletBalanceCents = trackerProfile.walletUsdCents,
                                rates = state.rates,
                                activeNetwork = state.activeNetwork,
                                modifier = Modifier.padding(top = 12.dp),
                                onRequestSimPermission = onRequestSimPermission,
                            )
                        }
                        PurchaseActionsSection(
                            state = state,
                            onBuyWithCard = { cents -> sheetAmountCents = cents },
                            onBuyWithCrypto = onStartCryptoPurchase,
                            onClearCryptoInvoice = onClearCryptoInvoice,
                            onClaim = onClaim,
                            topSpacing = true,
                        )
                        state.profile?.let { profile ->
                            ProfileActionButtons(
                                profile = profile,
                                simId = state.simId,
                                onInstall = onInstall,
                                onCopySimId = onCopySimId,
                            )
                        }
                        ApnSetupCard(modifier = Modifier.padding(top = 12.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun PurchaseActionsSection(
    state: EsimUiState,
    onBuyWithCard: (Long) -> Unit,
    onBuyWithCrypto: (Long) -> Unit,
    onClearCryptoInvoice: () -> Unit,
    onClaim: (String) -> Unit,
    topSpacing: Boolean,
) {
    TopUpCard(
        busy = state.loading || state.pendingClientSecret != null,
        onBuyWithCard = onBuyWithCard,
        onBuyWithCrypto = onBuyWithCrypto,
        pendingInvoiceUrl = state.pendingInvoiceUrl,
        onClearCryptoInvoice = onClearCryptoInvoice,
        modifier = if (topSpacing) Modifier.padding(top = 12.dp) else Modifier,
        minPaymentCents = QuoteMath.minPaymentCents(hasProfile = state.profile != null),
    )
    if (state.profile == null && state.pendingCreditCents == 0L) {
        ClaimCard(
            busy = state.loading,
            onClaim = onClaim,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
internal fun ProfileActionButtons(
    profile: ProfileDto,
    simId: String?,
    onInstall: (String) -> Unit,
    onCopySimId: (String) -> Unit,
) {
    val activationCode = buildActivationCode(profile.activationCode, profile.smdpAddress)
    val installNotReady = stringResource(R.string.install_esim_not_ready)
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = { activationCode?.let(onInstall) },
            enabled = activationCode != null,
            modifier =
                Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = MIN_TOUCH_TARGET)
                    .semantics {
                        if (activationCode == null) {
                            stateDescription = installNotReady
                        }
                    },
        ) {
            Text(
                stringResource(R.string.install_esim),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        OutlinedButton(
            onClick = { simId?.let(onCopySimId) },
            enabled = simId != null,
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = MIN_TOUCH_TARGET),
        ) {
            Text(
                stringResource(R.string.copy_sim_id),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The SIM ID is the account's only credential: flag the clip as sensitive so it isn't previewed. */
@SuppressLint("InlinedApi") // Before Android 13 the extra is ignored; the copy still works.
private fun copySimId(
    context: Context,
    simId: String,
): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    val clip =
        ClipData.newPlainText(context.getString(R.string.sim_id), simId).apply {
            description.extras =
                PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
        }
    return try {
        clipboard.setPrimaryClip(clip)
        true
    } catch (expected: SecurityException) {
        Log.error(TAG, "Clipboard access denied while copying SIM ID", expected)
        false
    } catch (expected: IllegalStateException) {
        Log.error(TAG, "Clipboard unavailable while copying SIM ID", expected)
        false
    }
}
