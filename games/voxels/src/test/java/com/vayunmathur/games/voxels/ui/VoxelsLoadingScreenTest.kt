package com.vayunmathur.games.voxels.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.library.ui.DynamicTheme
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoxelsLoadingScreenTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun loadingScreenKeepsMenuChromeWithoutEmptyStatePrompts() {
        var created = false
        var hosted = false
        rule.setContent {
            DynamicTheme {
                VoxelsLoadingScreen(
                    isOnline = true,
                    onCreate = { created = true },
                    onHostOnline = { hosted = true },
                )
            }
        }
        rule.onNodeWithText("Voxels").assertIsDisplayed()
        rule.onNodeWithText("Select a world").assertIsDisplayed()
        rule.onNodeWithText("No worlds yet", substring = true).assertDoesNotExist()
        rule.onNodeWithText("No online worlds", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Create New World").assertIsEnabled().performClick()
        rule.onNodeWithText("Host online world").assertIsEnabled().performClick()
        assertTrue(created)
        assertTrue(hosted)
    }

    @Test
    fun loadingScreenDisablesHostOnlineWhenOffline() {
        rule.setContent {
            DynamicTheme {
                VoxelsLoadingScreen(
                    isOnline = false,
                    onCreate = {},
                    onHostOnline = {},
                )
            }
        }
        rule.onNodeWithText("Create New World").assertIsEnabled()
        rule.onNodeWithText("Host online world").assertIsNotEnabled()
    }
}
