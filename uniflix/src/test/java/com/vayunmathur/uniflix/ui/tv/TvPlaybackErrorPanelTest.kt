package com.vayunmathur.uniflix.ui.tv

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.uniflix.ui.playbackErrorText
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** TV playback errors surface the provider-actionable text, with Retry. */
@RunWith(RobolectricTestRunner::class)
class TvPlaybackErrorPanelTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test fun errorPanelShowsActionableTextAndRetries() {
        var retries = 0
        // The exact text the shared player state produces for a licence 401.
        val error = playbackErrorText(errorCode = 6000, httpStatus = 401, isDrm = true)
        composeRule.setContent {
            DynamicTheme {
                TvPlaybackErrorPanel(error = error, onRetry = { retries++ })
            }
        }
        composeRule.onNodeWithText("Playback failed").assertIsDisplayed()
        composeRule.onNodeWithText(error).assertIsDisplayed()
        composeRule.onNode(hasText("Retry") and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, retries)
    }

    @Test fun errorPanelMovesInitialFocusToRetry() {
        composeRule.setContent {
            DynamicTheme {
                TvPlaybackErrorPanel(error = "Licence rejected", onRetry = {})
            }
        }
        composeRule.waitUntil(5000) {
            runCatching {
                composeRule.onNode(hasText("Retry") and hasClickAction()).assertIsFocused()
                true
            }.getOrDefault(false)
        }
        composeRule.onNode(hasText("Retry") and hasClickAction()).assertIsFocused()
    }
}
