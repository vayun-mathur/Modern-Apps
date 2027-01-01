package com.vayunmathur.globalesim.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.globalesim.R
import com.vayunmathur.globalesim.domain.ActiveNetworkInfo
import com.vayunmathur.globalesim.domain.QuoteMath
import com.vayunmathur.globalesim.network.NetworkDto
import com.vayunmathur.globalesim.network.ProfileDto
import com.vayunmathur.globalesim.network.RateDto
import com.vayunmathur.globalesim.platform.EsimUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.IconSim
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.PagerTab
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.ui.Text

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val DEMO_INVOICE_URL = "https://nowpayments.io/payment/?iid=demo"

/**
 * Translator-context previews (`group = "translate"`) covering every UI state
 * not shown in the store-listing captures: setup/claim, provisioning, profile
 * statuses, top-up validation errors, expanded/empty pricing states, card
 * payment checkout + validation errors, and messenger snackbars.
 */
class TranslatePreviews {
    private val demoProfile =
        ProfileDto(
            iccid = "8999201200000000001",
            status = "active",
            activationCode = "LPA:1\$demo.example\$CODE",
            smdpAddress = "demo.example",
            walletUsdCents = 1250,
        )

    private val usRate =
        RateDto(
            countryCode = "US",
            countryName = "United States",
            pricePerGbUsdCents = 87,
            networks =
                listOf(
                    NetworkDto("T-Mobile USA", 87),
                    NetworkDto("AT&T", 128),
                    NetworkDto("Verizon Wireless", 165),
                ),
        )

    private val jpRate =
        RateDto(
            countryCode = "JP",
            countryName = "Japan",
            pricePerGbUsdCents = 138,
            networks =
                listOf(
                    NetworkDto("KDDI Corporation", 138),
                    NetworkDto("Rakuten", 170),
                ),
        )

    private val frRate = RateDto("FR", "France", 52)

    private val demoRates = listOf(usRate, jpRate, frRate)

