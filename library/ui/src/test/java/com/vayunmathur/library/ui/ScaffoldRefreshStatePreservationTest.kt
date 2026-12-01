package com.vayunmathur.library.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlin.test.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Regression: changing whether the pull gesture is available must not
 * dispose the scaffold content. A screen that starts a programmatic
 * refresh with the gesture disabled (or with no refresh callback yet)
 * and later enables the gesture keeps its scroll and other remembered
 * content state; switching the refresh container's structure would
 * restart the content and lose it.
 */
@RunWith(RobolectricTestRunner::class)
class ScaffoldRefreshStatePreservationTest {

    @get:Rule
    val rule = createComposeRule()

    @Test fun refreshEnabledTogglePreservesContentState() {
        val refreshEnabled = mutableStateOf(false)
        rule.setContent {
            AppScaffold(
                title = "Inbox",
                isRefreshing = true,
                onRefresh = {},
                refreshEnabled = refreshEnabled.value,
            ) { padding ->
                Column(Modifier.padding(padding)) {
                    var count by remember { mutableIntStateOf(0) }
                    Text("Count $count")
                    Button(onClick = { count++ }) { Text("Increment") }
                }
            }
        }
        rule.onNodeWithText("Increment").performClick()
        rule.onNodeWithText("Count 1").assertExists()

        rule.runOnUiThread { refreshEnabled.value = true }
        rule.waitForIdle()

        rule.onNodeWithText("Count 1").assertExists()
    }

    @Test fun refreshCallbackArrivalPreservesContentState() {
        val onRefresh = mutableStateOf<(() -> Unit)?>(null)
        rule.setContent {
            AppScaffold(
                title = "Inbox",
                isRefreshing = false,
                onRefresh = onRefresh.value,
                refreshEnabled = true,
            ) { padding ->
                Column(Modifier.padding(padding)) {
                    var count by remember { mutableIntStateOf(0) }
                    Text("Count $count")
                    Button(onClick = { count++ }) { Text("Increment") }
                }
            }
        }
        rule.onNodeWithText("Increment").performClick()
        rule.onNodeWithText("Count 1").assertExists()

        rule.runOnUiThread { onRefresh.value = {} }
        rule.waitForIdle()

        rule.onNodeWithText("Count 1").assertExists()
    }
}
