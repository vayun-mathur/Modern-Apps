package com.vayunmathur.contacts.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: search contacts by name, by phone digits, and by a non-matching
 * query (asserting the empty search state), then clear search to restore rows.
 */
@RunWith(AndroidJUnit4::class)
class ContactsSearchTest {
    private val harness = ContactsE2eHarness()

    @Before
    fun setup() {
        harness.grantAllPermissions()
        cleanup()
        harness.insertRawContact(
            firstName = ALPHA_FIRST,
            lastName = "Smith",
            phones = listOf(ALPHA_PHONE),
        )
        harness.insertRawContact(
            firstName = BETA_FIRST,
            lastName = "Jones",
            phones = listOf(BETA_PHONE),
        )
    }

    @After
    fun cleanup() {
        harness.deleteProviderContactsNamed(ALPHA_FIRST)
        harness.deleteProviderContactsNamed(BETA_FIRST)
    }

    @Test
    fun search_byNameAndPhoneDigits_filtersAndRecovers() {
        harness.launchList()

        // Ensure both seeded contacts have loaded into the list.
        harness.waitText(ALPHA_FIRST, ContactsE2eHarness.ROW_TIMEOUT_MS)
        harness.waitText(BETA_FIRST, ContactsE2eHarness.ROW_TIMEOUT_MS)

        // 1. Search by name token.
        setSearchQuery(ALPHA_FIRST)
        assertNotNull(
            "matching contact missing when searching by name",
            harness.waitForObject(
                By.clickable(true).hasDescendant(By.text(ALPHA_FIRST)),
                ContactsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertTrue(
            "non-matching contact still listed after name filter",
            harness.waitGoneText(BETA_FIRST, ContactsE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // 2. Search by phone digits (Beta's unique trailing digits).
        setSearchQuery(BETA_PHONE_QUERY)
        assertNotNull(
            "matching contact missing when searching by phone digits",
            harness.waitForObject(
                By.clickable(true).hasDescendant(By.text(BETA_FIRST)),
                ContactsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertTrue(
            "non-matching contact still listed after phone-digit filter",
            harness.waitGoneText(ALPHA_FIRST, ContactsE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // 3. Non-matching query shows the empty search state.
        setSearchQuery("ZZZNoSuchContact9999")
        harness.waitText(ContactsE2eHarness.NO_CONTACTS_FOUND)

        // 4. Clearing search restores both contacts.
        setSearchQuery("")
        harness.waitText(ALPHA_FIRST)
        harness.waitText(BETA_FIRST)

        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private fun setSearchQuery(query: String) {
        // Clear any existing query via the SearchBar trailing clear button first.
        harness.clearAccessibilityCache()
        if (harness.device.findObject(By.desc("Close")) != null) {
            harness.clickDesc("Close", ContactsE2eHarness.SHORT_TIMEOUT_MS)
        }
        if (query.isEmpty()) return
        val searchField =
            harness.waitForObject(
                By.clazz(ContactsE2eHarness.EDIT_TEXT_CLASS),
                ContactsE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("search field never appeared", searchField)
        searchField!!.click()
        harness.waitForObject(
            By.clazz(ContactsE2eHarness.EDIT_TEXT_CLASS).focused(true),
            ContactsE2eHarness.SHORT_TIMEOUT_MS,
        )
        harness.device.executeShellCommand("input text $query")
        SystemClock.sleep(ContactsE2eHarness.SETTLE_MS)
    }

    private companion object {
        const val ALPHA_FIRST = "E2ESearchAlpha"
        const val BETA_FIRST = "E2ESearchBeta"
        const val ALPHA_PHONE = "5550112233"
        const val BETA_PHONE = "5550144556"
        const val BETA_PHONE_QUERY = "0144556"
    }
}
