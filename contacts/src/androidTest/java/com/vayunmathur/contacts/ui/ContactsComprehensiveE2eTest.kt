package com.vayunmathur.contacts.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Expanded E2E coverage for `:contacts`:
 * - Favorite toggle on detail page + `"Favorites"` section + ContactsProvider `STARRED` state.
 * - Multi-select bar (`"1 selected"` / `"2 selected"`), `"Add to Group"` dialog, `"Delete selected contacts"`
 *   Cancel + Confirm removing both contacts from UI and provider.
 * - Account selector dropdown in `"Add contact"` (including SIM account validation when an emulator SIM is present)
 *   and `"My numbers"` own-SIM card tap-to-copy when active SIM has a phone number.
 * - Settings `"Add Contacts Account"` dialog (Cancel + Add) and local account lifecycle.
 */
@RunWith(AndroidJUnit4::class)
class ContactsComprehensiveE2eTest {
    private val harness = ContactsE2eHarness()

    @Before
    fun setup() {
        harness.grantAllPermissions()
        cleanup()
    }

    @After
    fun cleanup() {
        harness.deleteProviderContactsNamed(FAV_FIRST)
        harness.deleteProviderContactsNamed(MULTI_A_FIRST)
        harness.deleteProviderContactsNamed(MULTI_B_FIRST)
        harness.deleteProviderGroupsNamed(MULTI_GROUP)
        harness.removeLocalAccountsNamed(LOCAL_ACCOUNT_NAME)
    }

