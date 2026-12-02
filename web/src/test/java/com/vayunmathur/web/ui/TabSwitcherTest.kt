package com.vayunmathur.web.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import com.vayunmathur.web.platform.BrowserTab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TabSwitcherTest {

    @get:Rule
    val rule = createComposeRule()

    private fun show(
        tabs: List<BrowserTab> = listOf(
            BrowserTab(id = "1", url = "https://example.com", title = "Example"),
            BrowserTab(id = "2", url = "https://other.org", title = "Other"),
        ),
        activeTabId: String? = "1",
        onSwitch: (String) -> Unit = {},
        onClose: (String) -> Unit = {},
        onNewTab: () -> Unit = {},
    ) {
        rule.setContent {
            TabSwitcher(
                tabs = tabs,
                activeTabId = activeTabId,
                onSwitch = onSwitch,
                onClose = onClose,
                onNewTab = onNewTab,
                onDismiss = {},
            )
        }
        rule.waitForIdle()
    }

    @Test
    fun `tabs render with their titles`() {
        show()
        rule.onNodeWithText("Example").assertIsDisplayed()
        rule.onNodeWithText("Other").assertIsDisplayed()
    }

    @Test
    fun `tapping a tile switches to it`() {
        var switched: String? = null
        show(onSwitch = { switched = it })
        rule.onNodeWithText("Other").performClick()
        rule.waitForIdle()
        assertEquals("2", switched)
    }

    @Test
    fun `the add action opens a new tab`() {
        var opened = false
        show(onNewTab = { opened = true })
        rule.onNodeWithContentDescription("Add").performClick()
        rule.waitForIdle()
        assertTrue(opened)
    }

    @Test
    fun `clear all tabs button closes every tab`() {
        var cleared = false
        rule.setContent {
            TabSwitcher(
                tabs = listOf(
                    BrowserTab(id = "1", url = "https://example.com", title = "Example"),
                    BrowserTab(id = "2", url = "https://other.org", title = "Other"),
                ),
                activeTabId = "1",
                onSwitch = {},
                onClose = {},
                onNewTab = {},
                onDismiss = {},
                onClearAll = { cleared = true },
            )
        }
        rule.waitForIdle()
        // The actions live below the tiles; scroll the grid so the footer composes.
        rule.onNode(hasScrollAction()).performScrollToIndex(2)
        rule.waitForIdle()
        rule.onNodeWithText("Clear all tabs").performClick()
        rule.waitForIdle()
        assertTrue(cleared)
    }

    @Test
    fun `tab grid keeps a bottom inset clear of the navigation area`() {
        // The switcher is a full-screen overlay: the inset below its last row
        // must clear the bottom browser toolbar plus the system nav bar.
        assertTrue(TAB_SWITCHER_BOTTOM_INSET >= 64.dp)
    }

    @Test
    fun `an empty switcher offers a new tab button`() {
        var opened = false
        rule.setContent {
            TabSwitcher(
                tabs = emptyList(),
                activeTabId = null,
                onSwitch = {},
                onClose = {},
                onNewTab = { opened = true },
                onDismiss = {},
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("New tab").performClick()
        rule.waitForIdle()
        assertTrue(opened)
    }
}
