package com.vayunmathur.notes.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: create two notes, type in the list search field, only the match stays.
 * UiDevice polling, not compose-test: Espresso idle-sync is broken on API 37.
 */
@RunWith(AndroidJUnit4::class)
class NotesSearchTest {
    @Test
    fun searchFilters_twoNotes_showsMatchOnly() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val packageName = instrumentation.targetContext.packageName
        val device = NotesE2eHarness.launchList(instrumentation)

        NotesE2eHarness.createNote(device, packageName, ALPHA_TITLE, "$ALPHA_TITLE body text")
        NotesE2eHarness.createNote(device, packageName, BETA_TITLE, "$BETA_TITLE body text")

        val search = NotesE2eHarness.waitEditTexts(device, minCount = 1, message = "search field never appeared")
        search[0].click()
        search[0].setText(QUERY)

        NotesE2eHarness.waitText(device, BETA_TITLE, "matching note never appeared")
        assertTrue(
            "non-matching note is still listed; search did not filter",
            NotesE2eHarness.pollUntil(NotesE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(ALPHA_TITLE)) == null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val ALPHA_TITLE = "Journey Search Alpha"
        private const val BETA_TITLE = "Journey Search Beta"
        private const val QUERY = "Beta"
    }
}
