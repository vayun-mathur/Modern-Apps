@file:OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.vayunmathur.contacts.util

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.contacts.data.CDKEmail
import com.vayunmathur.contacts.data.CDKGroupMembership
import com.vayunmathur.contacts.data.CDKNote
import com.vayunmathur.contacts.data.CDKOrg
import com.vayunmathur.contacts.data.CDKPhone
import com.vayunmathur.contacts.data.CDKPhoto
import com.vayunmathur.contacts.data.CDKSName
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.DefaultAccountSnapshot
import com.vayunmathur.contacts.data.DefaultAccountSource
import com.vayunmathur.contacts.data.ProviderAccount
import com.vayunmathur.contacts.data.WHATSAPP_ACCOUNT_TYPE
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.initEditDraftAsync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowContentResolver
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies two-phase startup loading:
 * - Phase 1 queries only RawContacts + StructuredName + PHOTO_THUMBNAIL_URI (no photo BLOBs
 *   or Base64 encoding) and flips [ContactViewModel.hasLoadedContacts] before Phase 2 finishes.
 * - Lazy thumbnail URI decoding works directly from the content stream without Base64.
 * - Single-contact edit/detail lookups hydrate full details on demand during Phase 1.
 * - Phase 2 fills in full details and photos cleanly and flips [ContactViewModel.hasHydratedContacts].
 * - Subsequent refreshes stay single-phase full loads without regressing hydrated contacts.
 */
@RunWith(RobolectricTestRunner::class)
class TwoPhaseStartupLoadTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private class FakeDefaultAccountSource : DefaultAccountSource {
        override fun defaultAccountForNewContacts(): DefaultAccountSnapshot? = null

        override fun customLocalAccount(): ProviderAccount? = null

