package com.vayunmathur.passwords.platform

import com.vayunmathur.passwords.data.Password
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression tests for the autofill-save site scoping in
 * [findAutofillSaveTarget] / [newAutofillSavedPassword].
 *
 * The bug: `onSaveRequest` used to pick the entry to update by username/email
 * alone (`candidates.firstOrNull { it.username == username || it.email == username }`),
 * ignoring the site the save came from. With a vault holding alice's bank
 * password, saving alice's new shop password overwrote the bank entry and
 * created no shop entry at all — after which the bank site was offered the
 * shop password.
 *
 * These are plain JVM tests: the matching helpers are framework-free by
 * design, so no Robolectric or vault is needed.
 */
class AutofillSaveTargetTest {

    private val bank = Password(
        id = 1, name = "Bank", username = "alice", password = "bank-pass",
        websites = listOf("https://bank.example.com"),
    )
    private val shop = Password(
        id = 2, name = "Shop", username = "alice", password = "shop-pass-old",
        websites = listOf("https://shop.example.com"),
    )

    @Test fun saveOnAnotherSiteDoesNotTargetExistingEntry() {
        // Exact bug scenario: only the bank entry exists; the save arrives
        // from shop.example.com with the same username.
        val target = findAutofillSaveTarget(
            candidates = listOf(bank),
            username = "alice",
            targetPackage = "com.android.chrome",
            targetWebDomain = "shop.example.com",
        )
        assertNull(target)
    }

    @Test fun savePicksTheSiteMatchingEntryNotTheFirstIdentityMatch() {
        val target = findAutofillSaveTarget(
            candidates = listOf(bank, shop),
            username = "alice",
            targetPackage = "com.android.chrome",
            targetWebDomain = "shop.example.com",
        )
        assertEquals(shop, target)
    }

    @Test fun saveOnSubdomainTargetsParentSiteEntry() {
        val target = findAutofillSaveTarget(
            candidates = listOf(bank),
            username = "alice",
            targetPackage = "com.android.chrome",
            targetWebDomain = "login.bank.example.com",
        )
        assertEquals(bank, target)
    }

    @Test fun saveInAppTargetsPackageEntryAndRejectsOtherApps() {
        val appEntry = Password(
            id = 3, name = "App", username = "alice", password = "app-pass",
            websites = listOf("android-app://com.example.app"),
        )
        assertEquals(
            appEntry,
            findAutofillSaveTarget(listOf(appEntry, bank), "alice", "com.example.app", null),
        )
        assertNull(findAutofillSaveTarget(listOf(appEntry), "alice", "com.other.app", null))
    }

    @Test fun saveMatchesOnEmailIdentityWithinSameSite() {
        val emailEntry = Password(
            id = 4, name = "Mail", username = "", email = "alice@example.com",
            password = "mail-pass", websites = listOf("example.com"),
        )
        assertEquals(
            emailEntry,
            findAutofillSaveTarget(
                listOf(emailEntry), "alice@example.com", "com.android.chrome", "example.com",
            ),
        )
        // Same identity, different site: still no target.
        assertNull(
            findAutofillSaveTarget(
                listOf(emailEntry), "alice@example.com", "com.android.chrome", "other.example",
            )
        )
    }

    @Test fun saveWithoutSiteContextKeepsIdentityOnlyUpdate() {
        assertEquals(
            bank,
            findAutofillSaveTarget(listOf(bank, shop), "alice", null, null),
        )
        assertNull(findAutofillSaveTarget(listOf(bank), "bob", null, null))
    }

    @Test fun identityMatchWithNoWebsitesCannotAbsorbScopedSave() {
        val siteless = Password(
            id = 5, name = "Manual", username = "alice", password = "manual-pass",
        )
        assertNull(
            findAutofillSaveTarget(
                listOf(siteless), "alice", "com.android.chrome", "shop.example.com",
            )
        )
    }

    @Test fun newEntryRecordsWebDomainOrAppPackage() {
        val web = newAutofillSavedPassword("alice", "new-pass", "com.android.chrome", "shop.example.com")
        assertEquals(listOf("shop.example.com"), web.websites)
        assertEquals("alice", web.username)
        assertEquals("", web.email)
        assertEquals("new-pass", web.password)

        val app = newAutofillSavedPassword("alice", "new-pass", "com.example.app", null)
        assertEquals(listOf("android-app://com.example.app"), app.websites)

        // A created entry must be findable by a later save/fill for its site.
        assertTrue(autofillSiteMatches(app.websites.single(), "com.example.app", null))
        assertTrue(autofillSiteMatches(web.websites.single(), "com.android.chrome", "shop.example.com"))
    }

    @Test fun newEntrySplitsEmailShapedUsername() {
        val entry = newAutofillSavedPassword("alice@example.com", "new-pass", null, "example.com")
        assertEquals("", entry.username)
        assertEquals("alice@example.com", entry.email)
        assertEquals(listOf("example.com"), entry.websites)
    }
}
