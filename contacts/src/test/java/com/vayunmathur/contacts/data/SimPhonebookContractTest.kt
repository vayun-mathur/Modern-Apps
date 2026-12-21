package com.vayunmathur.contacts.data

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.SimPhonebookContract
import android.telephony.SubscriptionManager
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.contacts.domain.SimRecord
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowSubscriptionManager
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Verifies the modern Android 12+ [SimPhonebookContract] backend:
 * - `ElementaryFiles` probing separating writable physical SIMs/eSIMs from ADN-less eSIMs
 * - Own phone number reading for physical SIMs and eSIMs (#971)
 * - Slot-addressed read, insert (capturing `RECORD_NUMBER`), in-place slot update (stable ID
 *   #888, zero duplication #936, siblings intact #968/#1000, favourite preserved #970), and
 *   slot-addressed delete
 * - USIM email enrichment bridge with `content://icc/adn` (#935)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SimPhonebookContractTest {
    data class AdnSlot(
        val recordNumber: Int,
        val name: String,
        val phoneNumber: String,
    )

    data class EfSpec(
        val subId: Int,
        val slotIndex: Int,
        val maxRecords: Int,
        val nameMaxLength: Int = 16,
        val phoneMaxLength: Int = 40,
    )

    class FakeSimPhonebookProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            if (uri == SimPhonebookContract.ElementaryFiles.CONTENT_URI) {
                val cursor =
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
                for (ef in elementaryFiles) {
                    val count = recordsBySub[ef.subId]?.size ?: 0
                    cursor.addRow(
                        arrayOf<Any?>(
                            ef.subId,
                            ef.slotIndex,
                            SimPhonebookContract.ElementaryFiles.EF_ADN,
                            ef.maxRecords,
                            count,
                            ef.nameMaxLength,
                            ef.phoneMaxLength,
                        ),
                    )
                }
                return cursor
            }
            val subId = extractSubId(uri)
            val cursor =
                MatrixCursor(
                    arrayOf(
                        SimPhonebookContract.SimRecords.RECORD_NUMBER,
                        SimPhonebookContract.SimRecords.NAME,
                        SimPhonebookContract.SimRecords.PHONE_NUMBER,
                    ),
                )
            recordsBySub[subId].orEmpty().forEach { slot ->
                cursor.addRow(arrayOf<Any?>(slot.recordNumber, slot.name, slot.phoneNumber))
            }
            return cursor
        }

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri {
            val subId = extractSubId(uri)
            val list = recordsBySub.getOrPut(subId) { mutableListOf() }
            val nextSlot = (list.maxOfOrNull { it.recordNumber } ?: 0) + 1
            list +=
                AdnSlot(
                    recordNumber = nextSlot,
                    name = values?.getAsString(SimPhonebookContract.SimRecords.NAME).orEmpty(),
                    phoneNumber = values?.getAsString(SimPhonebookContract.SimRecords.PHONE_NUMBER).orEmpty(),
                )
            return SimPhonebookContract.SimRecords.getItemUri(
                subId,
                SimPhonebookContract.ElementaryFiles.EF_ADN,
                nextSlot,
            )
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            val subId = extractSubId(uri)
            val slot = uri.lastPathSegment?.toIntOrNull() ?: return 0
            val list = recordsBySub[subId] ?: return 0
            val idx = list.indexOfFirst { it.recordNumber == slot }
            if (idx < 0) return 0
            list[idx] =
                AdnSlot(
                    recordNumber = slot,
                    name = values?.getAsString(SimPhonebookContract.SimRecords.NAME).orEmpty(),
                    phoneNumber = values?.getAsString(SimPhonebookContract.SimRecords.PHONE_NUMBER).orEmpty(),
                )
            return 1
        }

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            val subId = extractSubId(uri)
            val slot = uri.lastPathSegment?.toIntOrNull() ?: return 0
            val list = recordsBySub[subId] ?: return 0
            return if (list.removeAll { it.recordNumber == slot }) 1 else 0
        }

        override fun getType(uri: Uri): String? = null

        private fun extractSubId(uri: Uri): Int {
            val segments = uri.pathSegments
            val idx = segments.indexOf("subid")
            return if (idx >= 0 && idx + 1 < segments.size) {
                segments[idx + 1].toIntOrNull() ?: 1
            } else {
                1
            }
        }

        companion object {
            val elementaryFiles = mutableListOf<EfSpec>()
            val recordsBySub = mutableMapOf<Int, MutableList<AdnSlot>>()

            fun reset(
                efs: List<EfSpec>,
                records: Map<Int, List<AdnSlot>>,
            ) {
                elementaryFiles.clear()
                elementaryFiles += efs
                recordsBySub.clear()
                records.forEach { (k, v) -> recordsBySub[k] = v.toMutableList() }
            }
        }
    }

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @BeforeTest
    fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE)
        ShadowContentResolver.registerProviderInternal(
            SimPhonebookContract.AUTHORITY,
            FakeSimPhonebookProvider(),
        )
        val physicalSub =
            ShadowSubscriptionManager.SubscriptionInfoBuilder
                .newBuilder()
                .setId(1)
                .setSimSlotIndex(0)
                .setDisplayName("SIM 1")
                .setCarrierName("T-Mobile")
                .setNumber("+14155550100")
                .setIsEmbedded(false)
                .buildSubscriptionInfo()
        val esimSub =
            ShadowSubscriptionManager.SubscriptionInfoBuilder
                .newBuilder()
                .setId(2)
                .setSimSlotIndex(1)
                .setDisplayName("Travel")
                .setCarrierName("Airalo")
                .setNumber("+442079460958")
                .setIsEmbedded(true)
                .buildSubscriptionInfo()
        val subMgr = app.getSystemService(SubscriptionManager::class.java)
        shadowOf(subMgr).setActiveSubscriptionInfoList(listOf(physicalSub, esimSub))
        shadowOf(subMgr).setPhoneNumber(1, "+14155550100")
        shadowOf(subMgr).setPhoneNumber(2, "+442079460958")

        FakeSimPhonebookProvider.reset(
            efs = listOf(EfSpec(subId = 1, slotIndex = 0, maxRecords = 250)),
            records =
                mapOf(
                    1 to
                        listOf(
                            AdnSlot(1, "Dup Person", "+14155550111"),
                            AdnSlot(2, "Dup Person", "+14155550111"),
                        ),
                ),
        )
    }

    @Test
    fun querySimProfilesReadsPhysicalAndEsimOwnNumbersAndAdnCapabilities() {
        val profiles = SimPhonebookStore.querySimProfiles(ctx)
        assertEquals(2, profiles.size)

        val sim1 = profiles.first { it.subscriptionId == 1 }
        assertFalse(sim1.isEmbedded)
        assertEquals("+14155550100", sim1.phoneNumber)
        assertTrue(sim1.supportsWritablePhonebook)
        assertEquals(250, sim1.adnCapabilities?.maxRecords)
        assertEquals("SIM 1 — T-Mobile", SimContactsDataSource.formatProfileDisplayLabel(ctx, sim1))

        val esim = profiles.first { it.subscriptionId == 2 }
        assertTrue(esim.isEmbedded)
        assertEquals("+442079460958", esim.phoneNumber)
        assertFalse(esim.supportsWritablePhonebook, "eSIM without EF_ADN must not advertise writable storage")
        assertEquals("eSIM — Airalo", SimContactsDataSource.formatProfileDisplayLabel(ctx, esim))
    }

    @Test
    fun slotAddressedCrudPreservesStableIdFavouriteAndSiblingDuplicates() {
        val initial = SimContactsDataSource.simContactsAsContacts(ctx)
        assertEquals(2, initial.size)
        assertEquals(listOf(1L, 2L), initial.map { it.simIndex })
        assertNotEquals(initial[0].id, initial[1].id)

        val records = SimPhonebookStore.listRecords(ctx)
        val slot1 = records.first { it.recordNumber == 1 }
        val prefs = ContactsPrefs(ctx)
        prefs.setFavoriteSimRecord(slot1, true)

        val updateResult =
            SimPhonebookStore.updateRecord(
                ctx,
                SimUpdateRequest(slot1, "Aisha Khan", "+14155550199", email = null, subscriptionId = 1),
            )
        assertIs<SimWriteResult.Success>(updateResult)
        assertEquals(1, updateResult.record.recordNumber)

        val afterEdit = SimContactsDataSource.simContactsAsContacts(ctx)
        assertEquals(2, afterEdit.size)
        val editedContact = afterEdit.first { it.simIndex == 1L }
        val untouchedSibling = afterEdit.first { it.simIndex == 2L }
        assertEquals(initial[0].id, editedContact.id, "slot edit must keep contact ID stable (#888)")
        assertTrue(editedContact.isFavorite, "favourite flag must survive slot edit (#970)")
        assertEquals("Aisha Khan", editedContact.name.value)
        assertEquals("Dup Person", untouchedSibling.name.value)
        assertFalse(untouchedSibling.isFavorite)

        val insertResult = SimPhonebookStore.insertRecord(ctx, "Charlie", "+14155550177", null, 1)
        assertIs<SimWriteResult.Success>(insertResult)
        assertEquals(3, insertResult.record.recordNumber)

        val slot2 = SimPhonebookStore.listRecords(ctx).first { it.recordNumber == 2 }
        assertTrue(SimPhonebookStore.deleteRecord(ctx, slot2))
        assertEquals(
            listOf(1, 3),
            SimPhonebookStore.listRecords(ctx).map { it.recordNumber },
        )
    }

    @Test
    fun usimEmailBridgeEnrichesSimPhonebookReadsWithNormalizedEmails() {
        val modern =
            listOf(
                SimRecord(rawId = 1, name = "Aisha", number = "+111", subscriptionId = 1, recordNumber = 1),
            )
        val legacy =
            listOf(
                SimRecord(
                    rawId = 1,
                    name = "Aisha",
                    number = "+111",
                    emails = "aisha@x.com",
                    anrs = "+999",
                    subscriptionId = 1,
                ),
            )
        val enriched = LegacyIccAdnBackend.enrichWithExtras(modern, legacy)
        assertEquals("aisha@x.com", enriched.single().emails)
        assertEquals("+999", enriched.single().anrs)
        assertEquals(1, enriched.single().recordNumber)
    }
}
