package com.vayunmathur.contacts.ui

import android.app.Application
import android.content.ContentProvider
import android.content.ContentProviderOperation
import android.content.ContentProviderResult
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.contacts.Route
import com.vayunmathur.contacts.data.CDKEmail
import com.vayunmathur.contacts.data.CDKEvent
import com.vayunmathur.contacts.data.CDKPhone
import com.vayunmathur.contacts.data.CDKStructuredPostal
import com.vayunmathur.contacts.data.CommPlatform
import com.vayunmathur.contacts.data.CommPref
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactDetails
import com.vayunmathur.contacts.data.Email
import com.vayunmathur.contacts.data.Event
import com.vayunmathur.contacts.data.LOCAL_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.Name
import com.vayunmathur.contacts.data.NewContactRestriction
import com.vayunmathur.contacts.data.PhoneNumber
import com.vayunmathur.contacts.data.ProviderAccount
import com.vayunmathur.contacts.data.WHATSAPP_ACCOUNT_TYPE
import com.vayunmathur.contacts.intents.isVcfIntent
import com.vayunmathur.contacts.platform.ContactAccount
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.contactFlow
import com.vayunmathur.contacts.platform.deleteLocalAccount
import com.vayunmathur.contacts.platform.encodeExtraAccountEntry
import com.vayunmathur.contacts.platform.loadSavedAccounts
import com.vayunmathur.contacts.platform.newContactDefaultAccount
import com.vayunmathur.contacts.platform.renameLocalAccount
import com.vayunmathur.contacts.ui.dialogs.DeleteAccountDialog
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavResultRegistry
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver

