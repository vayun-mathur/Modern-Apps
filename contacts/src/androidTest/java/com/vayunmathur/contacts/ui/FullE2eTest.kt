package com.vayunmathur.contacts.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e test: launches Contacts, grants every requested permission, and
 * verifies startup loading resolves onto the Contacts tab with all three
 * sibling tabs (`Contacts`, `Groups`, `Settings`) reachable.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    private val harness = ContactsE2eHarness()

    @Test
    fun launch_grantsPermissions_showsContactsListAndTabs() {
        harness.launchList()
        harness.waitText(ContactsE2eHarness.CONTACTS_TAB)
        harness.waitText(ContactsE2eHarness.GROUPS_TAB)
        harness.waitText(ContactsE2eHarness.SETTINGS_TAB)

        // Visit Groups and Settings tabs, then return to Contacts.
        harness.clickText(ContactsE2eHarness.GROUPS_TAB)
        harness.waitDesc(ContactsE2eHarness.ADD_DESC)
        harness.clickText(ContactsE2eHarness.SETTINGS_TAB)
        harness.waitText("Display")
        harness.clickText(ContactsE2eHarness.CONTACTS_TAB)
        harness.waitDesc(ContactsE2eHarness.ADD_DESC)

        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
