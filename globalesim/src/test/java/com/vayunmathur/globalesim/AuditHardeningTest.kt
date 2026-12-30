package com.vayunmathur.globalesim

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.globalesim.network.AccountRequest
import com.vayunmathur.globalesim.network.NetworkDto
import com.vayunmathur.globalesim.network.NowPayInvoiceRequest
import com.vayunmathur.globalesim.network.NowPayInvoiceResponse
import com.vayunmathur.globalesim.network.ProfileDto
import com.vayunmathur.globalesim.network.RateDto
import com.vayunmathur.globalesim.network.StatusResponse
import com.vayunmathur.globalesim.network.StripeIntentRequest
import com.vayunmathur.globalesim.network.StripeIntentResponse
import com.vayunmathur.globalesim.network.TransferInRequest
import com.vayunmathur.globalesim.platform.EsimUiState
import com.vayunmathur.globalesim.ui.HomeScreen
import com.vayunmathur.globalesim.ui.PricingScreen
import com.vayunmathur.library.ui.DynamicTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Security redaction, wide-screen adaptive layouts, and TalkBack semantics tests. */
@RunWith(RobolectricTestRunner::class)
class AuditHardeningTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun sensitiveDtosAndStateRedactSecretsInToString() {
        val checkoutReq =
            com.vayunmathur.library.ui.StripeCheckoutRequest(
                clientSecret = "pi_123_secret_4242987",
                publishableKey = "pk_test_1234567890",
                merchantDisplayName = "Global eSIM",
            )
        assertFalse(checkoutReq.toString().contains("4242987"))

        val profile =
            ProfileDto(
                iccid = "89990001234567890",
                status = "active",
                activationCode = "LPA:1\$smdp.example\$SECRET_MATCH",
                smdpAddress = "smdp.example",
                walletUsdCents = 1000L,
            )
        assertFalse(profile.toString().contains("89990001234567890"))
        assertFalse(profile.toString().contains("SECRET_MATCH"))

        val intentRes = StripeIntentResponse("pi_123_secret_abc")
        assertFalse(intentRes.toString().contains("pi_123_secret_abc"))

        val accReq = AccountRequest("sim-secret-uuid")
        assertFalse(accReq.toString().contains("sim-secret-uuid"))

        val transferReq = TransferInRequest("old-sim-secret", "new-sim-secret")
        assertFalse(transferReq.toString().contains("old-sim-secret"))
        assertFalse(transferReq.toString().contains("new-sim-secret"))

        val stripeReq = StripeIntentRequest("acc-secret", 500L)
        assertFalse(stripeReq.toString().contains("acc-secret"))

        val nowReq = NowPayInvoiceRequest("acc-secret", 500L)
        assertFalse(nowReq.toString().contains("acc-secret"))

        val nowRes = NowPayInvoiceResponse(invoiceUrl = "https://pay.example/?token=secret", invoiceId = "inv-1")
        assertFalse(nowRes.toString().contains("token=secret"))

        val status = StatusResponse(profile = profile, pendingInvoiceUrl = "https://pay.example/?token=secret")
        assertFalse(status.toString().contains("token=secret"))
        assertFalse(status.toString().contains("SECRET_MATCH"))

        val uiState =
            EsimUiState(
                simId = "sim-bearer-id",
                pendingClientSecret = "pi_secret_xyz",
                pendingInvoiceUrl = "https://pay.example/?iid=999",
            )
        assertFalse(uiState.toString().contains("sim-bearer-id"))
        assertFalse(uiState.toString().contains("pi_secret_xyz"))
        assertFalse(uiState.toString().contains("iid=999"))
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun pricingScreenRendersGridAndAccessibilityStateOnWideScreen() {
        val rates =
            listOf(
                RateDto("US", "United States", 87L, listOf(NetworkDto("T-Mobile", 87L))),
                RateDto("JP", "Japan", 138L, listOf(NetworkDto("KDDI", 138L))),
            )
        composeRule.setContent {
            DynamicTheme {
                PricingScreen(state = EsimUiState(rates = rates), onRefresh = {})
            }
        }
        composeRule.onNodeWithText("United States").assertIsDisplayed()
        composeRule.onNodeWithText("Japan").assertIsDisplayed()
        composeRule.onNodeWithText("United States").assert(hasStateDescription("Collapsed"))
        composeRule.onNodeWithText("United States").performClick()
        composeRule.onNodeWithText("United States").assert(hasStateDescription("Expanded"))
        composeRule.onNodeWithText("T-Mobile").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun homeScreenRendersTwoColumnLayoutAndLiveRegionOnExpandedScreen() {
        composeRule.setContent {
            DynamicTheme {
                HomeScreen(
                    state =
                        EsimUiState(
                            statusLoaded = true,
                            simId = "sim-wide",
                            profile =
                                ProfileDto(
                                    iccid = "8901",
                                    status = "active",
                                    activationCode = "CODE1",
                                    smdpAddress = "smdp.example",
                                    walletUsdCents = 1500L,
                                ),
                        ),
                    onStartCardPurchase = { _, _, _ -> },
                    onStartCryptoPurchase = {},
                    onClearCryptoInvoice = {},
                    onClaim = {},
                    onRefresh = {},
                )
            }
        }
        composeRule.onNodeWithText("$15.00").assertIsDisplayed()
        composeRule.onNodeWithText("Top up amount (USD)").assertIsDisplayed()
        composeRule.onNodeWithText("Install eSIM").assertIsDisplayed()
        composeRule.onNodeWithText("Copy SIM ID").assertIsDisplayed()
        assertTrue(
            composeRule
                .onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
    }
}