/** Regression tests for ViewModel, intent, picker, and UI audit fixes. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ContactsAuditRegressionTest {
    @get:Rule
    val rule = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @Test
    fun newContactDefaultAccountEnforcesCloudRestrictionAfterMessengerFallback() {
        val vm = ContactViewModel(app)
        vm.lastSelectedAccountState.value = ContactAccount("wa-user", WHATSAPP_ACCOUNT_TYPE)
        vm.newContactRestrictionState.value = NewContactRestriction(
            cloudAccount = ProviderAccount("cloud@example.com", "com.google"),
        )
        assertEquals(
            ContactAccount("cloud@example.com", "com.google"),
            vm.newContactDefaultAccount(),
        )
    }

    @Test
    fun renameAndDeleteLocalAccountReportErrorAndKeepRefsOnProviderFailure() = runBlocking {
        ShadowContentResolver.registerProviderInternal(
            ContactsContract.AUTHORITY,
            FailingWriteProvider(),
        )
        val vm = ContactViewModel(app)
        val account = ContactAccount("LocalBox", LOCAL_ACCOUNT_TYPE)
        val entry = encodeExtraAccountEntry(account.name, account.type)
        vm.dataStore.addStringToSetIfAbsent("extra_accounts_set", entry)

        val renameResult = CompletableDeferred<Pair<Boolean, String?>>()
        vm.renameLocalAccount(account, "RenamedBox") { ok, code -> renameResult.complete(ok to code) }
        assertEquals(false to "error", withTimeout(10_000) { renameResult.await() })
        assertTrue(vm.loadSavedAccounts().any { it.name == "LocalBox" })
        assertFalse(vm.loadSavedAccounts().any { it.name == "RenamedBox" })

        val deleteResult = CompletableDeferred<Pair<Boolean, String?>>()
        vm.deleteLocalAccount(account) { ok, code -> deleteResult.complete(ok to code) }
        assertEquals(false to "error", withTimeout(10_000) { deleteResult.await() })
        assertTrue(vm.loadSavedAccounts().any { it.name == "LocalBox" })
    }

    @Test
    fun contactFlowUpdatesForContactsInHiddenAccounts() = runBlocking {
        val vm = ContactViewModel(app)
        vm.syncFromSystem()
        val initial = Contact(
            id = 42L,
            accountType = LOCAL_ACCOUNT_TYPE,
            accountName = "HiddenAcc",
            isFavorite = false,
            details = ContactDetails.empty().copy(names = listOf(Name(1, "", "Old", "", "", ""))),
        )
        val updated = initial.copy(
            details = initial.details.copy(names = listOf(Name(1, "", "New", "", "", ""))),
        )
        vm.allContactsState.value = listOf(initial)
        assertEquals("Old", vm.contactFlow(42L).first()?.name?.firstName)
        vm.allContactsState.value = listOf(updated)
        assertEquals("New", vm.contactFlow(42L).first()?.name?.firstName)
    }

    @Test
    fun contactItemPickHandlesDirMimeTypesAndUnknownMimeWithoutCrashing() {
        val picked = mutableListOf<Uri>()
        val contact = Contact(
            id = 7L,
            accountType = null,
            accountName = null,
            isFavorite = false,
            details = ContactDetails.empty().copy(
                names = listOf(Name(1, "", "Ada", "", "Lovelace", "")),
                phoneNumbers = listOf(PhoneNumber(11L, "+14155550101", CDKPhone.TYPE_MOBILE)),
                emails = listOf(Email(12L, "ada@example.com", CDKEmail.TYPE_HOME)),
            ),
        )
        rule.setContent {
            DynamicTheme {
                Column {
                    ContactItemPick(contact, CDKPhone.CONTENT_TYPE, emptySet()) { picked += it }
                    ContactItemPick(contact, CDKEmail.CONTENT_TYPE, emptySet()) { picked += it }
                    ContactItemPick(contact, CDKStructuredPostal.CONTENT_TYPE, emptySet()) { picked += it }
                    ContactItemPick(contact, "application/x-unknown", emptySet()) { picked += it }
                }
            }
        }
        rule.onNodeWithText("+14155550101", substring = true).performClick()
        rule.onNodeWithText("ada@example.com", substring = true).performClick()
        assertEquals(2, picked.size)
        assertTrue(picked[0].toString().endsWith("/11"))
        assertTrue(picked[1].toString().endsWith("/12"))
    }

    @Test
    fun deleteAccountDialogCallsOnDismissOnlyOnceOnConfirm() {
        ShadowContentResolver.registerProviderInternal(
            ContactsContract.AUTHORITY,
            FailingWriteProvider(),
        )
        val vm = ContactViewModel(app)
        var dismissCount = 0
        rule.setContent {
            DynamicTheme {
                DeleteAccountDialog(
                    viewModel = vm,
                    target = ContactAccount("LocalBox", LOCAL_ACCOUNT_TYPE),
                    onDismiss = { dismissCount++ },
                )
            }
        }
        rule.onNodeWithText(app.getString(UiR.string.delete)).performClick()
        rule.waitForIdle()
        assertEquals(1, dismissCount)
    }

    @Test
    fun commPrefNoneOptionClearsPreference() {
        val updates = mutableListOf<ContactViewModel.ContactDraft>()
        val draft = ContactViewModel.ContactDraft(
            phoneNumbers = listOf(PhoneNumber(1L, "+14155550101", CDKPhone.TYPE_MOBILE)),
            commPref = CommPref(1L, "+14155550101", CommPlatform.SIGNAL),
        )
        rule.setContent {
            DynamicTheme {
                EditContactCommPrefSection(
                    draft = draft,
                    contactId = 1L,
                    onUpdate = { updates += it },
                )
            }
        }
        rule.onNodeWithText("Signal", substring = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(UiR.string.none)).performClick()
        rule.waitForIdle()
        assertTrue(updates.any { it.commPref == null }, "Selecting None must clear commPref, updates=$updates")
    }

    @Test
    fun editContactDateDetailsUsesDistinctPickerIdsForMultipleUnsavedDates() {
        val backStack = NavBackStack<Route>(arrayOf(Route.ContactsList))
        val events = listOf(
            Event(0L, LocalDate(2020, 1, 10), CDKEvent.TYPE_ANNIVERSARY),
            Event(0L, LocalDate(2021, 5, 20), CDKEvent.TYPE_OTHER),
        )
        rule.setContent {
            CompositionLocalProvider(LocalNavResultRegistry provides NavResultRegistry()) {
                DynamicTheme {
                    Column {
                        EditContactDateDetails(
                            backStack = backStack,
                            details = events,
                            onDetailsChange = {},
                            icon = { DateDetailsAddIcon() },
                            options = listOf(CDKEvent.TYPE_ANNIVERSARY, CDKEvent.TYPE_OTHER, CDKEvent.TYPE_CUSTOM),
                        )
                    }
                }
            }
        }
        val clickableNodes = rule.onAllNodes(hasClickAction())
        // Tap both date rows' overlay click areas (the wide clickables with initial dates).
        val datesOpened = mutableListOf<Route.EventDatePickerDialog>()
        val count = clickableNodes.fetchSemanticsNodes().size
        for (i in 0 until count) {
            val before = backStack.backStack.size
            runCatching { clickableNodes[i].performClick() }
            rule.waitForIdle()
            if (backStack.backStack.size > before) {
                val top = backStack.last()
                if (top is Route.EventDatePickerDialog) {
                    datesOpened += top
                }
                backStack.pop()
            }
        }
        val distinctIds = datesOpened.map { it.id }.toSet()
        assertEquals(2, distinctIds.size, "Expected 2 distinct picker IDs for 2 unsaved dates, got $datesOpened")
    }

    @Test
    fun isVcfIntentMatchesCaseInsensitiveMimeAndExtraStreamVcf() {
        val upperMime = Intent(Intent.ACTION_VIEW).apply {
            type = "TEXT/VCARD"
        }
        assertTrue(isVcfIntent(upperMime))

        val sendStream = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, Uri.parse("content://downloads/export.VCF"))
        }
        assertTrue(isVcfIntent(sendStream))

        val plainImage = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, Uri.parse("content://downloads/photo.jpg"))
        }
        assertFalse(isVcfIntent(plainImage))
    }

    private class FailingWriteProvider : ContentProvider() {
        override fun onCreate(): Boolean = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor = MatrixCursor(projection ?: arrayOf("_id"))

        override fun applyBatch(
            operations: ArrayList<ContentProviderOperation>,
        ): Array<ContentProviderResult> {
            throw SecurityException("provider write denied")
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            throw SecurityException("provider delete denied")
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
