package com.vayunmathur.wallet.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.wallet.Route
import org.junit.Rule
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WalletLoadingScreenTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun loadingScreenShowsHomeChromeWithoutEmptyState() {
        var imported = false
        rule.setContent {
            DynamicTheme {
                WalletLoadingScreen(onImport = { imported = true })
            }
        }
        rule.onNodeWithText("Wallet").assertIsDisplayed()
        rule.onNodeWithText("No passes yet", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Add").performClick()
        assertTrue(imported)
    }

    @Test
    fun loadingRouteResolvesToPassListWhenReady() {
        var ready by mutableStateOf(false)
        rule.setContent {
            val backStack =
                rememberLoadingNavBackStack<Route>(
                    loading = Route.Loading,
                    ready = ready,
                    target = { Route.PassList },
                )
            DynamicTheme {
                MainNavigation(backStack) {
                    entry<Route.Loading>(metadata = LoadingPage()) {
                        WalletLoadingScreen(onImport = {})
                    }
                    entry<Route.PassList>(metadata = ListPage()) {
                        PassListScreen(
                            passes = emptyList(),
                            decodeFields = { emptyList() },
                            onImport = {},
                            onPassClick = {},
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Wallet").assertIsDisplayed()
        rule.onNodeWithText("No passes yet", substring = true).assertDoesNotExist()

        rule.runOnIdle { ready = true }
        rule.waitForIdle()
        rule.onNodeWithText("No passes yet", substring = true).assertIsDisplayed()
    }
}
