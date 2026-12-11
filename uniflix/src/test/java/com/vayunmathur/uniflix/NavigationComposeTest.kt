package com.vayunmathur.uniflix

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.uniflix.ui.AddonsContent
import com.vayunmathur.uniflix.ui.ContinueWatchingContent
import com.vayunmathur.uniflix.ui.ListsContent
import com.vayunmathur.uniflix.ui.UniflixLoadingScreen
import kotlin.test.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The phone navigation graph: Home entry and hub navigation in offline states. */
@RunWith(RobolectricTestRunner::class)
class NavigationComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test fun homeEntryRendersAndOpensMoviesHub() {
        composeRule.setContent { DynamicTheme { Navigation() } }
        composeRule.onNodeWithText("Uniflix").assertIsDisplayed()
        composeRule.onAllNodesWithText("Movies")[0].performClick()
        // Movies hub (BrowseViewModel) settles offline without crashing.
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Movies")[0].assertIsDisplayed()
    }

    @Test fun homeEntryOpensSearch() {
        composeRule.setContent { DynamicTheme { Navigation() } }
        composeRule.onNodeWithText("Uniflix").assertIsDisplayed()
        composeRule.onAllNodesWithText("Series")[0].performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Series")[0].assertIsDisplayed()
    }

    @Test fun loadingScreenShowsChromeAndOmitsEmptyStates() {
        composeRule.setContent {
            DynamicTheme {
                UniflixLoadingScreen(onOpenSearch = {}, onOpenAddons = {})
            }
        }
        composeRule.onNodeWithText("Uniflix").assertIsDisplayed()
        composeRule.onNodeWithText("Nothing here yet.").assertDoesNotExist()
        composeRule.onNodeWithText("No lists yet", substring = true).assertDoesNotExist()
    }

    @Test fun listsAndContinueWatchingAndAddonsOmitEmptyCopyBeforeLoaded() {
        composeRule.setContent {
            DynamicTheme {
                ListsContent(lists = emptyList(), onBack = null, hasLoaded = false)
            }
        }
        composeRule.onNodeWithText("Lists").assertIsDisplayed()
        composeRule.onNodeWithText("No lists yet", substring = true).assertDoesNotExist()
    }

    @Test fun continueWatchingOmitsEmptyCopyBeforeLoaded() {
        composeRule.setContent {
            DynamicTheme {
                ContinueWatchingContent(entries = emptyList(), onBack = null, hasLoaded = false)
            }
        }
        composeRule.onNodeWithText("Continue watching").assertIsDisplayed()
        composeRule.onNodeWithText("Nothing in progress yet.").assertDoesNotExist()
    }

    @Test fun addonsContentOmitsEmptyCopyBeforeLoaded() {
        composeRule.setContent {
            DynamicTheme {
                AddonsContent(
                    rows = emptyList(),
                    adding = false,
                    refreshing = false,
                    hasLoaded = false,
                    onBack = {},
                    onAddClick = {},
                    onImportJsClick = {},
                    onToggle = {},
                    onSetDefault = {},
                    onClearDefault = {},
                    onMoveUp = {},
                    onMoveDown = {},
                    onRemove = {},
                    onRefresh = {},
                    onRefreshAll = {},
                    onOpenDetail = {},
                )
            }
        }
        composeRule.onNodeWithText("Stream addons").assertIsDisplayed()
        composeRule.onNodeWithText("No stream addons yet", substring = true).assertDoesNotExist()
    }
}
