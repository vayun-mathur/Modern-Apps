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
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.contacts.Route
import com.vayunmathur.contacts.domain.ProviderSimAccount
import com.vayunmathur.contacts.platform.ContactAccount
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.importVcfContacts
import com.vayunmathur.contacts.platform.initEditDraft
import com.vayunmathur.contacts.platform.setLastSelectedAccount
import com.vayunmathur.contacts.ui.ImportVcfScreen
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.NavBackStack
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
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Regression suite proving that `:contacts` cannot silently fill up SIM card (`EF_ADN`)
 * storage via:
 * 1. Default new-contact account selection sticking to a SIM or provider SIM account
 * 2. vCard import auto-selecting a SIM/eSIM card on fresh devices or under Android 16 cloud default
 * 3. Non-USIM / truncating / hidden-ANR insert-on-miss `IccProvider` updates creating duplicates
 * 4. Failed slot-addressed `SimPhonebookContract` updates falling through to insert-on-miss `IccProvider`
 * 5. Bulk VCF-to-SIM imports continuing to hammer a full SIM after `STORAGE_FULL`
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SimStorageExhaustionRegressionTest {
    @get:Rule
    val composeRule = createComposeRule()

    data class StrictRow(
        val slot: Int,
        val name: String,
        val number: String,
        val emails: List<String> = emptyList(),
        val anrs: List<String> = emptyList(),
    )

    /**
     * Simulates an Android 16 `IccProvider` with configurable hardware quirks:
     * - [dropEmailsOnWrite]: non-USIM card silently ignores `newEmails`
     * - [maxNameChars]: modem silently truncates `newTag`
     * - [rejectLegacyDelete]: `delete(uri, where)` fails (e.g. hidden ANR / quote mismatch)
     * - Unmatched `update()` inserts a new row and returns 1 (Android 16 `SimPhonebookRecordCache`).
     */
    class QuirkyInsertOnMissIccProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val cursor = MatrixCursor(arrayOf("name", "number", "emails", "_id"))
            rows.forEach { row ->
                cursor.addRow(
                    arrayOf<Any?>(
                        row.name,
                        row.number,
                        row.emails.takeIf { it.isNotEmpty() }?.joinToString("") { "$it," },
                        row.slot.toLong(),
                    ),
                )
            }
            return cursor
        }

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri {
            insertCalls++
            val nextSlot = (rows.maxOfOrNull { it.slot } ?: 0) + 1
            rows +=
                StrictRow(
                    slot = nextSlot,
                    name = truncate(values?.getAsString("tag").orEmpty()),
                    number = values?.getAsString("number").orEmpty(),
                    emails = if (dropEmailsOnWrite) emptyList() else split(values?.getAsString("emails"), ','),
                )
            return "content://icc/adn/$nextSlot".toUri()
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            updateCalls++
            val idx = findMatchingIndex(values)
            val newName = truncate(values?.getAsString("newTag").orEmpty())
            val newNum = values?.getAsString("newNumber").orEmpty()
            val newEmails = if (dropEmailsOnWrite) emptyList() else split(values?.getAsString("newEmails"), ',')
            val newAnrs = split(values?.getAsString("newAnrs"), ':')
            if (idx < 0) {
                val nextSlot = (rows.maxOfOrNull { it.slot } ?: 0) + 1
                rows += StrictRow(nextSlot, newName, newNum, newEmails, newAnrs)
            } else {
                rows[idx] = StrictRow(rows[idx].slot, newName, newNum, newEmails, newAnrs)
            }
            mirrorToSimPhonebook?.invoke(rows.toList())
            return 1
        }

        private fun findMatchingIndex(values: ContentValues?): Int {
            if (forceUpdateMiss) return -1
            val oldTag = values?.getAsString("tag").orEmpty()
            val oldNum = values?.getAsString("number").orEmpty()
            val oldEmails = split(values?.getAsString("emails"), ',')
            val oldAnrs = split(values?.getAsString("anrs"), ':')
            return rows.indexOfFirst {
                it.name == oldTag && it.number == oldNum && it.emails == oldEmails && it.anrs == oldAnrs
            }
        }

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            if (rejectLegacyDelete) return 0
            var name: String? = null
            var number: String? = null
            var emails: List<String>? = null
            selection.orEmpty().split(" AND ").forEach { param ->
                val pair = param.split("=", limit = 2)
                if (pair.size != 2) return@forEach
                val value = pair[1].trim().removeSurrounding("'")
                when (pair[0].trim()) {
                    "tag", "name" -> name = value
                    "number" -> number = value
                    "emails" -> emails = split(value, ',')
                }
            }
            val idx =
                rows.indexOfFirst { row ->
                    (name == null || row.name == name) &&
                        (number == null || row.number == number) &&
                        (emails == null || row.emails == emails)
                }
            if (idx < 0) return 0
            rows.removeAt(idx)
            mirrorToSimPhonebook?.invoke(rows.toList())
            return 1
        }

        override fun getType(uri: Uri): String? = null

        private fun truncate(name: String): String =
            maxNameChars?.let { max -> if (name.length > max) name.take(max) else name } ?: name

        companion object {
            val rows = mutableListOf<StrictRow>()
            var dropEmailsOnWrite = false
            var forceUpdateMiss = false
            var rejectLegacyDelete = false
            var maxNameChars: Int? = null
            var insertCalls = 0
            var updateCalls = 0
            var mirrorToSimPhonebook: ((List<StrictRow>) -> Unit)? = null

            fun split(
                raw: String?,
                sep: Char,
            ): List<String> =
                raw
                    ?.split(sep)
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()

            fun reset(seed: List<StrictRow>) {
                rows.clear()
                rows += seed
                dropEmailsOnWrite = false
                forceUpdateMiss = false
                rejectLegacyDelete = false
                maxNameChars = null
                insertCalls = 0
                updateCalls = 0
                mirrorToSimPhonebook = null
            }
        }
    }

    /** `SimPhonebookContract` provider that can simulate failing slot updates and track inserts. */
    class FailingUpdateSimPhonebookProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            if (uri == SimPhonebookContract.ElementaryFiles.CONTENT_URI) {
                val c =
                    MatrixCursor(
                        arrayOf(
                            SimPhonebookContract.ElementaryFiles.SUBSCRIPTION_ID,
                            SimPhonebookContract.ElementaryFiles.SLOT_INDEX,
                            SimPhonebookContract.ElementaryFiles.EF_TYPE,
                            SimPhonebookContract.ElementaryFiles.MAX_RECORDS,
                            SimPhonebookContract.ElementaryFiles.RECORD_COUNT,
                            SimPhonebookContract.ElementaryFiles.NAME_MAX_LENGTH,
                            SimPhonebookContract.ElementaryFiles.PHONE_NUMBER_MAX_LENGTH,
                        ),
                    )
                c.addRow(
                    arrayOf<Any?>(
                        1,
                        0,
                        SimPhonebookContract.ElementaryFiles.EF_ADN,
                        maxRecords,
                        slots.size,
                        20,
                        40,
                    ),
                )
                return c
            }
            val c =
                MatrixCursor(
                    arrayOf(
                        SimPhonebookContract.SimRecords.RECORD_NUMBER,
                        SimPhonebookContract.SimRecords.NAME,
                        SimPhonebookContract.SimRecords.PHONE_NUMBER,
                    ),
                )
            slots.forEach { s -> c.addRow(arrayOf<Any?>(s.recordNumber, s.name, s.phoneNumber)) }
            return c
        }

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? {
            insertCalls++
            if (slots.size >= maxRecords) throw IllegalStateException("EF_ADN is full")
            val next = (slots.maxOfOrNull { it.recordNumber } ?: 0) + 1
            slots +=
                SimPhonebookContractTest.AdnSlot(
                    next,
                    values?.getAsString(SimPhonebookContract.SimRecords.NAME).orEmpty(),
                    values?.getAsString(SimPhonebookContract.SimRecords.PHONE_NUMBER).orEmpty(),
                )
            return SimPhonebookContract.SimRecords.getItemUri(1, SimPhonebookContract.ElementaryFiles.EF_ADN, next)
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = if (failUpdates) 0 else 1

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            val slot = uri.lastPathSegment?.toIntOrNull() ?: return 0
            val removed = slots.removeAll { it.recordNumber == slot }
            if (removed) {
                QuirkyInsertOnMissIccProvider.rows.removeAll { it.slot == slot }
            }
            return if (removed) 1 else 0
        }

        override fun getType(uri: Uri): String? = null

        companion object {
            val slots = mutableListOf<SimPhonebookContractTest.AdnSlot>()
            var maxRecords = 250
            var failUpdates = false
            var insertCalls = 0

            fun reset(
                seed: List<SimPhonebookContractTest.AdnSlot>,
                max: Int = 250,
            ) {
                slots.clear()
                slots += seed
                maxRecords = max
                failUpdates = false
                insertCalls = 0
            }
        }
    }

    private class FakeAccountSource(
        private val snapshot: DefaultAccountSnapshot? = null,
        private val providerSims: List<ProviderSimAccount> = emptyList(),
    ) : DefaultAccountSource {
        override fun defaultAccountForNewContacts() = snapshot

        override fun customLocalAccount(): ProviderAccount? = null

        override fun providerSimAccounts() = providerSims.map { ProviderAccount(it.name, it.type) }

        override fun providerSimAccountDetails() = providerSims
    }

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE)
        val sim1 =
            ShadowSubscriptionManager.SubscriptionInfoBuilder
                .newBuilder()
                .setId(1)
                .setSimSlotIndex(0)
                .setDisplayName("SIM 1")
                .setCarrierName("Carrier")
                .setIsEmbedded(false)
                .buildSubscriptionInfo()
        val subMgr = app.getSystemService(SubscriptionManager::class.java)
        shadowOf(subMgr).setActiveSubscriptionInfoList(listOf(sim1))
        ShadowContentResolver.registerProviderInternal(
            ContactsContract.AUTHORITY,
            SimEdgeCasesRegressionTest.MirroredSimContactsProvider(),
        )
        SimEdgeCasesRegressionTest.MirroredSimContactsProvider.reset()
        ShadowContentResolver.registerProviderInternal(
            SimPhonebookContract.AUTHORITY,
            FailingUpdateSimPhonebookProvider(),
        )
        FailingUpdateSimPhonebookProvider.reset(emptyList())
        ShadowContentResolver.registerProviderInternal("icc", QuirkyInsertOnMissIccProvider())
        QuirkyInsertOnMissIccProvider.reset(emptyList())
        runBlocking {
            val ds = DataStoreUtils.getInstance(app)
            ds.setString("last_account_name", "")
            ds.setString("last_account_type", "")
        }
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun setLastSelectedAccountIgnoresSimAndNewDraftNeverDefaultsToSim() {
        val providerSim = ProviderSimAccount("SIM1", "com.android.sim", simSlotIndex = 0, efType = 1)
        val cloud = ProviderAccount("vayun@gmail.com", "com.google")
        val vm = ContactViewModel(app, FakeAccountSource(providerSims = listOf(providerSim)))
        runBlocking { vm.syncFromSystem() }

        // Selecting a SIM account must not persist it as the sticky default.
        vm.setLastSelectedAccount("1", SIM_ACCOUNT_TYPE)
        assertEquals(
            "",
            vm.lastSelectedAccountState.value
                ?.type
                .orEmpty(),
        )
        vm.setLastSelectedAccount("SIM1", "com.android.sim")
        assertEquals(
            "",
            vm.lastSelectedAccountState.value
                ?.type
                .orEmpty(),
        )

        // Even if an older install already persisted a SIM account in DataStore,
        // a new contact draft must fall back to On-Device (not SIM).
        runBlocking {
            val ds = DataStoreUtils.getInstance(app)
            ds.setString("last_account_name", "1")
            ds.setString("last_account_type", SIM_ACCOUNT_TYPE)
        }
        vm.lastSelectedAccountState.value = ContactAccount("1", SIM_ACCOUNT_TYPE)
        vm.initEditDraft(null)
        val draft = assertNotNull(vm.editDraft.value)
        assertEquals("", draft.accountType)
        assertEquals("", draft.accountName)

        // Under Android 16 cloud default, a persisted SIM account must fall back to the cloud account.
        val cloudVm =
            ContactViewModel(
                app,
                FakeAccountSource(
                    snapshot = DefaultAccountSnapshot(DefaultAccountKind.CLOUD, cloud),
                    providerSims = listOf(providerSim),
                ),
            )
        runBlocking { cloudVm.syncFromSystem() }
        cloudVm.lastSelectedAccountState.value = ContactAccount("1", SIM_ACCOUNT_TYPE)
        cloudVm.initEditDraft(null)
        val cloudDraft = assertNotNull(cloudVm.editDraft.value)
        assertEquals(cloud.type, cloudDraft.accountType)
        assertEquals(cloud.name, cloudDraft.accountName)
    }

    @Test
    fun importVcfScreenNeverAutoSelectsSimOnFreshDeviceOrUnderCloudDefault() {
        val vcf =
            File(app.cacheDir, "sim-guard-import.vcf").apply {
                writeText(
                    """
                    BEGIN:VCARD
                    VERSION:3.0
                    FN:Vcf Person
                    N:Person;Vcf;;;
                    TEL;TYPE=CELL:+14155550177
                    END:VCARD
                    """.trimIndent(),
                )
            }

        // Fresh device: 0 provider contacts + active writable SIM 1.
        // Without the fix, accountsState only had [SIM 1] and ImportVcfScreen imported into SIM!
        val freshVm = ContactViewModel(app, FakeAccountSource())
        runBlocking { freshVm.syncFromSystem() }
        assertTrue(freshVm.accounts.value.all { it.type == SIM_ACCOUNT_TYPE })

        val freshBackStack = NavBackStack<Route>(arrayOf(Route.ContactsList, Route.ImportVcf(listOf("x"))))
        composeRule.setContent {
            DynamicTheme {
                ImportVcfScreen(freshVm, freshBackStack, uris = listOf(Uri.fromFile(vcf).toString()))
            }
        }
        composeRule.waitUntil(15_000) {
            composeRule.onAllNodesWithText("Vcf Person", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        val clickables = composeRule.onAllNodes(hasClickAction())
        clickables[clickables.fetchSemanticsNodes().lastIndex].performClick()
        composeRule.waitUntil(15_000) { freshBackStack.backStack.size == 1 }

        assertEquals(0, FailingUpdateSimPhonebookProvider.insertCalls, "vCard import must never auto-write to SIM")
        assertEquals(0, QuirkyInsertOnMissIccProvider.insertCalls, "vCard import must never auto-write to ICC ADN")
    }

    @Test
    fun importVcfScreenUnderCloudDefaultPicksCloudAccountInsteadOfSim() {
        val vcf =
            File(app.cacheDir, "sim-guard-cloud-import.vcf").apply {
                writeText(
                    """
                    BEGIN:VCARD
                    VERSION:3.0
                    FN:Cloud Vcf
                    N:Vcf;Cloud;;;
                    TEL;TYPE=CELL:+14155550188
                    END:VCARD
                    """.trimIndent(),
                )
            }
        val cloud = ProviderAccount("vayun@gmail.com", "com.google")
        val cloudVm =
            ContactViewModel(
                app,
                FakeAccountSource(snapshot = DefaultAccountSnapshot(DefaultAccountKind.CLOUD, cloud)),
            )
        runBlocking { cloudVm.syncFromSystem() }

        // "SIM 1 — Carrier" sorts alphabetically before "vayun@gmail.com" and On-Device is blocked:
        // ImportVcfScreen must still auto-select the cloud account, NEVER SIM 1!
        val backStack = NavBackStack<Route>(arrayOf(Route.ContactsList, Route.ImportVcf(listOf("x"))))
        composeRule.setContent {
            DynamicTheme {
                ImportVcfScreen(cloudVm, backStack, uris = listOf(Uri.fromFile(vcf).toString()))
            }
        }
        composeRule.waitUntil(15_000) {
            composeRule.onAllNodesWithText("vayun@gmail.com", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        val clickables = composeRule.onAllNodes(hasClickAction())
        clickables[clickables.fetchSemanticsNodes().lastIndex].performClick()
        composeRule.waitUntil(15_000) { backStack.backStack.size == 1 }

        assertEquals(0, FailingUpdateSimPhonebookProvider.insertCalls, "cloud-default import must never write to SIM")
        assertEquals(0, QuirkyInsertOnMissIccProvider.insertCalls, "cloud-default import must never write to ICC ADN")
    }

    @Test
    fun nonUsimEmailEditAndTruncatedNameInsertOnMissNeverDuplicateSimRows() {
        // Use legacy ICC backend without SimPhonebookContract to exercise non-USIM and truncation paths.
        val subMgr = app.getSystemService(SubscriptionManager::class.java)
        shadowOf(subMgr).setActiveSubscriptionInfoList(emptyList())

        QuirkyInsertOnMissIccProvider.reset(listOf(StrictRow(slot = 1, name = "Alice", number = "+14155550101")))
        QuirkyInsertOnMissIccProvider.dropEmailsOnWrite = true
        QuirkyInsertOnMissIccProvider.forceUpdateMiss = true

        // Repeatedly adding an email to a contact on a non-USIM card must NEVER grow SIM row count.
        repeat(5) {
            val existing = SimPhonebookStore.listRecords(ctx).single()
            val res =
                SimPhonebookStore.updateRecord(
                    ctx,
                    SimUpdateRequest(existing, "Alice", "+14155550101", email = "alice@example.com"),
                )
            val ok = assertIs<SimWriteResult.Success>(res)
            assertTrue(ok.emailDropped, "dropped email on non-USIM card should be reported")
            assertEquals(1, QuirkyInsertOnMissIccProvider.rows.size, "repeated email edits must never duplicate rows")
        }

        // Changing name + adding email on non-USIM card also cleans up old row and keeps 1 row.
        val beforeRename = SimPhonebookStore.listRecords(ctx).single()
        val renameRes =
            SimPhonebookStore.updateRecord(
                ctx,
                SimUpdateRequest(beforeRename, "Alice Khan", "+14155550102", email = "khan@example.com"),
            )
        val renameOk = assertIs<SimWriteResult.Success>(renameRes)
        assertTrue(renameOk.emailDropped)
        assertEquals(1, QuirkyInsertOnMissIccProvider.rows.size)
        assertEquals("Alice Khan", QuirkyInsertOnMissIccProvider.rows.single().name)

        // SIM name truncation during insert-on-miss still cleans up the old row (row count stays 1).
        QuirkyInsertOnMissIccProvider.maxNameChars = 10
        val beforeTrunc = SimPhonebookStore.listRecords(ctx).single()
        val truncRes =
            SimPhonebookStore.updateRecord(
                ctx,
                SimUpdateRequest(beforeTrunc, "Very Long Contact Name", "+14155550103", email = null),
            )
        assertIs<SimWriteResult.Success>(truncRes)
        assertEquals(1, QuirkyInsertOnMissIccProvider.rows.size)
        assertEquals("Very Long ", QuirkyInsertOnMissIccProvider.rows.single().name)
    }

    @Test
    fun failedSlotAddressedUpdateNeverFallsThroughToInsertOnMissIccProvider() {
        val initial = SimPhonebookContractTest.AdnSlot(1, "Alice", "+14155550101")
        FailingUpdateSimPhonebookProvider.reset(listOf(initial))
        FailingUpdateSimPhonebookProvider.failUpdates = true
        QuirkyInsertOnMissIccProvider.reset(listOf(StrictRow(1, "Alice", "+14155550101")))
        QuirkyInsertOnMissIccProvider.forceUpdateMiss = true

        val existing = SimPhonebookStore.listRecords(ctx).single()
        val res =
            SimPhonebookStore.updateRecord(
                ctx,
                SimUpdateRequest(existing, "Alice New", "+14155550199", email = null, subscriptionId = 1),
            )
        assertIs<SimWriteResult.Failed>(res)
        assertEquals(
            0,
            QuirkyInsertOnMissIccProvider.updateCalls,
            "failed slot-addressed update must never fall through to insert-on-miss IccProvider",
        )
        assertEquals(1, QuirkyInsertOnMissIccProvider.rows.size)
        assertEquals(1, FailingUpdateSimPhonebookProvider.slots.size)
    }

    @Test
    fun slotAddressedEmailEditInsertOnMissCleansUpExactOldSlotWhenLegacyDeleteFails() {
        val initial = SimPhonebookContractTest.AdnSlot(1, "O'Brien", "+14155550101")
        FailingUpdateSimPhonebookProvider.reset(listOf(initial))
        QuirkyInsertOnMissIccProvider.reset(
            listOf(StrictRow(1, "O'Brien", "+14155550101", anrs = listOf("+999"))),
        )
        QuirkyInsertOnMissIccProvider.forceUpdateMiss = true
        QuirkyInsertOnMissIccProvider.rejectLegacyDelete = true
        QuirkyInsertOnMissIccProvider.mirrorToSimPhonebook = { updated ->
            FailingUpdateSimPhonebookProvider.slots.clear()
            FailingUpdateSimPhonebookProvider.slots +=
                updated.map { SimPhonebookContractTest.AdnSlot(it.slot, it.name, it.number) }
        }

        val existing = SimPhonebookStore.listRecords(ctx).single()
        assertEquals(1, existing.recordNumber)
        val res =
            SimPhonebookStore.updateRecord(
                ctx,
                SimUpdateRequest(existing, "O'Brien", "+14155550101", email = "obrien@x.com", subscriptionId = 1),
            )
        assertIs<SimWriteResult.Success>(res)
        assertEquals(1, FailingUpdateSimPhonebookProvider.slots.size)
        assertEquals(1, QuirkyInsertOnMissIccProvider.rows.size)
        assertEquals(listOf("obrien@x.com"), QuirkyInsertOnMissIccProvider.rows.single().emails)
    }

    @Test
    fun importVcfToSimStopsEarlyOnceSimReportsStorageFull() {
        FailingUpdateSimPhonebookProvider.reset(
            seed = listOf(SimPhonebookContractTest.AdnSlot(1, "Existing", "+14155550100")),
            max = 2,
        )
        val vm = ContactViewModel(app, FakeAccountSource())
        runBlocking { vm.syncFromSystem() }

        val contacts =
            (1..10).map { i ->
                Contact(
                    id = 0L,
                    accountType = null,
                    accountName = null,
                    isFavorite = false,
                    details =
                        ContactDetails.empty().copy(
                            names = listOf(Name(0, "", "Bulk$i", "", "", "")),
                            phoneNumbers = listOf(PhoneNumber(0, "+1415555020$i", CDKPhone.TYPE_MOBILE)),
                        ),
                )
            }
        val done = CompletableDeferred<String?>()
        vm.importVcfContacts(contacts, "1", SIM_ACCOUNT_TYPE) { done.complete(it) }
        runBlocking { withTimeout(10_000) { done.await() } }

        // Only 1 slot was free (capacity 2, 1 used); after Bulk1 fills slot 2 and Bulk2 hits STORAGE_FULL,
        // import stops immediately without issuing 8 more writes against the full SIM.
        assertEquals(2, FailingUpdateSimPhonebookProvider.slots.size)
        assertEquals(1, FailingUpdateSimPhonebookProvider.insertCalls)
    }
}
