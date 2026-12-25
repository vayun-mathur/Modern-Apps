package com.vayunmathur.contacts.data

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.SimPhonebookContract
import android.telephony.SubscriptionManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.domain.ProviderSimAccount
import com.vayunmathur.contacts.domain.SimRecord
import com.vayunmathur.contacts.domain.SimWriteFailureReason
import com.vayunmathur.contacts.platform.ContactAccount
import com.vayunmathur.contacts.platform.ContactDetailsUiState
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.ContactsActions
import com.vayunmathur.contacts.platform.PackageUtils
import com.vayunmathur.contacts.platform.clearEditDraft
import com.vayunmathur.contacts.platform.importVcfContacts
import com.vayunmathur.contacts.platform.initEditDraft
import com.vayunmathur.contacts.platform.persistSimContact
import com.vayunmathur.contacts.platform.saveEditDraft
import com.vayunmathur.contacts.platform.transferContacts
import com.vayunmathur.contacts.platform.updateEditDraft
import com.vayunmathur.contacts.sync.deleteContactById
import com.vayunmathur.contacts.sync.loadWearContacts
import com.vayunmathur.contacts.ui.AccountSelectorDropdown
import com.vayunmathur.contacts.ui.ContactDetailsScreen
import com.vayunmathur.contacts.ui.ContactListPick
import com.vayunmathur.contacts.ui.EditContactDetailGroups
import com.vayunmathur.library.ui.DynamicTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowSubscriptionManager
import java.io.ByteArrayOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * End-to-end regression suite pinning subtle SIM / eSIM edge cases across dual-SIM isolation,
 * ContactsProvider mirror deduplication (phone + Wear), EF_ADN hardware limits (GSM-7/UCS-2/emoji,
 * full SIM, phone sanitization, numberless rejection, zero-data-loss failed edits), legacy ICC
 * shared-number delete safety, transient failure cache preservation, unnamed SIM starring,
 * multi-select sequential SIM delete, vCard export/import, and UI formatting/search.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SimEdgeCasesRegressionTest {
    @get:Rule
    val composeRule = createComposeRule()

    /** Dual-SIM ContactsProvider with mirrored SIM raw contacts alongside regular device contacts. */
    class MirroredSimContactsProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val cols = projection ?: defaultCols(uri)
            val cursor = MatrixCursor(cols)
            when {
                uri.toString().contains("raw_contacts") ->
                    rawContacts.forEach { row -> cursor.addRow(cols.map { row[it] }) }
                uri.toString().contains("data") ->
                    dataRows.forEach { row -> cursor.addRow(cols.map { row[it] }) }
            }
            return cursor
        }

        private fun defaultCols(uri: Uri): Array<String> =
            if (uri.toString().contains("raw_contacts")) {
                arrayOf(
                    ContactsContract.RawContacts._ID,
                    ContactsContract.RawContacts.DISPLAY_NAME_PRIMARY,
                    ContactsContract.RawContacts.STARRED,
                    ContactsContract.RawContacts.ACCOUNT_NAME,
                    ContactsContract.RawContacts.ACCOUNT_TYPE,
                    ContactsContract.RawContacts.CUSTOM_RINGTONE,
                )
            } else {
                arrayOf(
                    ContactsContract.Data.RAW_CONTACT_ID,
                    ContactsContract.Data._ID,
                    ContactsContract.Data.MIMETYPE,
                    ContactsContract.Data.CONTACT_ID,
                    ContactsContract.Data.DATA1,
                    ContactsContract.Data.DATA2,
                    ContactsContract.Data.DATA3,
                    ContactsContract.Data.DATA4,
                    ContactsContract.Data.DATA5,
                    ContactsContract.Data.DATA6,
                    ContactsContract.Data.DATA7,
                    ContactsContract.Data.DATA8,
                    ContactsContract.Data.DATA9,
                    ContactsContract.Data.DATA10,
                    ContactsContract.Data.DATA15,
                )
            }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 1

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 1

        override fun getType(uri: Uri): String? = null

        companion object {
            val rawContacts = mutableListOf<Map<String, Any?>>()
            val dataRows = mutableListOf<Map<String, Any?>>()

            fun reset() {
                rawContacts.clear()
                dataRows.clear()
            }

            fun addContact(
                id: Long,
                first: String,
                last: String,
                phone: String,
                accountName: String?,
                accountType: String?,
            ) {
                val full = listOf(first, last).filter { it.isNotBlank() }.joinToString(" ")
                rawContacts +=
                    mapOf(
                        ContactsContract.RawContacts._ID to id,
                        ContactsContract.RawContacts.DISPLAY_NAME_PRIMARY to full,
                        ContactsContract.RawContacts.STARRED to 0,
                        ContactsContract.RawContacts.ACCOUNT_NAME to accountName,
                        ContactsContract.RawContacts.ACCOUNT_TYPE to accountType,
                        ContactsContract.RawContacts.CUSTOM_RINGTONE to null,
                        ContactsContract.RawContacts.CONTACT_ID to id,
                    )
                dataRows +=
                    mapOf(
                        ContactsContract.Data.RAW_CONTACT_ID to id,
                        ContactsContract.Data._ID to (id * 100 + 1),
                        ContactsContract.Data.MIMETYPE to CDKSName.CONTENT_ITEM_TYPE,
                        ContactsContract.Data.CONTACT_ID to id,
                        ContactsContract.Data.DATA1 to full,
                        ContactsContract.Data.DATA2 to first,
                        ContactsContract.Data.DATA3 to last,
                    )
                dataRows +=
                    mapOf(
                        ContactsContract.Data.RAW_CONTACT_ID to id,
                        ContactsContract.Data._ID to (id * 100 + 2),
                        ContactsContract.Data.MIMETYPE to CDKPhone.CONTENT_ITEM_TYPE,
                        ContactsContract.Data.CONTACT_ID to id,
                        ContactsContract.Data.DATA1 to phone,
                        ContactsContract.Data.DATA2 to CDKPhone.TYPE_MOBILE,
                    )
            }
        }
    }

    /** Legacy ICC provider that can simulate shared-number contacts and transient query failures. */
    class ToggleableIccProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            if (throwOnQuery) throw IllegalStateException("modem busy")
            val cursor = MatrixCursor(arrayOf("name", "number", "emails", "_id"))
            rows.forEachIndexed { idx, row ->
                cursor.addRow(arrayOf<Any?>(row.first, row.second, null, idx.toLong()))
            }
            return cursor
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            deleteSelections += selection.orEmpty()
            var tag: String? = null
            var number: String? = null
            selection.orEmpty().split(" AND ").forEach { part ->
                val kv = part.split("=", limit = 2)
                if (kv.size != 2) return@forEach
                val v = kv[1].trim().removeSurrounding("'")
                when (kv[0].trim()) {
                    "tag", "name" -> tag = v
                    "number" -> number = v
                }
            }
            // Simulate a provider where exact tag match fails for "Bob" (e.g. hidden ANR mismatch)
            // so only a dangerous number-only fallback would match "Alice".
            if (tag == "Bob") return 0
            val idx =
                rows.indexOfFirst { (rName, rNum) ->
                    (tag == null || rName == tag) && (number == null || rNum == number)
                }
            if (idx < 0) return 0
            rows.removeAt(idx)
            return 1
        }

        override fun getType(uri: Uri): String? = null

        companion object {
            val rows = mutableListOf<Pair<String, String>>()
            val deleteSelections = mutableListOf<String>()
            var throwOnQuery = false

            fun reset(seed: List<Pair<String, String>>) {
                rows.clear()
                rows += seed
                deleteSelections.clear()
                throwOnQuery = false
            }
        }
    }

    private class FakeProviderSimAccountSource(
        private val sims: List<ProviderSimAccount>,
    ) : DefaultAccountSource {
        override fun defaultAccountForNewContacts(): DefaultAccountSnapshot? = null
        override fun customLocalAccount(): ProviderAccount? = null
        override fun providerSimAccounts(): List<ProviderAccount> = sims.map { ProviderAccount(it.name, it.type) }
        override fun providerSimAccountDetails(): List<ProviderSimAccount> = sims
    }

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE)
        ShadowContentResolver.registerProviderInternal(
            ContactsContract.AUTHORITY,
            MirroredSimContactsProvider(),
        )
        ShadowContentResolver.registerProviderInternal(
            SimPhonebookContract.AUTHORITY,
            SimPhonebookContractTest.FakeSimPhonebookProvider(),
        )
        MirroredSimContactsProvider.reset()
        configureDualSim()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun configureDualSim() {
        val sim1 =
            ShadowSubscriptionManager.SubscriptionInfoBuilder
                .newBuilder()
                .setId(1)
                .setSimSlotIndex(0)
                .setDisplayName("SIM 1")
                .setCarrierName("T-Mobile")
                .setNumber("+14155550100")
                .setIsEmbedded(false)
                .buildSubscriptionInfo()
        val sim2 =
            ShadowSubscriptionManager.SubscriptionInfoBuilder
                .newBuilder()
                .setId(2)
                .setSimSlotIndex(1)
                .setDisplayName("SIM 2")
                .setCarrierName("Vodafone")
                .setNumber("+442079460958")
                .setIsEmbedded(true)
                .buildSubscriptionInfo()
        val subMgr = app.getSystemService(SubscriptionManager::class.java)
        shadowOf(subMgr).setActiveSubscriptionInfoList(listOf(sim1, sim2))
        shadowOf(subMgr).setPhoneNumber(1, "+14155550100")
        shadowOf(subMgr).setPhoneNumber(2, "+442079460958")
    }

    private fun awaitSaveDraft(vm: ContactViewModel): Triple<Boolean, String?, Long?> {
        val deferred = CompletableDeferred<Triple<Boolean, String?, Long?>>()
        vm.saveEditDraft { ok, err, id -> deferred.complete(Triple(ok, err, id)) }
        return runBlocking { withTimeout(10_000) { deferred.await() } }
    }

    @Test
    fun coldStartDualSimMirrorDedupEliminatesDuplicatesWithoutCrossSlotSuppression() {
        MirroredSimContactsProvider.addContact(10L, "Alice", "", "+14155550101", "SIM1", "com.android.sim")
        MirroredSimContactsProvider.addContact(11L, "Bob", "", "+442079460111", "SIM2", "com.android.sim")
        MirroredSimContactsProvider.addContact(12L, "Local", "Only", "+14155550999", null, null)

        SimPhonebookContractTest.FakeSimPhonebookProvider.reset(
            efs =
                listOf(
                    SimPhonebookContractTest.EfSpec(subId = 1, slotIndex = 0, maxRecords = 50),
                    SimPhonebookContractTest.EfSpec(subId = 2, slotIndex = 1, maxRecords = 50),
                ),
            records =
                mapOf(
                    1 to listOf(SimPhonebookContractTest.AdnSlot(1, "Alice", "+14155550101")),
                    // SIM 2 direct read returns empty: mirrored provider row for Bob (slot 1) MUST survive!
                    2 to emptyList(),
                ),
        )
        val simAccountSource =
            FakeProviderSimAccountSource(
                listOf(
                    ProviderSimAccount("SIM1", "com.android.sim", simSlotIndex = 0, efType = 1),
                    ProviderSimAccount("SIM2", "com.android.sim", simSlotIndex = 1, efType = 1),
                ),
            )
        val vm = ContactViewModel(app, simAccountSource)
        runBlocking { vm.syncFromSystem() }

        val names = vm.allContactsForExport.value.map { it.name.value.trim() }.sorted()
        assertEquals(
            listOf("Alice", "Bob", "Local Only"),
            names,
            "SIM 1 mirror must be deduplicated on cold start while SIM 2 mirror survives empty direct read",
        )
    }

    @Test
    fun formattedPhoneSanitizationAndFullSimInsertRejection() {
        SimPhonebookContractTest.FakeSimPhonebookProvider.reset(
            efs = listOf(SimPhonebookContractTest.EfSpec(subId = 1, slotIndex = 0, maxRecords = 2, nameMaxLength = 14)),
            records = mapOf(1 to listOf(SimPhonebookContractTest.AdnSlot(1, "Existing", "+14155550101"))),
        )
        val vm = ContactViewModel(app)
        runBlocking { vm.syncFromSystem() }

        vm.initEditDraft(null)
        vm.updateEditDraft {
            it.copy(
                accountType = SIM_ACCOUNT_TYPE,
                accountName = "1",
                firstName = "Sanitized",
                phoneNumbers = listOf(PhoneNumber(0, "+1 (415) 555-0199", CDKPhone.TYPE_MOBILE)),
            )
        }
        val (okInsert, errInsert, savedId) = awaitSaveDraft(vm)
        assertTrue(okInsert, "formatted SIM phone insert should succeed, err=$errInsert")
        assertNotNull(savedId)
        assertEquals(
            "+14155550199",
            SimPhonebookContractTest.FakeSimPhonebookProvider.recordsBySub[1]?.first { it.name == "Sanitized" }?.phoneNumber,
        )

        // SIM is now full (2/2 records): new insert returns SIM storage full error.
        runBlocking { vm.syncFromSystem() }
        vm.initEditDraft(null)
        vm.updateEditDraft {
            it.copy(
                accountType = SIM_ACCOUNT_TYPE,
                accountName = "1",
                firstName = "Overflow",
                phoneNumbers = listOf(PhoneNumber(0, "+14155550222", CDKPhone.TYPE_MOBILE)),
            )
        }
        val (okFull, errFull, _) = awaitSaveDraft(vm)
        assertFalse(okFull)
        assertEquals(app.getString(R.string.sim_storage_full), errFull)
    }

    @Test
    fun rejectedSimEditPreservesOldContactAndValidationMessagesAreSpecific() {
        SimPhonebookContractTest.FakeSimPhonebookProvider.reset(
            efs = listOf(SimPhonebookContractTest.EfSpec(subId = 1, slotIndex = 0, maxRecords = 1, nameMaxLength = 14)),
            records = mapOf(1 to listOf(SimPhonebookContractTest.AdnSlot(1, "Existing", "+14155550101"))),
        )
        val vm = ContactViewModel(app)
        runBlocking { vm.syncFromSystem() }
        val existingId = vm.allContactsForExport.value.first { isSimAccountType(it.accountType) }.id

        // Too-long emoji/UCS-2 name on edit fails cleanly WITHOUT deleting the existing SIM contact!
        vm.initEditDraft(existingId)
        vm.updateEditDraft { it.copy(firstName = "Alice 😀🎉🚀🔥") }
        val (okEmoji, errEmoji, _) = awaitSaveDraft(vm)
        assertFalse(okEmoji)
        assertEquals(app.getString(R.string.sim_name_too_long), errEmoji)
        assertEquals(1, SimPhonebookContractTest.FakeSimPhonebookProvider.recordsBySub[1]?.size)

        // Valid in-place edit on the FULL SIM still succeeds and preserves stable slot ID!
        vm.updateEditDraft { it.copy(firstName = "Updated") }
        val (okEdit, errEdit, editedId) = awaitSaveDraft(vm)
        assertTrue(okEdit, "in-place edit on full SIM must succeed, err=$errEdit")
        assertEquals(existingId, editedId, "slot-addressed SIM contact ID must stay 100% stable across edits")

        // Name-only (no phone) and non-dialable phone return specific validation errors.
        vm.clearEditDraft()
        vm.initEditDraft(null)
        vm.updateEditDraft {
            it.copy(
                accountType = SIM_ACCOUNT_TYPE,
                accountName = "1",
                firstName = "NoNumber",
                phoneNumbers = listOf(PhoneNumber(0, "", CDKPhone.TYPE_MOBILE)),
            )
        }
        val (okNoPhone, errNoPhone, _) = awaitSaveDraft(vm)
        assertFalse(okNoPhone)
        assertEquals(app.getString(R.string.sim_phone_required), errNoPhone)

        vm.updateEditDraft { it.copy(phoneNumbers = listOf(PhoneNumber(0, "not-a-number", CDKPhone.TYPE_MOBILE))) }
        val (okInvalid, errInvalid, _) = awaitSaveDraft(vm)
        assertFalse(okInvalid)
        assertEquals(app.getString(R.string.sim_invalid_phone), errInvalid)
    }

    @Test
    fun dualSimIdenticalNameNumberAndSlotAreStrictlyIsolatedAcrossEditDeleteAndMove() {
        SimPhonebookContractTest.FakeSimPhonebookProvider.reset(
            efs =
                listOf(
                    SimPhonebookContractTest.EfSpec(subId = 1, slotIndex = 0, maxRecords = 10),
                    SimPhonebookContractTest.EfSpec(subId = 2, slotIndex = 1, maxRecords = 1),
                ),
            records =
                mapOf(
                    1 to listOf(SimPhonebookContractTest.AdnSlot(1, "Shared", "+14155550100")),
                    2 to listOf(SimPhonebookContractTest.AdnSlot(1, "Shared", "+14155550100")),
                ),
        )
        val vm = ContactViewModel(app)
        runBlocking { vm.syncFromSystem() }

        val sims = vm.allContactsForExport.value.filter { isSimAccountType(it.accountType) }
        assertEquals(2, sims.size)
        val sim1Contact = sims.first { it.accountName == "1" }
        val sim2Contact = sims.first { it.accountName == "2" }
        assertNotEquals(sim1Contact.id, sim2Contact.id, "same slot on different SIMs must have distinct IDs")

        // Moving SIM 1 contact into FULL SIM 2 fails cleanly WITHOUT deleting SIM 1's contact!
        val moveRes = CompletableDeferred<Triple<Int, Int, String?>>()
        var rejection: String? = null
        vm.transferContacts(listOf(sim1Contact.id), "2", SIM_ACCOUNT_TYPE, onRejected = { rejection = it }) { m, f, _ ->
            moveRes.complete(Triple(m, f, rejection))
        }
        val (moved, failed, msg) = runBlocking { withTimeout(10_000) { moveRes.await() } }
        assertEquals(0, moved)
        assertEquals(1, failed)
        assertEquals(app.getString(R.string.sim_storage_full), msg)
        assertEquals(1, SimPhonebookContractTest.FakeSimPhonebookProvider.recordsBySub[1]?.size)

        // Editing SIM 2 slot 1 leaves SIM 1 slot 1 completely untouched.
        val editedSim2 =
            sim2Contact.copy(
                details = sim2Contact.details.copy(names = listOf(Name(0, "", "OnlySim2", "", "", ""))),
            )
        assertTrue(runBlocking { vm.persistSimContact(editedSim2) })
        assertEquals("Shared", SimPhonebookContractTest.FakeSimPhonebookProvider.recordsBySub[1]?.single()?.name)
        assertEquals("OnlySim2", SimPhonebookContractTest.FakeSimPhonebookProvider.recordsBySub[2]?.single()?.name)

        // Deleting SIM 2 slot 1 leaves SIM 1 slot 1 intact.
        assertTrue(SimPhonebookStore.deleteRecord(ctx, SimPhonebookStore.listRecords(ctx).first { it.subscriptionId == 2 }))
        assertEquals(1, SimPhonebookContractTest.FakeSimPhonebookProvider.recordsBySub[1]?.size)
        assertTrue(SimPhonebookContractTest.FakeSimPhonebookProvider.recordsBySub[2].orEmpty().isEmpty())
    }

    @Test
    fun editingVanishedSimContactNeverSpawnsGhostDuplicate() {
        SimPhonebookContractTest.FakeSimPhonebookProvider.reset(
            efs = listOf(SimPhonebookContractTest.EfSpec(subId = 1, slotIndex = 0, maxRecords = 10)),
            records = mapOf(1 to emptyList()),
        )
        val vm = ContactViewModel(app)
        runBlocking { vm.syncFromSystem() }

        val ghost =
            SimContactsDataSource.simContactToContact(
                SimContact(id = 9, name = "Vanished", number = "+14155550999", subscriptionId = 1, recordNumber = 9),
            )
        assertFalse(runBlocking { vm.persistSimContact(ghost) })
        assertTrue(SimPhonebookContractTest.FakeSimPhonebookProvider.recordsBySub[1].orEmpty().isEmpty())
    }

    @Test
    fun legacySharedNumberDeleteNeverDeletesWrongNamedSiblingAndTransientErrorPreservesCache() {
        // Unregister SimPhonebookContract by using a throwing/absent setup via legacy ICC only.
        ShadowContentResolver.registerProviderInternal("icc", ToggleableIccProvider())
        val subMgr = app.getSystemService(SubscriptionManager::class.java)
        shadowOf(subMgr).setActiveSubscriptionInfoList(emptyList())
        ToggleableIccProvider.reset(
            listOf(
                "Alice" to "+14155550100",
                "Bob" to "+14155550100",
            ),
        )

        // Deleting "Bob" when tag match misses must NOT fall back to number-only and delete "Alice"!
        val bobRecord = SimRecord(rawId = 1, name = "Bob", number = "+14155550100")
        assertFalse(LegacyIccAdnBackend.delete(ctx, bobRecord, emptyList()))
        assertEquals(
            listOf("Alice" to "+14155550100", "Bob" to "+14155550100"),
            ToggleableIccProvider.rows.toList(),
        )
        assertTrue(
            ToggleableIccProvider.deleteSelections.none { it == "number='+14155550100'" },
            "named SIM record must never issue number-only delete: ${ToggleableIccProvider.deleteSelections}",
        )

        // Transient modem error on refresh preserves already-loaded SIM contacts instead of blanking them!
        val vm = ContactViewModel(app)
        runBlocking { vm.syncFromSystem() }
        assertEquals(2, vm.allContactsForExport.value.count { isSimAccountType(it.accountType) })

        ToggleableIccProvider.throwOnQuery = true
        runBlocking { vm.syncFromSystem() }
        assertEquals(
            2,
            vm.allContactsForExport.value.count { isSimAccountType(it.accountType) },
            "transient SIM provider failure must keep cached SIM contacts intact",
        )
    }

    @Test
    fun unnamedSimFavoriteToggleDoesNotMutateSimHardwareAndSequentialMultiDeleteWorks() {
        SimPhonebookContractTest.FakeSimPhonebookProvider.reset(
            efs = listOf(SimPhonebookContractTest.EfSpec(subId = 1, slotIndex = 0, maxRecords = 10)),
            records =
                mapOf(
                    1 to
                        listOf(
                            SimPhonebookContractTest.AdnSlot(1, "", "+14155550101"),
                            SimPhonebookContractTest.AdnSlot(2, "Dup\u0000\u00FF", "+14155550102\uFFFF"),
                            SimPhonebookContractTest.AdnSlot(3, "Dup", "+14155550102"),
                        ),
                ),
        )
        val vm = ContactViewModel(app)
        runBlocking { vm.syncFromSystem() }

        // EF padding in name & number was stripped cleanly on read.
        val dup2 = vm.allContactsForExport.value.first { it.simIndex == 2L }
        assertEquals("Dup", dup2.name.value)
        assertEquals("+14155550102", dup2.details.phoneNumbers.single().number)

        // Toggling favorite on an unnamed SIM contact stores favorite locally WITHOUT rewriting name on SIM!
        val unnamed = vm.allContactsForExport.value.first { it.simIndex == 1L }
        assertEquals("", unnamed.name.value)
        assertTrue(vm.repository.toggleFavorite(unnamed))
        assertTrue(vm.allContactsForExport.value.first { it.simIndex == 1L }.isFavorite)
        assertEquals(
            "",
            SimPhonebookContractTest.FakeSimPhonebookProvider.recordsBySub[1]?.first { it.recordNumber == 1 }?.name,
            "starring an unnamed SIM contact must not rewrite its EF_ADN name",
        )

        // Wear delete clears local favorite key from ContactsPrefs so recycled slots never inherit stale stars!
        assertTrue(deleteContactById(ctx, unnamed.id))
        assertFalse(ContactsPrefs(ctx).isFavoriteSimRecord(SimRecord(rawId = 1, name = "", number = "+14155550101", subscriptionId = 1, recordNumber = 1)))

        // Multi-select sequential delete removes both remaining duplicate slots cleanly.
        runBlocking { vm.syncFromSystem() }
        val remainingIds = vm.allContactsForExport.value.filter { isSimAccountType(it.accountType) }.map { it.id }
        assertEquals(2, remainingIds.size)
        vm.deleteContacts(remainingIds)
        val deadline = System.nanoTime() + 10_000_000_000L
        while (
            SimPhonebookContractTest.FakeSimPhonebookProvider.recordsBySub[1].orEmpty().isNotEmpty() &&
            System.nanoTime() < deadline
        ) {
            Thread.sleep(20)
        }
        assertTrue(SimPhonebookContractTest.FakeSimPhonebookProvider.recordsBySub[1].orEmpty().isEmpty())
    }

    @Test
    fun wearExportVcfImportFullSimAndNegativeIdPlatformLookupAreSafe() {
        SimPhonebookContractTest.FakeSimPhonebookProvider.reset(
            efs = listOf(SimPhonebookContractTest.EfSpec(subId = 1, slotIndex = 0, maxRecords = 1)),
            records = mapOf(1 to listOf(SimPhonebookContractTest.AdnSlot(1, "Alice", "+14155550101"))),
        )
        val vm = ContactViewModel(app)
        runBlocking { vm.syncFromSystem() }

        // Negative SIM ID never crashes or queries ContactsProvider for messenger platforms.
        val simContact = vm.allContactsForExport.value.first { isSimAccountType(it.accountType) }
        assertFalse(PackageUtils.getContactPlatforms(ctx, simContact.id).hasAnyPlatform)

        // vCard export includes SIM contacts with name and phone.
        val out = ByteArrayOutputStream()
        runBlocking { VcfUtils.exportContacts(listOf(simContact), out) }
        val vcf = out.toString(Charsets.UTF_8.name())
        assertTrue(vcf.contains("FN:Alice"))
        assertTrue(vcf.contains("+14155550101"))

        // Importing VCF into a full SIM surfaces sim_storage_full instead of silently succeeding!
        val importErr = CompletableDeferred<String?>()
        val toImport =
            Contact(
                id = 0L,
                accountType = null,
                accountName = null,
                isFavorite = false,
                details =
                    ContactDetails.empty().copy(
                        names = listOf(Name(0, "", "Extra", "", "", "")),
                        phoneNumbers = listOf(PhoneNumber(0, "+14155550222", CDKPhone.TYPE_MOBILE)),
                    ),
            )
        vm.importVcfContacts(listOf(toImport), "1", SIM_ACCOUNT_TYPE) { importErr.complete(it) }
        assertEquals(app.getString(R.string.sim_storage_full), runBlocking { withTimeout(10_000) { importErr.await() } })

        // Wear loadWearContacts includes SIM contacts cleanly without duplicating.
        val wearContacts = loadWearContacts(ctx)
        assertEquals(listOf("Alice"), wearContacts.map { it.name })
    }

    @Test
    fun uiSimFieldsPreserveNonBlankOverEmptyPlaceholderAndAccountDropdownShowsSimLabel() {
        val updates = mutableListOf<ContactViewModel.ContactDraft>()
        val draftWithBlankFirstPhone =
            ContactViewModel.ContactDraft(
                accountName = "1",
                accountType = SIM_ACCOUNT_TYPE,
                phoneNumbers =
                    listOf(
                        PhoneNumber(0, "", CDKPhone.TYPE_MOBILE),
                        PhoneNumber(0, "+14155550188", CDKPhone.TYPE_WORK),
                    ),
                emails =
                    listOf(
                        Email(0, "", CDKEmail.TYPE_HOME),
                        Email(0, "kept@x.com", CDKEmail.TYPE_WORK),
                    ),
            )

        composeRule.setContent {
            DynamicTheme {
                androidx.compose.foundation.layout.Column {
                    EditContactDetailGroups(
                        draft = draftWithBlankFirstPhone,
                        mobileIndex = 0,
                        homeEmailIndex = 0,
                        onUpdate = { updates += it },
                        isSimAccount = true,
                    )
                    AccountSelectorDropdown(
                        accounts = listOf(ContactAccount("1", SIM_ACCOUNT_TYPE)),
                        selectedAccount = ContactAccount("1", SIM_ACCOUNT_TYPE),
                        simLabels = mapOf("$SIM_ACCOUNT_TYPE|1" to "SIM 1 — T-Mobile"),
                        onSelect = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        // Blank placeholder at index 0 was dropped in favour of the non-blank work number and email!
        assertTrue(
            updates.any {
                it.phoneNumbers.singleOrNull()?.number == "+14155550188" &&
                    it.emails.singleOrNull()?.address == "kept@x.com"
            },
            "switching to SIM must keep non-blank phone/email over empty placeholder: $updates",
        )
        // Import dropdown displays human-readable SIM label, never raw "1".
        composeRule.onNodeWithText("SIM 1 — T-Mobile").assertIsDisplayed()
    }

    @Test
    fun uiContactListPickMatchesFormattedPhoneNumberAndShowsSimLabel() {
        val simContact =
            SimContactsDataSource.simContactToContact(
                SimContact(id = 1, name = "Sim User", number = "+14155550100", subscriptionId = 1, recordNumber = 1),
            )
        composeRule.setContent {
            DynamicTheme {
                ContactListPick(
                    mimeType = null,
                    contacts = listOf(simContact),
                    isLoading = false,
                    accountLabels = mapOf("$SIM_ACCOUNT_TYPE|1" to "SIM 1"),
                    onClick = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("SIM 1").assertIsDisplayed()
        composeRule.onNodeWithText("Search").performTextInput("(415) 555-0100")
        composeRule.waitForIdle()
        assertTrue(
            composeRule.onAllNodesWithText("Sim", substring = true).fetchSemanticsNodes().isNotEmpty(),
            "picker search must match SIM contact by formatted phone number",
        )
    }

    @Test
    fun uiContactDetailsScreenForSimSkipsSpuriousCommPrefSaveOnCallTap() {
        val simContact =
            SimContactsDataSource.simContactToContact(
                SimContact(id = 1, name = "Sim User", number = "+14155550100", subscriptionId = 1, recordNumber = 1),
            )
        var saveContactCalls = 0
        val spyActions =
            object : ContactsActions {
                override fun saveContact(contact: Contact) {
                    saveContactCalls++
                }
            }
        composeRule.setContent {
            DynamicTheme {
                ContactDetailsScreen(
                    state = ContactDetailsUiState(contact = simContact),
                    actions = spyActions,
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Call").performClick()
        composeRule.waitForIdle()
        assertEquals(0, saveContactCalls, "tapping Call on a SIM contact must not trigger spurious CommPref save")
    }

    @Test
    fun revokedPhoneStatePermissionCausesZeroCrashes() {
        shadowOf(app).denyPermissions(Manifest.permission.READ_PHONE_STATE)
        val subMgr = app.getSystemService(SubscriptionManager::class.java)
        shadowOf(subMgr).setActiveSubscriptionInfoList(null)
        assertEquals(emptyList(), SimPhonebookStore.getActiveSubscriptionIds(ctx))
        assertEquals(emptyList(), SimPhonebookStore.querySimProfiles(ctx))
        assertIs<SimWriteResult.Failed>(SimPhonebookStore.insertRecord(ctx, "", "", null, null))
        assertEquals(
            SimWriteFailureReason.UNKNOWN,
            (SimPhonebookStore.insertRecord(ctx, "", "", null, null) as SimWriteResult.Failed).reason,
        )
    }
}
