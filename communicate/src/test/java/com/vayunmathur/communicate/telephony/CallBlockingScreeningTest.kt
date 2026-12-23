package com.vayunmathur.communicate.telephony

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.CommunicatePrefs
import com.vayunmathur.communicate.domain.CallBlockingMode
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Screening tests for [CallBlocker] across all three [CallBlockingMode] values and blocklist. */
@RunWith(RobolectricTestRunner::class)
class CallBlockingScreeningTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private class FakeContactsProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val cols = projection ?: arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME)
            val cursor = MatrixCursor(cols)
            if (uri.toString().contains("4155550101")) {
                cursor.addRow(arrayOf("Alice"))
            }
            return cursor
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }

    @Test
    fun `call blocker enforces all three modes and preserves explicit blocklist`() = runTest {
        Robolectric.buildContentProvider(FakeContactsProvider::class.java)
            .create(ContactsContract.AUTHORITY)
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)

        val prefs = CommunicatePrefs.get(app)
        val savedContact = "+14155550101"
        val unsavedCaller = "+14155550199"
        val blockedCaller = "+14155550177"
        prefs.addBlockedNumber(blockedCaller)

        try {
            // OFF: allows saved, unsaved, and hidden; still blocks explicit blocklist.
            prefs.setCallBlockingMode(CallBlockingMode.OFF)
            assertFalse(CallBlocker.isBlockedAwait(app, savedContact))
            assertFalse(CallBlocker.isBlockedAwait(app, unsavedCaller))
            assertFalse(CallBlocker.isBlockedAwait(app, null))
            assertTrue(CallBlocker.isBlockedAwait(app, blockedCaller))
            assertTrue(CallBlocker.isBlocked(app, blockedCaller))

            // BLOCK_HIDDEN: blocks hidden/private and explicit blocklist; allows saved & unsaved.
            prefs.setCallBlockingMode(CallBlockingMode.BLOCK_HIDDEN)
            assertFalse(CallBlocker.isBlockedAwait(app, savedContact))
            assertFalse(CallBlocker.isBlockedAwait(app, unsavedCaller))
            assertTrue(CallBlocker.isBlockedAwait(app, null))
            assertTrue(CallBlocker.isBlocked(app, ""))
            assertTrue(CallBlocker.isBlockedAwait(app, blockedCaller))

            // BLOCK_NON_CONTACTS: blocks hidden, unsaved, and explicit blocklist; allows saved contact.
            prefs.setCallBlockingMode(CallBlockingMode.BLOCK_NON_CONTACTS)
            assertFalse(CallBlocker.isBlockedAwait(app, savedContact))
            assertTrue(CallBlocker.isBlockedAwait(app, unsavedCaller))
            assertTrue(CallBlocker.isBlocked(app, unsavedCaller))
            assertTrue(CallBlocker.isBlockedAwait(app, null))
            assertTrue(CallBlocker.isBlockedAwait(app, blockedCaller))

            // Explicit blocklist even blocks a saved contact when OFF.
            prefs.addBlockedNumber(savedContact)
            prefs.setCallBlockingMode(CallBlockingMode.OFF)
            assertTrue(CallBlocker.isBlockedAwait(app, savedContact))
        } finally {
            prefs.removeBlockedNumber(blockedCaller)
            prefs.removeBlockedNumber(savedContact)
            prefs.setCallBlockingMode(CallBlockingMode.OFF)
        }
    }

    @Test
    fun `without READ_CONTACTS non-contacts mode still blocks hidden callers without rejecting dialable ones`() =
        runTest {
            Shadows.shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
            val prefs = CommunicatePrefs.get(app)
            val blockedCaller = "+14155550177"
            prefs.addBlockedNumber(blockedCaller)
            prefs.setCallBlockingMode(CallBlockingMode.BLOCK_NON_CONTACTS)
            try {
                assertTrue(CallBlocker.isBlockedAwait(app, null))
                assertTrue(CallBlocker.isBlockedAwait(app, blockedCaller))
                assertFalse(CallBlocker.isBlockedAwait(app, "+14155550199"))
            } finally {
                prefs.removeBlockedNumber(blockedCaller)
                prefs.setCallBlockingMode(CallBlockingMode.OFF)
            }
        }
}
