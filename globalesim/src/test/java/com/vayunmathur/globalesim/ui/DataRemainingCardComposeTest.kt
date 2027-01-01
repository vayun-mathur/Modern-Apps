package com.vayunmathur.globalesim.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.globalesim.domain.ActiveNetworkInfo
import com.vayunmathur.globalesim.network.NetworkDto
import com.vayunmathur.globalesim.network.ProfileDto
import com.vayunmathur.globalesim.network.RateDto
import com.vayunmathur.globalesim.platform.EsimUiState
import com.vayunmathur.library.ui.DynamicTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

/** Compose unit tests for [DataRemainingCard] and its integration on [HomeScreen]. */
@RunWith(RobolectricTestRunner::class)
class DataRemainingCardComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val demoRates =
        listOf(
            RateDto(
                countryCode = "US",
                countryName = "United States",
                pricePerGbUsdCents = 125L,
                networks =
                    listOf(
                        NetworkDto("T-Mobile USA", 125L),
                        NetworkDto("Verizon Wireless", 200L),
                    ),
            ),
            RateDto(countryCode = "FR", countryName = "France", pricePerGbUsdCents = 50L),
        )

    @Test
    fun exactCarrierMatchRendersHeadlineGaugeAndRateSubtitle() {
        var permissionRequested = 0
        composeRule.setContent {
            DynamicTheme {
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
                    onRequestSimPermission = { permissionRequested++ },
                )
            }
        }

        composeRule.onNodeWithText("Estimated data remaining").assertIsDisplayed()
        composeRule.onNodeWithText("~4.8 GB remaining").assertIsDisplayed()
        composeRule.onNodeWithText("On T-Mobile USA (US) · $1.25 / GB").assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription("~4.8 GB remaining, 60% of $10.00 balance tier")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Allow SIM access").assertIsDisplayed().performClick()
        assertEquals(1, permissionRequested)
    }

    @Test
    fun rangeFallbackRendersMinMaxRangeWithoutSimPermissionChipOnSingleSim() {
        composeRule.setContent {
            DynamicTheme {
                DataRemainingCard(
                    walletBalanceCents = 1000L,
                    rates = demoRates,
                    activeNetwork =
                        ActiveNetworkInfo(
                            countryIso = "US",
                            operatorName = "Unlisted Carrier",
                            isMultiSim = false,
                            hasPhoneStatePermission = false,
                        ),
                    onRequestSimPermission = {},
                )
            }
        }

        composeRule.onNodeWithText("~5.0–8.0 GB remaining").assertIsDisplayed()
        composeRule.onNodeWithText("In United States · $1.25–$2.00 / GB").assertIsDisplayed()
        composeRule.onNodeWithText("Allow SIM access").assertDoesNotExist()
    }

    @Test
    fun zeroBalanceRendersZeroMbAndZeroPercentGauge() {
        composeRule.setContent {
            DynamicTheme {
                DataRemainingCard(
                    walletBalanceCents = 0L,
                    rates = demoRates,
                    activeNetwork = ActiveNetworkInfo(countryIso = "US", operatorName = "T-Mobile"),
                )
            }
        }

        composeRule.onNodeWithText("0 MB remaining").assertIsDisplayed()
        composeRule.onNodeWithText("On T-Mobile USA (US) · $1.25 / GB").assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription("0 MB remaining, 0% of $10.00 balance tier")
            .assertIsDisplayed()
    }

    @Test
    fun localeFallbackAndUnavailableStatesRenderCleanly() {
        composeRule.setContent {
            DynamicTheme {
                DataRemainingCard(
                    walletBalanceCents = 80L,
                    rates = demoRates,
                    activeNetwork = ActiveNetworkInfo(fallbackCountryIso = "US"),
                )
            }
        }

        composeRule.onNodeWithText("~400–640 MB remaining").assertIsDisplayed()
        composeRule
            .onNodeWithText("No mobile network · est. for United States (from $1.25 / GB)")
            .assertIsDisplayed()
    }

    @Test
    fun homeScreenShowsDataRemainingCardForActiveProfile() {
        composeRule.setContent {
            DynamicTheme {
                HomeScreen(
                    state =
                        EsimUiState(
                            statusLoaded = true,
                            simId = "sim-tracker",
                            profile =
                                ProfileDto(
                                    iccid = "8901",
                                    status = "active",
                                    walletUsdCents = 600L,
                                    activationCode = "CODE1",
                                    smdpAddress = "smdp.example",
                                ),
                            rates = demoRates,
                            activeNetwork = ActiveNetworkInfo(countryIso = "US", operatorName = "T-Mobile"),
                        ),
                    onStartCardPurchase = { _, _, _ -> },
                    onStartCryptoPurchase = {},
                    onClearCryptoInvoice = {},
                    onClaim = {},
                    onRefresh = {},
                )
            }
        }

        composeRule.onNodeWithText("$6.00").assertIsDisplayed()
        composeRule.onNodeWithText("~4.8 GB remaining").assertIsDisplayed()
        composeRule.onNodeWithText("On T-Mobile USA (US) · $1.25 / GB").assertIsDisplayed()
    }
}
