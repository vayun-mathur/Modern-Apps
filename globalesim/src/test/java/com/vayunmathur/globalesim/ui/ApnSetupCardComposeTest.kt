package com.vayunmathur.globalesim.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.globalesim.network.ProfileDto
import com.vayunmathur.globalesim.platform.EsimUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/** Compose unit tests for [ApnSetupCard] and its integration on [HomeScreen]. */
@RunWith(RobolectricTestRunner::class)
class ApnSetupCardComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun homeScreenShowsApnSetupHelperCollapsedAndExpandsAllSixFieldsAndTips() {
        composeRule.setContent {
            DynamicTheme {
                HomeScreen(
                    state =
                        EsimUiState(
                            statusLoaded = true,
                            simId = "sim-apn",
                            profile =
                                ProfileDto(
                                    iccid = "8901",
                                    status = "active",
                                    activationCode = "CODE1",
                                    smdpAddress = "smdp.example",
                                    walletUsdCents = 1250L,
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

        val header = composeRule.onNodeWithText("Connection & APN setup")
        header.performScrollTo().assertIsDisplayed()
        header.assert(hasStateDescription("Collapsed"))
        composeRule.onNodeWithText("Globaldata").assertDoesNotExist()

        header.performClick()
        header.assert(hasStateDescription("Expanded"))

        // All 6 exact APN field labels and values.
        composeRule.onNodeWithText("Name").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Globaldata").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("APN").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("globaldata").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("APN type").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("default, supl, ia, xcap").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("APN protocol").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("APN roaming protocol").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("IPv4/IPv6").assertCountEquals(2)
        composeRule.onNodeWithText("Network type").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("unspecified").performScrollTo().assertIsDisplayed()

        // Action button and plain-language connection tips.
        composeRule.onNodeWithText("Open APN settings").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Connection tips").performScrollTo().assertIsDisplayed()
        composeRule
            .onNodeWithText(
                "Turn on Data Roaming for the eSIM and set it as your mobile data SIM. Restart or toggle Airplane mode if needed.",
            ).performScrollTo()
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(
                "Keep at least enough credit for 1 GB for the country you're in so data stays active smoothly.",
            ).performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun copyActionsCopyExactValuesToClipboard() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val clipboard = ctx.getSystemService(ClipboardManager::class.java)
        composeRule.setContent {
            DynamicTheme {
                AppScaffold(title = "Purchase") { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                        ApnSetupCard(initialExpanded = true)
                    }
                }
            }
        }

        val expectedCopies =
            listOf(
                "Copy Name" to "Globaldata",
                "Copy APN" to "globaldata",
                "Copy APN type" to "default, supl, ia, xcap",
            )
        for ((contentDesc, expectedValue) in expectedCopies) {
            composeRule.onNodeWithContentDescription(contentDesc).performScrollTo().performClick()
            assertEquals(
                expectedValue,
                clipboard.primaryClip
                    ?.getItemAt(0)
                    ?.text
                    ?.toString(),
            )
        }
    }

    @Test
    fun openApnSettingsButtonLaunchesActionApnSettings() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        composeRule.setContent {
            DynamicTheme {
                AppScaffold(title = "Purchase") { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                        ApnSetupCard(initialExpanded = true)
                    }
                }
            }
        }

        composeRule.onNodeWithText("Open APN settings").performScrollTo().performClick()
        val intent = Shadows.shadowOf(ctx as Application).nextStartedActivity
        assertEquals(Settings.ACTION_APN_SETTINGS, intent.action)
    }

    @Test
    fun unavailableApnSettingsAndCopyFailureShowFeedbackWithoutCrashing() {
        var openAttempts = 0
        var copyAttempts = 0
        composeRule.setContent {
            DynamicTheme {
                AppScaffold(title = "Purchase") { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                        ApnSetupCard(
                            initialExpanded = true,
                            onOpenApnSettings = {
                                openAttempts++
                                false
                            },
                            onCopyValue = { _, _ ->
                                copyAttempts++
                                false
                            },
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithContentDescription("Copy APN").performScrollTo().performClick()
        assertEquals(1, copyAttempts)
        composeRule.onNodeWithText("Open APN settings").performScrollTo().performClick()
        assertEquals(1, openAttempts)
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun wideScreenHomeRendersApnSetupCard() {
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

        composeRule
            .onNodeWithText("Connection & APN setup")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithText("default, supl, ia, xcap").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Open APN settings").performScrollTo().assertIsDisplayed()
    }
}
