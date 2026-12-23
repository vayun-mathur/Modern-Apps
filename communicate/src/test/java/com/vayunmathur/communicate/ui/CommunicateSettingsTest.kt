package com.vayunmathur.communicate.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.vayunmathur.communicate.domain.CallBlockingMode
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The settings page form: call-blocking dropdown, blocked list, and callbacks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CommunicateSettingsTest {

    @get:Rule val rule = createComposeRule()

    @Test
    fun `settings shows call blocking dropdown and routes mode selections`() {
        var selectedMode: CallBlockingMode? = null
        var addRequested = false
        rule.setContent {
            SettingsContent(
                blockingMode = CallBlockingMode.BLOCK_HIDDEN,
                blockedNumbers = listOf("+14155550102"),
                onSelectBlockingMode = { selectedMode = it },
                onAddBlockedNumber = { addRequested = true },
                onRemoveNumber = {},
                onBack = {},
            )
        }
        rule.onNodeWithText("Settings").assertIsDisplayed()
        rule.onNodeWithText("Call blocking").assertIsDisplayed()
        rule.onNodeWithText("Block hidden numbers").assertIsDisplayed()
        rule.onNodeWithText("Blocked numbers").assertIsDisplayed()
        rule.onNodeWithText("+14155550102").assertIsDisplayed()

        // Open the dropdown and select "Block non-contacts".
        rule.onNodeWithText("Call blocking").performClick()
        rule.onNodeWithText("Off").assertIsDisplayed()
        rule.onNodeWithText("Block non-contacts").assertIsDisplayed()
        rule.onNodeWithText("Block non-contacts").performClick()
        assertEquals(CallBlockingMode.BLOCK_NON_CONTACTS, selectedMode)

        rule.onNodeWithText("Add blocked number").performScrollTo().performClick()
        assertTrue(addRequested)
    }

    @Test
    fun `settings with off mode and no blocked numbers displays both states`() {
        rule.setContent {
            SettingsContent(
                blockingMode = CallBlockingMode.OFF,
                blockedNumbers = emptyList(),
                onSelectBlockingMode = {},
                onAddBlockedNumber = {},
                onRemoveNumber = {},
                onBack = {},
            )
        }
        rule.onNodeWithText("Call blocking").assertIsDisplayed()
        rule.onNodeWithText("Off").assertIsDisplayed()
        rule.onNodeWithText("No numbers blocked").assertIsDisplayed()
    }

    @Test
    fun `add blocked number dialog returns the entered number`() {
        var added: String? = null
        rule.setContent {
            AddBlockedNumberDialog(
                onDismiss = {},
                onAdd = { added = it },
            )
        }
        rule.onNodeWithText("Add blocked number").assertIsDisplayed()
        rule.onNodeWithText("Phone number").assertIsDisplayed()
        rule.onNodeWithText("Phone number").performTextInput("+14155550109")
        rule.onNodeWithText("Block this number").performClick()
        assertEquals("+14155550109", added)
    }
}
