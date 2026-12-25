package com.vayunmathur.globalesim.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.globalesim.domain.QuoteMath
import com.vayunmathur.globalesim.network.ProfileDto
import com.vayunmathur.globalesim.platform.EsimUiState
import com.vayunmathur.library.ui.DynamicTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** HomeScreen states and TopUpCard/ClaimCard interactions. */
@RunWith(RobolectricTestRunner::class)
class HomeTopUpComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun home(
        state: EsimUiState,
        onClaim: (String) -> Unit = {},
        onStartCryptoPurchase: (Long) -> Unit = {},
    ) {
        composeRule.setContent {
            DynamicTheme {
                HomeScreen(
                    state = state,
                    onStartCardPurchase = { _, _, _ -> },
                    onStartCryptoPurchase = onStartCryptoPurchase,
                    onClearCryptoInvoice = {},
                    onClaim = onClaim,
                    onRefresh = {},
                )
            }
        }
    }

    @Test fun loadingScreenKeepsPurchaseTitleWithoutEmptyState() {
        composeRule.setContent { DynamicTheme { GlobalEsimLoadingScreen() } }
        composeRule.onNodeWithText("Purchase").assertIsDisplayed()
        composeRule.onNodeWithText("One global eSIM for 200+ countries").assertDoesNotExist()
    }

    @Test fun loadingStateShowsPurchaseShell() {
        home(EsimUiState(statusLoaded = false))
        composeRule.onNodeWithText("Purchase").assertIsDisplayed()
        composeRule.onNodeWithText("One global eSIM for 200+ countries").assertDoesNotExist()
    }

    @Test fun noProfileShowsSetupTermsAndClaim() {
        var claimed: String? = null
        home(EsimUiState(statusLoaded = true), onClaim = { claimed = it })
        composeRule.onNodeWithText("One global eSIM for 200+ countries").assertIsDisplayed()
        composeRule.onNodeWithText("$3 one-time setup fee").assertIsDisplayed()
        composeRule.onNodeWithText("Deducted from your first top-up ($10 min).").assertIsDisplayed()
        composeRule.onNodeWithText("Top up amount (USD)").assertIsDisplayed()
        composeRule
            .onNodeWithText(
                "Displayed balance may round down by a few cents, and some networks may require enough balance to cover 1 GB of data.",
            ).assertIsDisplayed()
        composeRule.onAllNodes(hasSetTextAction())[1].performTextInput("  sim-abc  ")
        composeRule.onNodeWithText("  sim-abc  ").assertExists()
        composeRule
            .onNode(
                androidx.compose.ui.test
                    .hasText("Claim eSIM") and
                    androidx.compose.ui.test
                        .hasClickAction(),
            ).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals("sim-abc", claimed)
    }

    @Test fun pendingCreditShowsCreatingMessage() {
        home(EsimUiState(statusLoaded = true, pendingCreditCents = 500L))
        composeRule.onNodeWithText("Payment received").assertIsDisplayed()
        composeRule.onNodeWithText("Creating your eSIM…").assertIsDisplayed()
    }

    @Test fun profileShowsBalanceAndActions() {
        home(
            EsimUiState(
                statusLoaded = true,
                simId = "sim-xyz",
                profile =
                    ProfileDto(
                        iccid = "8901",
                        status = "active",
                        walletUsdCents = 1234L,
                        activationCode = "CODE1",
                        smdpAddress = "smdp.example",
                    ),
            ),
        )
        composeRule.onNodeWithText("$12.34").assertIsDisplayed()
        composeRule.onNodeWithText("Balance · Active").assertIsDisplayed()
        composeRule.onNodeWithText("Install eSIM").assertIsDisplayed()
        composeRule.onNodeWithText("Copy SIM ID").assertIsDisplayed()
    }

    @Test fun profileStaleUnknownBalanceIsDash() {
        home(
            EsimUiState(
                statusLoaded = true,
                balanceStale = true,
                profile = ProfileDto(iccid = "1", status = "unknown", walletUsdCents = 0L),
                pendingCreditCents = 200L,
            ),
        )
        composeRule.onNodeWithText("—").assertIsDisplayed()
        composeRule.onNodeWithText("$2.00 on its way").assertIsDisplayed()
    }

    private fun assertStatusLabel(
        status: String,
        label: String,
    ) {
        home(
            EsimUiState(
                statusLoaded = true,
                profile = ProfileDto(iccid = "1", status = status, walletUsdCents = 100L),
            ),
        )
        composeRule.onNodeWithText(label).assertIsDisplayed()
    }

    @Test fun statusPendingIsActivating() = assertStatusLabel("pending", "Balance · Activating")

    @Test fun statusSuspendedIsPaused() = assertStatusLabel("suspended", "Balance · Paused")

    @Test fun statusTerminated() = assertStatusLabel("terminated", "Balance · Terminated")

    @Test fun statusUnknownIsChecking() = assertStatusLabel("unknown", "Balance · Checking…")

    @Test fun statusCustomIsCapitalized() = assertStatusLabel("weird", "Balance · Weird")

    @Test fun profileWithoutActivationCodeHasInstallDisabled() {
        // The server profile exists before its activation fields do
        // (ProfileDto defaults both to ""), so Install must stay disabled
        // until a complete LPA code can be built — tapping it used to hand
        // the installer a fabricated "LPA:1$$…" string and strand the user
        // on a manual-entry page.
        home(
            EsimUiState(
                statusLoaded = true,
                simId = "sim-xyz",
                profile = ProfileDto(iccid = "8901", status = "pending", walletUsdCents = 200L),
            ),
        )
        composeRule.onNodeWithText("Balance · Activating").assertIsDisplayed()
        composeRule.onNodeWithText("Install eSIM").assertIsNotEnabled()
    }

    @Test fun profileInstallAndCopyActions() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        home(
            EsimUiState(
                statusLoaded = true,
                simId = "sim-copy-me",
                profile =
                    ProfileDto(
                        iccid = "8901",
                        status = "active",
                        walletUsdCents = 100L,
                        activationCode = "CODE9",
                        smdpAddress = "smdp.example",
                    ),
            ),
        )
        composeRule.onNodeWithText("Install eSIM").performClick()
        val intent = Shadows.shadowOf(ctx as android.app.Application).nextStartedActivity
        assertTrue(intent.data.toString().contains("esim_qrcode_provisioning"), "${intent.data}")
        assertTrue(intent.data.toString().contains("LPA:1\$smdp.example\$CODE9"), "${intent.data}")
        composeRule.onNodeWithText("Copy SIM ID").performClick()
        val clipboard = ctx.getSystemService(android.content.ClipboardManager::class.java)
        assertEquals(
            "sim-copy-me",
            clipboard.primaryClip
                ?.getItemAt(0)
                ?.text
                ?.toString(),
        )
    }

    @Test fun firstPurchaseRejectsFiveAndAcceptsTen() {
        var card: Long? = null
        var crypto: Long? = null
        composeRule.setContent {
            DynamicTheme {
                TopUpCard(
                    busy = false,
                    onBuyWithCard = { card = it },
                    onBuyWithCrypto = { crypto = it },
                    pendingInvoiceUrl = null,
                    onClearCryptoInvoice = {},
                    minPaymentCents = QuoteMath.minPaymentCents(hasProfile = false),
                )
            }
        }
        // $5 is below the $10 first-purchase minimum.
        composeRule.onNode(hasSetTextAction()).performTextInput("5")
        composeRule.onNodeWithText("Minimum $10.00.").assertIsDisplayed()
        composeRule.onNodeWithText("Card").assertIsNotEnabled()
        composeRule.onNodeWithText("Crypto").assertIsNotEnabled()
        // $10 clears the error and enables both rails.
        composeRule.onNode(hasSetTextAction()).performTextReplacement("10")
        composeRule.onNodeWithText("Minimum $10.00.").assertDoesNotExist()
        composeRule.onNodeWithText("Card").assertIsEnabled().performClick()
        assertEquals(1000L, card)
        composeRule.onNodeWithText("Crypto").assertIsEnabled().performClick()
        assertEquals(1000L, crypto)
    }

    @Test fun homeFirstPurchaseEnforcesTenDollarMinimum() {
        var crypto: Long? = null
        home(EsimUiState(statusLoaded = true), onStartCryptoPurchase = { crypto = it })
        val amountField = composeRule.onAllNodes(hasSetTextAction())[0]
        amountField.performTextInput("5")
        composeRule.onNodeWithText("Minimum $10.00.").assertIsDisplayed()
        composeRule.onNodeWithText("Crypto").assertIsNotEnabled()
        amountField.performTextReplacement("10")
        composeRule.onNodeWithText("Crypto").assertIsEnabled().performClick()
        assertEquals(1000L, crypto)
    }

    @Test fun homeRepeatTopUpAcceptsFiveDollars() {
        var crypto: Long? = null
        home(
            EsimUiState(
                statusLoaded = true,
                simId = "sim-xyz",
                profile = ProfileDto(iccid = "8901", status = "active", walletUsdCents = 1234L),
            ),
            onStartCryptoPurchase = { crypto = it },
        )
        val amountField = composeRule.onNode(hasSetTextAction())
        amountField.performTextInput("3")
        composeRule.onNodeWithText("Minimum $5.00.").assertIsDisplayed()
        composeRule.onNodeWithText("Crypto").assertIsNotEnabled()
        amountField.performTextReplacement("5")
        composeRule.onNodeWithText("Minimum $5.00.").assertDoesNotExist()
        composeRule.onNodeWithText("Crypto").assertIsEnabled().performClick()
        assertEquals(500L, crypto)
    }

    @Test fun topUpAmountValidationAndBuy() {
        var card: Long? = null
        var crypto: Long? = null
        composeRule.setContent {
            DynamicTheme {
                TopUpCard(
                    busy = false,
                    onBuyWithCard = { card = it },
                    onBuyWithCrypto = { crypto = it },
                    pendingInvoiceUrl = null,
                    onClearCryptoInvoice = {},
                    minPaymentCents = QuoteMath.minPaymentCents(hasProfile = true),
                )
            }
        }
        // Too small for repeat top-up.
        composeRule.onNode(hasSetTextAction()).performTextInput("3")
        composeRule.onNodeWithText("Minimum $5.00.").assertIsDisplayed()
        // $5 is accepted on repeat top-up.
        composeRule.onNode(hasSetTextAction()).performTextReplacement("5")
        composeRule.onNodeWithText("Card").performClick()
        assertEquals(500L, card)
        // Valid amount enables both rails.
        composeRule.onNode(hasSetTextAction()).performTextReplacement("12.50")
        composeRule.onNodeWithText("Card").performClick()
        assertEquals(1250L, card)
        composeRule.onNodeWithText("Crypto").performClick()
        assertEquals(1250L, crypto)
    }

    @Test fun topUpInvalidAndTooLargeAmounts() {
        composeRule.setContent {
            DynamicTheme {
                TopUpCard(
                    busy = false,
                    onBuyWithCard = {},
                    onBuyWithCrypto = {},
                    pendingInvoiceUrl = null,
                    onClearCryptoInvoice = {},
                )
            }
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("abc")
        // Non-numeric input filters to blank through QuoteMath parsing; type digits beyond max.
        composeRule.onNode(hasSetTextAction()).performTextReplacement("25")
        composeRule.onNodeWithText("Maximum $20.00.").assertIsDisplayed()
    }

    @Test fun topUpPendingInvoiceRow() {
        var cleared = 0
        composeRule.setContent {
            DynamicTheme {
                TopUpCard(
                    busy = false,
                    onBuyWithCard = {},
                    onBuyWithCrypto = {},
                    pendingInvoiceUrl = "https://pay.example/invoice",
                    onClearCryptoInvoice = { cleared++ },
                )
            }
        }
        composeRule.onNodeWithText("Reopen checkout").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        assertEquals(1, cleared)
        assertTrue(true)
    }
}
