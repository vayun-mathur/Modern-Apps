package com.vayunmathur.flashcards.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full launch & top-level navigation E2E test: resets app state, launches past
 * permissions onto the empty Decks tab, verifies the empty state copy, and
 * exercises all three top-level bottom navigation tabs (Decks, Stats, Settings).
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {

    private val harness = FlashcardsTestHarness()

    @Test
    fun launch_grantsPermissions_showsEmptyDecksAndTopLevelTabs() {
        harness.resetAppState()
        harness.launchApp()

        // Empty decks state on a clean database.
        harness.waitText("No decks yet")
        harness.waitText("Tap + to create your first deck")
        harness.waitDesc("Add")

        // Navigate across all top-level tabs and verify each screen renders real content.
        harness.waitText(FlashcardsTestHarness.STATS_TAB).click()
        harness.waitText("No reviews yet")
        harness.waitText("Study cards to see history")

        harness.waitText(FlashcardsTestHarness.SETTINGS_TAB).click()
        harness.waitText("Desired retention")
        harness.waitText("Auto-play audio")

        harness.waitText(FlashcardsTestHarness.DECKS_TAB).click()
        harness.waitText("No decks yet")

        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
