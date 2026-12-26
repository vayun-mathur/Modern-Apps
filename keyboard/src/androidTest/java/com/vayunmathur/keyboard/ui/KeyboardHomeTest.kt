package com.vayunmathur.keyboard.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: launch onto the setup screen, scroll safely to the try-it field, type, edit,
 * and clear text while confirming the field retains edits and the process stays alive.
 */
@RunWith(AndroidJUnit4::class)
class KeyboardHomeTest {

    @Before
    fun setUp() {
        KeyboardE2eHarness.resetDefaults()
    }

    @Test
    fun tryField_typeQuery_queryStaysVisible() {
        val device = KeyboardE2eHarness.device()
        val packageName = KeyboardE2eHarness.packageName()

        KeyboardE2eHarness.launch(device)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(
                Until.findObject(By.text(KeyboardE2eHarness.PERMISSION_GATE_TITLE)),
                KeyboardE2eHarness.GATE_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "keyboard setup screen never appeared",
            KeyboardE2eHarness.waitFor(device, By.text("Enable keyboard")),
        )

        val tryField = KeyboardE2eHarness.scrollToEditText(device)
        assertNotNull("try field never appeared on the setup screen", tryField)
        tryField!!.click()
        tryField.setText(QUERY)

        assertNotNull(
            "typed query never appeared in the try field",
            KeyboardE2eHarness.waitFor(device, By.text(QUERY)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun tryField_editAndClearText_updatesFieldCleanly() {
        val device = KeyboardE2eHarness.device()
        val packageName = KeyboardE2eHarness.packageName()

        KeyboardE2eHarness.launch(device)

        val tryField = KeyboardE2eHarness.scrollToEditText(device)
        assertNotNull("try field missing", tryField)
        tryField!!.click()
        tryField.setText(FIRST_DRAFT)
        assertNotNull(
            "first draft not visible in try field",
            KeyboardE2eHarness.waitFor(device, By.text(FIRST_DRAFT)),
        )

        val refreshed = KeyboardE2eHarness.scrollToEditText(device)
        assertNotNull("try field lost after typing", refreshed)
        refreshed!!.setText(UPDATED_DRAFT)
        assertNotNull(
            "updated draft not visible in try field",
            KeyboardE2eHarness.waitFor(device, By.text(UPDATED_DRAFT)),
        )

        val toClear = KeyboardE2eHarness.scrollToEditText(device)
        assertNotNull("try field lost before clearing", toClear)
        toClear!!.setText("")
        SystemClock.sleep(300L)
        assertNotNull(
            "try field label should remain visible after clearing",
            KeyboardE2eHarness.waitFor(device, By.text("Try the keyboard here")),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val QUERY = "hello"
        private const val FIRST_DRAFT = "first draft"
        private const val UPDATED_DRAFT = "updated keyboard test"
    }
}