        override fun providerSimAccounts(): List<ProviderAccount> = emptyList()
    }

    /**
     * Provider that lets Phase-1 fast queries and single-contact queries pass immediately
     * while holding whole-book Phase-2 full detail/photo queries on [allowPhase2].
     */
    class GatedContactsProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val cols = projection?.let { arrayOf(*it) } ?: DEFAULT_DATA_COLUMNS
            val cursor = MatrixCursor(cols)
            when {
                uri.toString().contains("raw_contacts") -> fillRawContacts(cursor, cols, selectionArgs)
                uri.toString().contains("data") -> fillData(cursor, cols, selectionArgs)
            }
            return cursor
        }

        private fun fillRawContacts(
            cursor: MatrixCursor,
            cols: Array<String>,
            selectionArgs: Array<out String>?,
        ) {
            val wanted = selectionArgs?.firstOrNull()?.toLongOrNull()
            for (row in RAW_ROWS) {
                if (wanted != null && wanted != row[ContactsContract.RawContacts._ID]) continue
                cursor.addRow(cols.map { row[it] })
            }
        }

        private fun fillData(
            cursor: MatrixCursor,
            cols: Array<String>,
            selectionArgs: Array<out String>?,
        ) {
            val singleContactId = selectionArgs?.firstOrNull()?.toLongOrNull()
            val requestsPhotoBlob = ContactsContract.Data.DATA15 in cols
            val isFastNameQuery =
                selectionArgs?.firstOrNull() == CDKSName.CONTENT_ITEM_TYPE && !requestsPhotoBlob
            if (singleContactId == null && requestsPhotoBlob) {
                fullDataQueries.incrementAndGet()
                phase2Started.countDown()
                allowPhase2.await(10, TimeUnit.SECONDS)
            } else if (isFastNameQuery) {
                fastDataQueries.incrementAndGet()
            }
            for (row in DATA_ROWS) {
                if (singleContactId != null && singleContactId != row[ContactsContract.Data.RAW_CONTACT_ID]) {
                    continue
                }
                cursor.addRow(cols.map { row[it] })
            }
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? = null

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        companion object {
            const val THUMB_URI = "content://com.android.contacts/contacts/7/photo"
            private const val PNG_1X1_BASE64 =
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII="
            val PNG_1X1_BYTES: ByteArray = Base64.decode(PNG_1X1_BASE64)

            @Volatile var phase2Started = CountDownLatch(1)

            @Volatile var allowPhase2 = CountDownLatch(1)

            val fastDataQueries = AtomicInteger(0)
            val fullDataQueries = AtomicInteger(0)
            val thumbnailOpens = AtomicInteger(0)

            fun reset(blockPhase2: Boolean) {
                phase2Started = CountDownLatch(1)
                allowPhase2 = CountDownLatch(if (blockPhase2) 1 else 0)
                fastDataQueries.set(0)
                fullDataQueries.set(0)
                thumbnailOpens.set(0)
            }

            private val DEFAULT_DATA_COLUMNS =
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
                    ContactsContract.Data.PHOTO_THUMBNAIL_URI,
                )

            private val RAW_ROWS =
                listOf(
                    mapOf<String, Any?>(
                        ContactsContract.RawContacts._ID to 7L,
                        ContactsContract.RawContacts.DISPLAY_NAME_PRIMARY to "Aisha Rahman",
                        ContactsContract.RawContacts.STARRED to 1,
                        ContactsContract.RawContacts.ACCOUNT_NAME to "a@gmail.com",
                        ContactsContract.RawContacts.ACCOUNT_TYPE to "com.google",
                        ContactsContract.RawContacts.CUSTOM_RINGTONE to null,
                    ),
                    mapOf<String, Any?>(
                        ContactsContract.RawContacts._ID to 8L,
                        ContactsContract.RawContacts.DISPLAY_NAME_PRIMARY to "Bob Lee",
                        ContactsContract.RawContacts.STARRED to 0,
                        ContactsContract.RawContacts.ACCOUNT_NAME to null,
                        ContactsContract.RawContacts.ACCOUNT_TYPE to null,
                        ContactsContract.RawContacts.CUSTOM_RINGTONE to null,
                    ),
                    // Messenger-only contact must stay hidden in both Phase 1 and Phase 2.
                    mapOf<String, Any?>(
                        ContactsContract.RawContacts._ID to 9L,
                        ContactsContract.RawContacts.DISPLAY_NAME_PRIMARY to "WhatsApp Only",
                        ContactsContract.RawContacts.STARRED to 0,
                        ContactsContract.RawContacts.ACCOUNT_NAME to "wa",
                        ContactsContract.RawContacts.ACCOUNT_TYPE to WHATSAPP_ACCOUNT_TYPE,
                        ContactsContract.RawContacts.CUSTOM_RINGTONE to null,
                    ),
                )

            private fun dataRow(
                rawId: Long,
                dataId: Long,
                mime: String,
                d1: Any? = null,
                d2: Any? = null,
                d3: Any? = null,
                d15: Any? = null,
                thumbUri: String? = null,
            ): Map<String, Any?> =
                mapOf(
                    ContactsContract.Data.RAW_CONTACT_ID to rawId,
                    ContactsContract.Data._ID to dataId,
                    ContactsContract.Data.MIMETYPE to mime,
                    ContactsContract.Data.CONTACT_ID to rawId,
                    ContactsContract.Data.DATA1 to d1,
                    ContactsContract.Data.DATA2 to d2,
                    ContactsContract.Data.DATA3 to d3,
                    ContactsContract.Data.DATA4 to null,
                    ContactsContract.Data.DATA5 to null,
                    ContactsContract.Data.DATA6 to null,
                    ContactsContract.Data.DATA7 to null,
                    ContactsContract.Data.DATA8 to null,
                    ContactsContract.Data.DATA9 to null,
                    ContactsContract.Data.DATA10 to null,
                    ContactsContract.Data.DATA15 to d15,
                    ContactsContract.Data.PHOTO_THUMBNAIL_URI to thumbUri,
                )

            private val DATA_ROWS =
                listOf(
                    dataRow(7L, 100L, CDKSName.CONTENT_ITEM_TYPE, d2 = "Aisha", d3 = "Rahman", thumbUri = THUMB_URI),
                    dataRow(7L, 101L, CDKPhone.CONTENT_ITEM_TYPE, d1 = "+14155550102", d2 = CDKPhone.TYPE_MOBILE),
                    dataRow(7L, 102L, CDKEmail.CONTENT_ITEM_TYPE, d1 = "aisha@x.com", d2 = CDKEmail.TYPE_HOME),
                    dataRow(7L, 103L, CDKOrg.CONTENT_ITEM_TYPE, d1 = "Acme"),
                    dataRow(7L, 104L, CDKNote.CONTENT_ITEM_TYPE, d1 = "Prefers email"),
                    dataRow(7L, 105L, CDKGroupMembership.CONTENT_ITEM_TYPE, d1 = 11L),
                    dataRow(7L, 106L, CDKPhoto.CONTENT_ITEM_TYPE, d15 = PNG_1X1_BYTES),
                )
        }
    }

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        GatedContactsProvider.reset(blockPhase2 = true)
        ShadowContentResolver.registerProviderInternal(
            ContactsContract.AUTHORITY,
            GatedContactsProvider(),
        )
        Shadows.shadowOf(app.contentResolver).registerInputStream(
            GatedContactsProvider.THUMB_URI.toUri(),
            object : ByteArrayInputStream(GatedContactsProvider.PNG_1X1_BYTES) {
                override fun read(): Int {
                    if (pos == 0) GatedContactsProvider.thumbnailOpens.incrementAndGet()
                    return super.read()
                }

                override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ): Int {
                    if (pos == 0) GatedContactsProvider.thumbnailOpens.incrementAndGet()
                    return super.read(b, off, len)
                }
            },
        )
    }

    @AfterTest
    fun tearDown() {
        GatedContactsProvider.allowPhase2.countDown()
        Dispatchers.resetMain()
    }

    @Test
    fun getAllContactsFastSkipsPhotoBlobsAndHeavyDetails() {
        val fast = Contact.getAllContactsFast(app)
        assertEquals(1, GatedContactsProvider.fastDataQueries.get())
        assertEquals(0, GatedContactsProvider.fullDataQueries.get())
        assertEquals(setOf(7L, 8L), fast.map { it.id }.toSet())

        val aisha = fast.first { it.id == 7L }
        assertFalse(aisha.hasFullDetails)
        assertEquals("Aisha", aisha.name.firstName)
        assertEquals("Rahman", aisha.name.lastName)
        assertTrue(aisha.isFavorite)
        assertEquals(GatedContactsProvider.THUMB_URI, aisha.photoThumbnailUri)
        assertTrue(aisha.details.photos.isEmpty(), "Phase 1 must not Base64-encode photo BLOBs")
        assertTrue(aisha.details.phoneNumbers.isEmpty())
        assertTrue(aisha.details.emails.isEmpty())

        val bob = fast.first { it.id == 8L }
        assertFalse(bob.hasFullDetails)
        assertEquals("Bob", bob.name.firstName)
        assertEquals("Lee", bob.name.lastName)
    }

    @Test
    fun twoPhaseStartupFlipsHasLoadedBeforeHydrationAndHydratesOnDemand() =
        runBlocking {
            val vm = ContactViewModel(app, FakeDefaultAccountSource(), contactSourceTimeoutMillis = 5_000L)

            // Phase 1 must publish the list and flip hasLoadedContacts while Phase 2 is still blocked.
            withTimeout(10_000) {
                while (!vm.hasLoadedContacts.value) delay(15)
            }
            assertTrue(GatedContactsProvider.phase2Started.await(5, TimeUnit.SECONDS))
            assertTrue(vm.hasLoadedContacts.value)
            assertFalse(vm.hasHydratedContacts.value, "Phase 2 is still gated so hydration cannot be done")

            val phase1Contacts = vm.allContactsState.value
            assertEquals(setOf(7L, 8L), phase1Contacts.map { it.id }.toSet())
            val aishaPhase1 = phase1Contacts.first { it.id == 7L }
            assertFalse(aishaPhase1.hasFullDetails)
            assertEquals("Aisha", aishaPhase1.name.firstName)
            assertEquals("Rahman", aishaPhase1.name.lastName)
            assertEquals(GatedContactsProvider.THUMB_URI, aishaPhase1.photoThumbnailUri)
            assertTrue(aishaPhase1.details.photos.isEmpty())

            // Lazy thumbnail URI decoding streams directly into BitmapFactory and caches the result.
            assertNotNull(vm.decodePhoto(GatedContactsProvider.THUMB_URI))
            assertNotNull(vm.decodePhoto(GatedContactsProvider.THUMB_URI))
            assertEquals(1, GatedContactsProvider.thumbnailOpens.get(), "second decode must hit the URI LRU cache")

            // Opening the editor while Phase 2 is still in flight hydrates full details on demand.
            vm.initEditDraftAsync(7L)
            val draft = assertNotNull(vm.editDraft.value)
            assertEquals(listOf("+14155550102"), draft.phoneNumbers.map { it.number })
            assertEquals(listOf("aisha@x.com"), draft.emails.map { it.address })
            assertEquals("Acme", draft.company)
            assertEquals("Prefers email", draft.noteContent)
            assertNotNull(draft.photo)

            // Release Phase 2 and verify full details + photos populate cleanly.
            GatedContactsProvider.allowPhase2.countDown()
            withTimeout(10_000) {
                while (!vm.hasHydratedContacts.value) delay(15)
            }
            val hydratedAisha = vm.allContactsState.value.first { it.id == 7L }
            assertTrue(hydratedAisha.hasFullDetails)
            assertEquals(listOf("+14155550102"), hydratedAisha.details.phoneNumbers.map { it.number })
            assertEquals(listOf("aisha@x.com"), hydratedAisha.details.emails.map { it.address })
            assertEquals("Acme", hydratedAisha.org.company)
            assertEquals(listOf(11L), hydratedAisha.details.groups.map { it.groupId })
            assertEquals(1, hydratedAisha.details.photos.size)
        }

    @Test
    fun subsequentRefreshStaysFullWithoutRegressingToFastStubs() =
        runBlocking {
            GatedContactsProvider.reset(blockPhase2 = false)
            val vm = ContactViewModel(app, FakeDefaultAccountSource(), contactSourceTimeoutMillis = 5_000L)
            withTimeout(10_000) {
                while (!vm.hasHydratedContacts.value) delay(15)
            }
            val fastCountAfterStartup = GatedContactsProvider.fastDataQueries.get()
            assertTrue(fastCountAfterStartup >= 1)

            val refreshJob = launch(Dispatchers.IO) { vm.syncFromSystem() }
            withTimeout(10_000) { refreshJob.join() }

            assertEquals(
                fastCountAfterStartup,
                GatedContactsProvider.fastDataQueries.get(),
                "subsequent refreshes must not re-run the Phase-1 stub query",
            )
            val aisha = vm.allContactsState.value.first { it.id == 7L }
            assertTrue(aisha.hasFullDetails)
            assertEquals(listOf("+14155550102"), aisha.details.phoneNumbers.map { it.number })
        }
}