    @PreviewTest
    @Preview(name = "90-setup-and-claim", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90SetupAndClaim() {
        DynamicTheme(darkTheme = true) {
            TabbedPagerScaffold(
                tabs =
                    listOf(
                        PagerTab(
                            label = stringResource(R.string.purchase_title),
                            icon = { IconSim() },
                        ) {
                            DemoHomeScreen(EsimUiState(statusLoaded = true))
                        },
                        PagerTab(
                            label = stringResource(R.string.pricing_title),
                            icon = { IconGlobe() },
                        ) {
                            PricingScreen(state = EsimUiState(rates = demoRates), onRefresh = {})
                        },
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-provisioning-crypto", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91ProvisioningCrypto() {
        DynamicTheme(darkTheme = true) {
            DemoHomeScreen(
                EsimUiState(
                    statusLoaded = true,
                    pendingCreditCents = 500L,
                    pendingInvoiceUrl = DEMO_INVOICE_URL,
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-profile-statuses", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92ProfileStatuses() {
        DynamicTheme(darkTheme = true) {
            val activeLabel = stringResource(R.string.status_active)
            val activatingLabel = stringResource(R.string.status_activating)
            val pausedLabel = stringResource(R.string.status_paused)
            val terminatedLabel = stringResource(R.string.status_terminated)
            val checkingLabel = stringResource(R.string.status_checking)
            val installNotReady = stringResource(R.string.install_esim_not_ready)
            AppScaffold(title = stringResource(R.string.purchase_title)) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProfileStatusCard(
                        state =
                            EsimUiState(
                                statusLoaded = true,
                                profile = demoProfile,
                                balanceStale = true,
                                pendingCreditCents = 500L,
                            ),
                        modifier = Modifier.semantics { contentDescription = activeLabel },
                    )
                    ProfileStatusCard(
                        state =
                            EsimUiState(
                                statusLoaded = true,
                                profile = demoProfile.copy(status = "pending", walletUsdCents = 200L),
                            ),
                        modifier = Modifier.semantics { contentDescription = activatingLabel },
                    )
                    ProfileStatusCard(
                        state =
                            EsimUiState(
                                statusLoaded = true,
                                profile = demoProfile.copy(status = "suspended", walletUsdCents = 850L),
                            ),
                        modifier = Modifier.semantics { contentDescription = pausedLabel },
                    )
                    ProfileStatusCard(
                        state =
                            EsimUiState(
                                statusLoaded = true,
                                profile = demoProfile.copy(status = "terminated", walletUsdCents = 0L),
                            ),
                        modifier = Modifier.semantics { contentDescription = terminatedLabel },
                    )
                    ProfileStatusCard(
                        state =
                            EsimUiState(
                                statusLoaded = true,
                                profile = demoProfile.copy(status = "unknown", walletUsdCents = 0L),
                                balanceStale = true,
                            ),
                        modifier = Modifier.semantics { contentDescription = checkingLabel },
                    )
                    Box(Modifier.semantics { contentDescription = installNotReady }) {
                        ProfileActionButtons(
                            profile = demoProfile.copy(activationCode = "", smdpAddress = ""),
                            simId = "demo",
                            onInstall = {},
                            onCopySimId = {},
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-topup-errors", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93TopUpErrors() {
        DynamicTheme(darkTheme = true) {
            val cryptoBonusDesc = stringResource(R.string.crypto_bonus_description)
            val pendingCheckoutDesc = stringResource(R.string.pending_crypto_checkout)
            AppScaffold(title = stringResource(R.string.purchase_title)) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TopUpCard(
                        busy = false,
                        onBuyWithCard = {},
                        onBuyWithCrypto = {},
                        pendingInvoiceUrl = null,
                        onClearCryptoInvoice = {},
                        modifier = Modifier.semantics { contentDescription = cryptoBonusDesc },
                        initialAmountText = "abc",
                    )
                    TopUpCard(
                        busy = false,
                        onBuyWithCard = {},
                        onBuyWithCrypto = {},
                        pendingInvoiceUrl = null,
                        onClearCryptoInvoice = {},
                        minPaymentCents = QuoteMath.FIRST_PAYMENT_MIN_CENTS,
                        initialAmountText = "5",
                    )
                    TopUpCard(
                        busy = false,
                        onBuyWithCard = {},
                        onBuyWithCrypto = {},
                        pendingInvoiceUrl = DEMO_INVOICE_URL,
                        onClearCryptoInvoice = {},
                        modifier = Modifier.semantics { contentDescription = pendingCheckoutDesc },
                        initialAmountText = "50",
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-pricing-expanded", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94PricingExpanded() {
        DynamicTheme(darkTheme = true) {
            val expandedLabel = stringResource(R.string.pricing_expanded)
            val collapsedLabel = stringResource(R.string.pricing_collapsed)
            val expandCarriers = stringResource(R.string.pricing_expand_carriers)
            val collapseCarriers = stringResource(R.string.pricing_collapse_carriers)
            AppScaffold(title = stringResource(R.string.pricing_title)) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.semantics { contentDescription = expandedLabel }) {
                        Box(Modifier.semantics { contentDescription = collapseCarriers }) {
                            CountryRateCard(rate = usRate, isExpanded = true, onToggle = {})
                        }
                    }
                    CountryRateCard(rate = frRate, isExpanded = true, onToggle = {})
                    Box(Modifier.semantics { contentDescription = collapsedLabel }) {
                        Box(Modifier.semantics { contentDescription = expandCarriers }) {
                            CountryRateCard(rate = jpRate, isExpanded = false, onToggle = {})
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-pricing-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95PricingEmpty() {
        DynamicTheme(darkTheme = true) {
            PricingScreen(
                state = EsimUiState(rates = emptyList(), ratesRefreshing = false),
                onRefresh = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-pricing-no-matches", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96PricingNoMatches() {
        DynamicTheme(darkTheme = true) {
            PricingScreen(
                state = EsimUiState(rates = demoRates, ratesRefreshing = false),
                onRefresh = {},
                initialQuery = "Atlantis",
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-card-payment", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97CardPayment() {
        DynamicTheme(darkTheme = true) {
            HomeWithSnackbars(
                state = EsimUiState(statusLoaded = true, simId = "demo", profile = demoProfile),
                messages = listOf(stringResource(R.string.pay_amount, QuoteMath.formatCents(1000L))),
            )
        }
    }

    @PreviewTest
    @Preview(name = "98b-apn-setup", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98bApnSetup() {
        DynamicTheme(darkTheme = true) {
            val expandedLabel = stringResource(R.string.apn_setup_expanded)
            val collapsedLabel = stringResource(R.string.apn_setup_collapsed)
            val expandAction = stringResource(R.string.apn_setup_expand)
            val collapseAction = stringResource(R.string.apn_setup_collapse)
            AppScaffold(title = stringResource(R.string.purchase_title)) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.semantics { contentDescription = expandedLabel }) {
                        Box(Modifier.semantics { contentDescription = collapseAction }) {
                            ApnSetupCard(initialExpanded = true)
                        }
                    }
                    Box(Modifier.semantics { contentDescription = collapsedLabel }) {
                        Box(Modifier.semantics { contentDescription = expandAction }) {
                            ApnSetupCard(initialExpanded = false)
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "98c-data-remaining-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98cDataRemainingStates() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.purchase_title)) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DataRemainingCard(
                        walletBalanceCents = 600L,
                        rates = demoRates,
                        activeNetwork =
                            ActiveNetworkInfo(
                                countryIso = "US",
                                operatorName = "T-Mobile US 5G",
                                mccMnc = "310260",
                                isMultiSim = true,
                                hasPhoneStatePermission = false,
                            ),
                        onRequestSimPermission = {},
                    )
                    DataRemainingCard(
                        walletBalanceCents = 700L,
                        rates = demoRates,
                        activeNetwork = ActiveNetworkInfo(countryIso = "US", operatorName = "Unknown Carrier"),
                    )
                    DataRemainingCard(
                        walletBalanceCents = 0L,
                        rates = demoRates,
                        activeNetwork = ActiveNetworkInfo(countryIso = "FR"),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "98d-data-remaining-fallbacks", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98dDataRemainingFallbacks() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.purchase_title)) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DataRemainingCard(
                        walletBalanceCents = 700L,
                        rates = demoRates,
                        activeNetwork = ActiveNetworkInfo(fallbackCountryIso = "US"),
                    )
                    DataRemainingCard(
                        walletBalanceCents = 700L,
                        rates = demoRates,
                        activeNetwork = ActiveNetworkInfo(),
                    )
                    DataRemainingCard(
                        walletBalanceCents = 700L,
                        rates = emptyList(),
                        activeNetwork = ActiveNetworkInfo(countryIso = "US"),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99a-payment-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aPaymentSnackbars() {
        DynamicTheme(darkTheme = true) {
            HomeWithSnackbars(
                state = EsimUiState(statusLoaded = true, simId = "demo", profile = demoProfile),
                messages =
                    listOf(
                        stringResource(R.string.payment_complete),
                        stringResource(R.string.payment_failed),
                        stringResource(R.string.payment_not_detected),
                        stringResource(
                            R.string.payment_amount_bounds,
                            QuoteMath.formatCents(QuoteMath.FIRST_PAYMENT_MIN_CENTS),
                            QuoteMath.formatCents(QuoteMath.PAYMENT_MAX_CENTS),
                        ),
                        stringResource(R.string.crypto_checkout_reopened),
                        stringResource(R.string.crypto_payment_in_progress),
                        stringResource(R.string.no_app_found),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "99b-account-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bAccountSnackbars() {
        DynamicTheme(darkTheme = true) {
            HomeWithSnackbars(
                state = EsimUiState(statusLoaded = true, simId = "demo", profile = demoProfile),
                messages =
                    listOf(
                        stringResource(R.string.no_esim_installer),
                        stringResource(R.string.sim_id_copied),
                        stringResource(R.string.sim_id_copy_failed),
                        stringResource(R.string.esim_claimed),
                        stringResource(R.string.invalid_sim_id),
                        stringResource(R.string.sim_id_not_found),
                        stringResource(R.string.esim_already_on_phone),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "99c-apn-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cApnSnackbars() {
        DynamicTheme(darkTheme = true) {
            HomeWithSnackbars(
                state = EsimUiState(statusLoaded = true, simId = "demo", profile = demoProfile),
                messages =
                    listOf(
                        stringResource(R.string.apn_value_copied, stringResource(R.string.apn_field_apn)),
                        stringResource(R.string.apn_copy_failed),
                        stringResource(R.string.apn_settings_unavailable),
                    ),
            )
        }
    }

    @Composable
    private fun DemoHomeScreen(state: EsimUiState) {
        HomeScreen(
            state = state,
            onStartCardPurchase = { _, _, _ -> },
            onStartCryptoPurchase = {},
            onClearCryptoInvoice = {},
            onClaim = {},
            onRefresh = {},
            onPresentPaymentSheet = {},
        )
    }

    @Composable
    private fun HomeWithSnackbars(
        state: EsimUiState,
        messages: List<String>,
    ) {
        Box(Modifier.fillMaxSize()) {
            DemoHomeScreen(state)
            Column(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                messages.forEach { message ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        shadowElevation = 6.dp,
                    ) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }
}
