package com.vayunmathur.contacts.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Write-path effect test for Contacts: create a contact through the UI, see
 * it in the list, open its detail and see the number, edit the number and see
 * it persist, then delete it and see it gone. Names carry a unique E2EFX
 * prefix so the test never touches a real contact, and any leftover row with
 * that prefix is removed from the provider in cleanup.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases.
 */
@RunWith(AndroidJUnit4::class)
class ContactsWriteEffectTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName

    private val suffix = System.currentTimeMillis() % 100000
    private val firstName = "E2EFX$suffix"
    private val originalNumber = "55501$suffix"
    private val editedNumber = "55599$suffix"

    @After
    fun cleanup() {
        deleteProviderContactsNamed(firstName)
    }

    @Test
    fun createOpenEditDelete_contactLifecycleThroughUi() {
        launchList()

        // Create: FAB -> Add contact form -> name + phone -> Save.
        val add = device.wait(Until.findObject(By.desc(ADD_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("add-contact FAB never appeared", add)
        add!!.click()
        assertNotNull(
            "add-contact form never opened",
            device.wait(Until.findObject(By.text(ADD_CONTACT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        fillField(FIRST_NAME_LABEL, firstName)
        scrollDown()
        fillField(PHONE_LABEL, originalNumber)
        scrollUp()
        val save = device.wait(Until.findObject(By.text(SAVE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("save button never appeared in the editor", save)
        save!!.click()

        // Effect 1: the new contact appears in the list and in the provider.
        assertNotNull(
            "created contact never appeared in the list",
            device.wait(Until.findObject(By.text(firstName)), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "created contact missing from the contacts provider",
            providerHasContact(firstName, originalNumber),
        )

        // Open detail: the number must show.
        val row = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.text(firstName))),
            CONTENT_TIMEOUT_MS,
        )
        assertNotNull("created contact row is not tappable", row)
        row!!.click()
        assertNotNull(
            "contact number never appeared on the detail page",
            device.wait(Until.findObject(By.textContains(numberTail(originalNumber))), CONTENT_TIMEOUT_MS),
        )

        // Edit the number: detail edit action -> change phone -> Save.
        tapTopBarAction(indexFromRight = 1)
        assertNotNull(
            "edit form never opened from the detail page",
            device.wait(Until.findObject(By.text(EDIT_CONTACT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        scrollDown()
        fillField(PHONE_LABEL, editedNumber)
        scrollUp()
        val saveEdit = device.wait(Until.findObject(By.text(SAVE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("save button never appeared in the edit form", saveEdit)
        saveEdit!!.click()

        // Effect 2: the edited number persists on the detail and in the provider.
        assertNotNull(
            "edited number never appeared after saving",
            device.wait(Until.findObject(By.textContains(numberTail(editedNumber))), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "edited number did not persist in the contacts provider",
            providerHasContact(firstName, editedNumber),
        )

        // Delete: detail delete action -> confirm -> gone from list + provider.
        tapTopBarAction(indexFromRight = 0)
        assertNotNull(
            "delete confirmation never appeared",
            device.wait(Until.findObject(By.text(DELETE_CONTACT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val confirm = device.wait(Until.findObject(By.text(DELETE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("delete confirm button missing", confirm)
        confirm!!.click()
        assertNull(
            "deleted contact still shows in the list",
            device.wait(Until.findObject(By.text(firstName)), GATE_TIMEOUT_MS),
        )
        assertTrue(
            "deleted contact still in the contacts provider",
            !providerHasContact(firstName, editedNumber) &&
                providerContactIds(firstName).isEmpty(),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun launchList() {
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "contacts list never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(CONTACTS_TAB)), CONTENT_TIMEOUT_MS),
        )
    }

    /** Taps the labelled field, then types into the focused EditText. */
    private fun fillField(label: String, value: String) {
        val labelled = device.wait(Until.findObject(By.text(label)), CONTENT_TIMEOUT_MS)
        assertNotNull("form field '$label' never appeared", labelled)
        labelled!!.click()
        val focused = device.wait(Until.findObject(By.focused(true)), CONTENT_TIMEOUT_MS)
        assertNotNull("form field '$label' never took focus", focused)
        focused!!.text = value
    }

    /**
     * Taps a detail top-bar icon action by position from the right (the icons
     * carry no content descriptions): 0 = delete, 1 = move/share side, and the
     * edit action is reached as the second tappable in the bar. Falls back to
     * the rightmost tappables in the top strip.
     */
    private fun tapTopBarAction(indexFromRight: Int) {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val top = device.findObjects(By.clickable(true))
                .filter { it.visibleBounds.top < TOP_BAR_MAX_Y }
                .sortedByDescending { it.visibleBounds.left }
            // Bar order (left->right): favorite, edit, share, move, delete.
            val target = when (indexFromRight) {
                0 -> top.firstOrNull()
                else -> top.getOrNull(3) ?: top.getOrNull(1)
            }
            if (target != null) {
                target.click()
                return
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("detail top-bar actions never appeared")
    }

    private fun scrollDown() {
        device.swipe(
            device.displayWidth / 2,
            (device.displayHeight * 0.75).toInt(),
            device.displayWidth / 2,
            (device.displayHeight * 0.35).toInt(),
            12,
        )
    }

    private fun scrollUp() {
        device.swipe(
            device.displayWidth / 2,
            (device.displayHeight * 0.35).toInt(),
            device.displayWidth / 2,
            (device.displayHeight * 0.75).toInt(),
            12,
        )
    }

    private fun numberTail(number: String): String =
        number.filter { it.isDigit() }.takeLast(NUMBER_TAIL_LENGTH)

    private fun providerContactIds(name: String): List<Long> {
        val ids = mutableListOf<Long>()
        targetContext.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME),
            "${ContactsContract.Contacts.DISPLAY_NAME} LIKE ?",
            arrayOf("%$name%"),
            null,
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(ContactsContract.Contacts._ID)
            while (cursor.moveToNext()) ids += cursor.getLong(idColumn)
        }
        return ids
    }

    private fun providerHasContact(name: String, number: String): Boolean {
        for (id in providerContactIds(name)) {
            targetContext.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                arrayOf(id.toString()),
                null,
            )?.use { cursor ->
                val numberColumn = cursor.getColumnIndexOrThrow(
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                )
                while (cursor.moveToNext()) {
                    val digits = cursor.getString(numberColumn).orEmpty().filter { it.isDigit() }
                    if (digits.endsWith(number.filter { it.isDigit() })) return true
                }
            }
        }
        return false
    }

    private fun deleteProviderContactsNamed(name: String) {
        for (id in providerContactIds(name)) {
            try {
                targetContext.contentResolver.delete(
                    ContactsContract.Contacts.CONTENT_URI,
                    "${ContactsContract.Contacts._ID} = ?",
                    arrayOf(id.toString()),
                )
            } catch (ignored: SecurityException) {
                // Row already gone.
            }
        }
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission: nothing to do.
            } catch (ignored: IOException) {
                // Shell pipe failed: the content assertions below report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: the gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed: the gate assertion below reports it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 20_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 250L
        private const val TOP_BAR_MAX_Y = 220
        private const val NUMBER_TAIL_LENGTH = 7
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val CONTACTS_TAB = "Contacts"
        private const val ADD_CONTACT_TITLE = "Add contact"
        private const val EDIT_CONTACT_TITLE = "Edit contact"
        private const val DELETE_CONTACT_TITLE = "Delete contact"
        private const val FIRST_NAME_LABEL = "First name"
        private const val PHONE_LABEL = "Phone"
        private const val SAVE_BUTTON = "Save"
        private const val DELETE_BUTTON = "Delete"
        private const val ADD_DESC = "Add"
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
