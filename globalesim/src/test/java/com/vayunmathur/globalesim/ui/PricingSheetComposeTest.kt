package com.vayunmathur.globalesim.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.globalesim.Navigation
import com.vayunmathur.globalesim.network.NetworkDto
import com.vayunmathur.globalesim.network.RateDto
import com.vayunmathur.globalesim.platform.EsimUiState
import com.vayunmathur.globalesim.platform.EsimViewModel
import com.vayunmathur.library.ui.DynamicTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test

/** PricingScreen search/expansion and tab navigation. */
@RunWith(RobolectricTestRunner::class)
class PricingSheetComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun rate(
        code: String,
        name: String,
        cents: Long,
        vararg ops: Pair<String, Long>,
    ) = RateDto(code, name, cents, ops.map { NetworkDto(it.first, it.second) })

    @Test fun pricingEmptyStates() {
        composeRule.setContent {
            DynamicTheme { PricingScreen(state = EsimUiState(), onRefresh = {}) }
        }
        composeRule.onNodeWithText("No rates yet").assertIsDisplayed()
        composeRule.onNodeWithText("Retry").assertIsDisplayed()
    }

    @Test fun pricingSearchFilterAndExpand() {
        val rates =
            listOf(
                rate("PT", "Portugal", 450L, "MEO" to 450L, "NOS" to 500L),
                rate("FR", "France", 300L),
            )
        composeRule.setContent {
            DynamicTheme { PricingScreen(state = EsimUiState(rates = rates), onRefresh = {}) }
        }
        composeRule.onNodeWithText("Portugal").assertIsDisplayed()
        composeRule.onNodeWithText("from $4.50 / GB").assertIsDisplayed()
        // Expand Portugal to see carriers.
        composeRule.onNodeWithText("Portugal").performClick()
        composeRule.onNodeWithText("MEO", substring = true).assertIsDisplayed()
        // Filter down to France only (including surrounding whitespace).
        composeRule.onNode(hasSetTextAction()).performTextInput(" fran ")
        composeRule.onNodeWithText("France").assertIsDisplayed()
        // No matches state.
        composeRule.onNode(hasSetTextAction()).performTextReplacement("zzzz")
        composeRule.onNodeWithText("No matches").assertIsDisplayed()
    }

    @Test fun pricingRefreshingHidesPrematureEmptyError() {
        composeRule.setContent {
            DynamicTheme { PricingScreen(state = EsimUiState(ratesRefreshing = true), onRefresh = {}) }
        }
        composeRule.onNodeWithText("No rates yet").assertDoesNotExist()
    }

    @Test fun pricingExpandWithoutCarriersShowsFallback() {
        val rates = listOf(rate("FR", "France", 300L))
        composeRule.setContent {
            DynamicTheme { PricingScreen(state = EsimUiState(rates = rates), onRefresh = {}) }
        }
        composeRule.onNodeWithText("France").performClick()
        composeRule.onNodeWithText("Charged at $3.00 / GB").assertIsDisplayed()
    }

    @Test fun navigationRendersTabsOffline() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = EsimViewModel(app)
        composeRule.setContent { DynamicTheme { Navigation(viewModel = vm) } }
        composeRule.onAllNodesWithText("Purchase")[0].assertIsDisplayed()
        composeRule.onAllNodesWithText("Pricing")[0].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Search", substring = true).assertExists()
    }
}
