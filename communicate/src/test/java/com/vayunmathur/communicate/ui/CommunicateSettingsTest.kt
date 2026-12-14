package com.vayunmathur.communicate.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.vayunmathur.communicate.domain.CallBlockingSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The settings page form (#955): toggles, blocked list, and callbacks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CommunicateSettingsTest {

    @get:Rule val rule = createComposeRule()

    @Test
    fun `settings shows the toggles and blocked numbers and routes changes`() {
        var hidden: Boolean? = null
        var addRequested = false
        rule.setContent {
            SettingsContent(
                blocking = CallBlockingSettings(blockHiddenNumbers = true),
                blockedNumbers = listOf("+14155550102"),
                onToggleHidden = { hidden = it },
                onToggleUnsaved = {},
                onAddBlockedNumber = { addRequested = true },
                onRemoveNumber = {},
                onBack = {},
            )
        }
        rule.onNodeWithText("Settings").assertIsDisplayed()
        rule.onNodeWithText("Block hidden numbers").assertIsDisplayed()
        rule.onNodeWithText("Block unsaved numbers").assertIsDisplayed()
        rule.onNodeWithText("Blocked numbers").assertIsDisplayed()
        rule.onNodeWithText("+14155550102").assertIsDisplayed()
        rule.onNodeWithText("Add blocked number").performScrollTo().performClick()
        assertTrue(addRequested)
        assertEquals(null, hidden)
    }

    @Test
    fun `settings with no blocked numbers says so`() {
        rule.setContent {
            SettingsContent(
                blocking = CallBlockingSettings(),
                blockedNumbers = emptyList(),
                onToggleHidden = {},
                onToggleUnsaved = {},
                onAddBlockedNumber = {},
                onRemoveNumber = {},
                onBack = {},
            )
        }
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
