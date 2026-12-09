package com.vayunmathur.appstore.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The unarchive broadcast contract, pinned against the SDK: every literal
 * here is the API-35 constant the compileSdk 37 stubs publish
 * (`Intent.ACTION_UNARCHIVE_PACKAGE`,
 * `PackageInstaller.EXTRA_UNARCHIVE_*`, `api-versions.xml` since="35").
 */
class UnarchiveRequestTest {

    private val self = "com.vayunmathur.appstore"

    @Test
    fun `platform action and extra names are pinned`() {
        assertEquals("android.intent.action.UNARCHIVE_PACKAGE", UnarchiveRequest.ACTION_UNARCHIVE_PACKAGE)
        assertEquals(
            "android.content.pm.extra.UNARCHIVE_PACKAGE_NAME",
            UnarchiveRequest.EXTRA_PACKAGE_NAME,
        )
        assertEquals("android.content.pm.extra.UNARCHIVE_ID", UnarchiveRequest.EXTRA_UNARCHIVE_ID)
        assertEquals("android.content.pm.extra.UNARCHIVE_ALL_USERS", UnarchiveRequest.EXTRA_ALL_USERS)
    }

    @Test
    fun `a well formed broadcast parses`() {
        assertEquals(
            UnarchiveRequest("com.example.app", 7, true),
            UnarchiveRequest.parse(
                UnarchiveRequest.ACTION_UNARCHIVE_PACKAGE, "com.example.app", 7, true,
            ),
        )
    }

    @Test
    fun `other actions do not parse`() {
        assertNull(
            UnarchiveRequest.parse("android.intent.action.PACKAGE_REMOVED", "com.example.app", 7, false),
        )
        assertNull(UnarchiveRequest.parse(null, "com.example.app", 7, false))
    }

    @Test
    fun `a missing package or id does not parse`() {
        assertNull(
            UnarchiveRequest.parse(UnarchiveRequest.ACTION_UNARCHIVE_PACKAGE, null, 7, false),
        )
        assertNull(
            UnarchiveRequest.parse(UnarchiveRequest.ACTION_UNARCHIVE_PACKAGE, "  ", 7, false),
        )
        assertNull(
            UnarchiveRequest.parse(UnarchiveRequest.ACTION_UNARCHIVE_PACKAGE, "com.example.app", -1, false),
        )
    }

    @Test
    fun `our archived app is restored`() {
        assertTrue(UnarchiveRequest.shouldRestore(true, self, null, self))
        assertTrue(UnarchiveRequest.shouldRestore(true, "com.android.vending", self, self))
    }

    @Test
    fun `another installers archived app is not restored by us`() {
        assertFalse(UnarchiveRequest.shouldRestore(true, "com.android.vending", null, self))
        assertFalse(UnarchiveRequest.shouldRestore(true, null, null, self))
    }

    @Test
    fun `a package that is not archived is not restored`() {
        assertFalse(UnarchiveRequest.shouldRestore(false, self, self, self))
    }
}
