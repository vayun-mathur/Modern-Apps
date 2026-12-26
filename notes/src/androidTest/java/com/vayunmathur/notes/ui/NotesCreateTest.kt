package com.vayunmathur.notes.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: FAB into the editor, type title plus body, back out, list shows it.
 * UiDevice polling, not compose-test: Espresso idle-sync is broken on API 37.
 */
@RunWith(AndroidJUnit4::class)
class NotesCreateTest {
    @Test
    fun createNote_backToList_showsNote() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val packageName = instrumentation.targetContext.packageName
        val device = NotesE2eHarness.launchList(instrumentation)

        NotesE2eHarness.createNote(device, packageName, NOTE_TITLE, NOTE_BODY)
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val NOTE_TITLE = "Journey Note Alpha"
        private const val NOTE_BODY = "Alpha body text"
    }
}