    @Test
    fun favoriteToggle_updatesProviderAndShowsFavoritesSection() {
        harness.insertRawContact(
            firstName = FAV_FIRST,
            lastName = "Star",
            phones = listOf("5550160001"),
            starred = false,
        )
        harness.launchList()
        harness.clickContactRow(FAV_FIRST)

        // Toggle favorite ON.
        harness.clickDesc("Add to favorites")
        harness.waitDesc("Remove from favorites")
        assertTrue(
            "contact STARRED flag must be 1 in ContactsProvider",
            waitForCondition { harness.isProviderContactStarred(FAV_FIRST) },
        )

        // Return to list: "Favorites" section header appears above starred contacts.
        harness.clickDesc("Back")
        harness.waitText("Favorites")
        harness.waitText(FAV_FIRST)

        // Toggle favorite OFF and confirm STARRED clears.
        harness.clickContactRow(FAV_FIRST)
        harness.clickDesc("Remove from favorites")
        harness.waitDesc("Add to favorites")
        assertTrue(
            "contact STARRED flag must return to 0 in ContactsProvider",
            waitForCondition { !harness.isProviderContactStarred(FAV_FIRST) },
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun multiSelect_addToGroupAndDeleteConfirm_removesSelectedContacts() {
        harness.insertRawContact(firstName = MULTI_A_FIRST, phones = listOf("5550161001"))
        harness.insertRawContact(firstName = MULTI_B_FIRST, phones = listOf("5550161002"))
        harness.insertGroup(MULTI_GROUP)

        harness.launchList()
        harness.waitText(MULTI_A_FIRST, ContactsE2eHarness.ROW_TIMEOUT_MS)
        harness.waitText(MULTI_B_FIRST, ContactsE2eHarness.ROW_TIMEOUT_MS)

        // Long-press first row to enter selection mode.
        harness.longClickContactRow(MULTI_A_FIRST)
        harness.waitText("1 selected")

        // Tap second row to add it to selection.
        harness.clickContactRow(MULTI_B_FIRST)
        harness.waitText("2 selected")

        // Open Add to Group from selection bar, verify seeded group, dismiss with OK.
        harness.clickDesc("Group")
        harness.waitText("Add to Group")
        harness.waitText(MULTI_GROUP)
        harness.clickText("OK")
        harness.waitText("2 selected")

        // Delete selected -> Cancel keeps both contacts intact.
        harness.clickDesc("Delete")
        harness.waitText("Delete selected contacts")
        harness.waitText("Delete 2 contacts?")
        harness.clickText("Cancel")
        harness.waitText(MULTI_A_FIRST)
        harness.waitText(MULTI_B_FIRST)
        assertTrue(harness.providerContactIds(MULTI_A_FIRST).isNotEmpty())
        assertTrue(harness.providerContactIds(MULTI_B_FIRST).isNotEmpty())

        // Re-select both and confirm Delete.
        harness.longClickContactRow(MULTI_A_FIRST)
        harness.waitText("1 selected")
        harness.clickContactRow(MULTI_B_FIRST)
        harness.waitText("2 selected")
        harness.clickDesc("Delete")
        harness.waitText("Delete selected contacts")
        harness.waitText("Delete 2 contacts?")
        harness.clickText("Delete")

        assertTrue(
            "multi-selected contacts must be removed from ContactsProvider",
            waitForCondition {
                harness.providerContactIds(MULTI_A_FIRST).isEmpty() &&
                    harness.providerContactIds(MULTI_B_FIRST).isEmpty()
            },
        )
        assertNull(
            "first deleted contact still visible",
            harness.device.wait(Until.findObject(By.text(MULTI_A_FIRST)), ContactsE2eHarness.ABSENT_TIMEOUT_MS),
        )
        assertNull(
            "second deleted contact still visible",
            harness.device.wait(Until.findObject(By.text(MULTI_B_FIRST)), ContactsE2eHarness.ABSENT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun myNumbersAndAccountSelector_honestSimAndOnDeviceStates() {
        harness.launchList()

        // If the emulator provides an active SIM phone number, "My numbers" renders
        // at the top of the list and tapping a number copies it to clipboard.
        val myNumbers = harness.device.findObject(By.text("My numbers"))
        if (myNumbers != null) {
            val simRow =
                harness.device.findObject(By.clickable(true).hasDescendant(By.textContains("SIM")))
                    ?: harness.device.findObject(By.clickable(true).hasDescendant(By.textContains("eSIM")))
            if (simRow != null) {
                simRow.click()
                harness.waitText("Number copied", ContactsE2eHarness.SHORT_TIMEOUT_MS)
            }
        }

        // Open Add contact and exercise the account chooser dropdown.
        harness.clickDesc(ContactsE2eHarness.ADD_DESC)
        harness.waitText("Add contact")
        harness.clickDesc("Select account")
        harness.waitText("On-Device")

        // If a writable SIM account is listed on this emulator, verify SIM limited-fields
        // hint and blank-save validation; otherwise select On-Device cleanly.
        val simOption =
            harness.device.findObject(By.textContains("SIM 1"))
                ?: harness.device.findObject(By.text("eSIM"))
        if (simOption != null && simOption.isEnabled) {
            simOption.click()
            harness.waitText("SIM stores name, phone, and email only.")
            harness.clickText("Save")
            val validation =
                harness.waitAny(
                    "Enter a name or phone number",
                    "SIM contacts require a phone number",
                    timeoutMs = ContactsE2eHarness.SHORT_TIMEOUT_MS,
                )
            assertNotNull("blank SIM contact save must surface validation error", validation)
            harness.clickDesc("Select account")
            harness.clickText("On-Device")
        } else {
            harness.clickText("On-Device")
        }

        harness.clickDesc("Close")
        harness.waitText(ContactsE2eHarness.CONTACTS_TAB)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun settings_addContactsAccountDialog_cancelAndCreate() {
        harness.launchList()
        harness.clickText(ContactsE2eHarness.SETTINGS_TAB)
        harness.waitText("Display")

        // Settings FAB opens AddContactsAccountDialog; blank confirm is disabled.
        harness.clickDesc(ContactsE2eHarness.ADD_DESC)
        harness.waitText("Add Contacts Account")
        val addBtn = harness.waitText("Add")
        assertFalse("Add must be disabled when account name is blank", addBtn.isEnabled)

        // Cancel dismisses without creating an account.
        harness.clickText("Cancel")
        assertNull(
            "Add Contacts Account dialog did not dismiss on Cancel",
            harness.device.wait(
                Until.findObject(By.text("Add Contacts Account")),
                ContactsE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )

        // Re-open and create a deterministic local account.
        harness.clickDesc(ContactsE2eHarness.ADD_DESC)
        harness.waitText("Add Contacts Account")
        harness.fillEditTextAt(0, LOCAL_ACCOUNT_NAME)
        harness.clickText("Add")

        harness.scrollToText("Visible Accounts")
        harness.scrollToText(LOCAL_ACCOUNT_NAME)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private fun waitForCondition(
        timeoutMs: Long = ContactsE2eHarness.CONTENT_TIMEOUT_MS,
        check: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (check()) return true
            SystemClock.sleep(ContactsE2eHarness.POLL_MS)
        }
        return check()
    }

    private companion object {
        const val FAV_FIRST = "E2EFavTarget"
        const val MULTI_A_FIRST = "E2EMultiAlpha"
        const val MULTI_B_FIRST = "E2EMultiBeta"
        const val MULTI_GROUP = "E2EMultiGroup"
        const val LOCAL_ACCOUNT_NAME = "E2ELocalAcct"
    }
}
