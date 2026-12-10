package com.vayunmathur.library.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Verifies [EmptyState] and [ErrorState] render safely both standalone (bounded
 * height, scrollable) and inside vertically scrolling parents (`LazyColumn`
 * item and `verticalScroll` `Column`) where height is unbounded and an
 * unguarded nested `verticalScroll` would throw `IllegalStateException`.
 */
@RunWith(RobolectricTestRunner::class)
class StateScreensScrollSafetyTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun emptyStateRendersStandalone() {
        var clicks = 0
        rule.setContent {
            EmptyState(
                title = "Nothing yet",
                message = "Items appear here.",
                icon = { Text("!") },
                action = { Button(onClick = { clicks++ }) { Text("Add") } },
            )
        }
        rule.onNodeWithText("Nothing yet").assertIsDisplayed()
        rule.onNodeWithText("Items appear here.").assertIsDisplayed()
        rule.onNodeWithText("Add").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun errorStateRendersStandalone() {
        var retries = 0
        rule.setContent {
            ErrorState(
                title = "Could not load",
                message = "Try again shortly.",
                retryLabel = "Retry",
                onRetry = { retries++ },
            )
        }
        rule.onNodeWithText("Could not load").assertIsDisplayed()
        rule.onNodeWithText("Try again shortly.").assertIsDisplayed()
        rule.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
    }

    @Test
    fun emptyStateRendersSafelyInsideLazyColumnItem() {
        rule.setContent {
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    EmptyState(
                        title = "No results",
                        message = "Try another query.",
                    )
                }
            }
        }
        rule.onNodeWithText("No results").assertIsDisplayed()
        rule.onNodeWithText("Try another query.").assertIsDisplayed()
    }

    @Test
    fun errorStateRendersSafelyInsideLazyColumnItem() {
        var retries = 0
        rule.setContent {
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    ErrorState(
                        title = "Load failed",
                        message = "Offline.",
                        retryLabel = "Retry",
                        onRetry = { retries++ },
                    )
                }
            }
        }
        rule.onNodeWithText("Load failed").assertIsDisplayed()
        rule.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
    }

    @Test
    fun emptyStateRendersSafelyInsideVerticalScrollColumn() {
        rule.setContent {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                EmptyState(
                    title = "Empty section",
                    message = "Nothing scheduled.",
                )
            }
        }
        rule.onNodeWithText("Empty section").assertIsDisplayed()
        rule.onNodeWithText("Nothing scheduled.").assertIsDisplayed()
    }

    @Test
    fun errorStateRendersSafelyInsideVerticalScrollColumn() {
        rule.setContent {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                ErrorState(
                    title = "Sync failed",
                    message = "Check connection.",
                    retryLabel = "Retry",
                    onRetry = {},
                )
            }
        }
        rule.onNodeWithText("Sync failed").assertIsDisplayed()
        rule.onNodeWithText("Check connection.").assertIsDisplayed()
    }
}
