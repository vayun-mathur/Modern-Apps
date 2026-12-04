package com.vayunmathur.contacts.data

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import androidx.test.core.app.ApplicationProvider
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver

/**
 * Issue #935 for provider-backed SIM contacts (Android 16 SIM accounts
 * registered with the contacts provider). Those contacts are ordinary
 * RawContacts to this app, so neither the list/editor read path nor the
 * provider write path went through the ADN normalisation: the email row
 * the provider created from the card is the ICC delimited string verbatim
 * (`"sim@x.com,"`), which showed in this app's editor and in every other
 * app, and an edit saved it back unchanged.
 */
@RunWith(RobolectricTestRunner::class)
class SimProviderEmailCommaTest {

    class CapturingContactsProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?,
        ): Cursor {
            val cols = projection ?: defaultColumns(uri)
            val cursor = MatrixCursor(cols)
            when {
                uri.toString().contains("raw_contacts") -> for (row in RAW_CONTACTS) {
                    cursor.addRow(cols.map { row[it] })
                }
                uri.toString().contains("data") -> for (row in DATA_ROWS) {
                    cursor.addRow(cols.map { row[it] })
                }
            }
            return cursor
        }

        private fun defaultColumns(uri: Uri): Array<String> = when {
            uri.toString().contains("raw_contacts") -> arrayOf(
                ContactsContract.RawContacts._ID,
                ContactsContract.RawContacts.DISPLAY_NAME_PRIMARY,
                ContactsContract.RawContacts.STARRED,
                ContactsContract.RawContacts.ACCOUNT_NAME,
                ContactsContract.RawContacts.ACCOUNT_TYPE,
                ContactsContract.RawContacts.CUSTOM_RINGTONE,
            )
            else -> DETAILS_COLUMNS
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            values?.let { recordedInserts += uri to ContentValues(it) }
            return android.content.ContentUris.withAppendedId(uri, nextId++)
        }

        override fun update(
            uri: Uri, values: ContentValues?, selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            values?.let { recordedUpdates += uri to ContentValues(it) }
            return 1
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 1
        override fun getType(uri: Uri): String? = null

        companion object {
            val recordedInserts = mutableListOf<Pair<Uri, ContentValues>>()
            val recordedUpdates = mutableListOf<Pair<Uri, ContentValues>>()
            private var nextId = 900L

            fun reset() {
                recordedInserts.clear()
                recordedUpdates.clear()
                nextId = 900L
            }

            val DETAILS_COLUMNS = arrayOf(
                ContactsContract.Data.RAW_CONTACT_ID, ContactsContract.Data._ID,
                ContactsContract.Data.MIMETYPE, ContactsContract.Data.CONTACT_ID,
                ContactsContract.Data.DATA1, ContactsContract.Data.DATA2,
                ContactsContract.Data.DATA3, ContactsContract.Data.DATA4,
                ContactsContract.Data.DATA5, ContactsContract.Data.DATA6,
                ContactsContract.Data.DATA7, ContactsContract.Data.DATA8,
                ContactsContract.Data.DATA9, ContactsContract.Data.DATA10,
                ContactsContract.Data.DATA15,
            )

            private fun rawRow(
                id: Long, name: String, accountName: String?, accountType: String?,
            ): Map<String, Any?> = mapOf(
                ContactsContract.RawContacts._ID to id,
                ContactsContract.RawContacts.DISPLAY_NAME_PRIMARY to name,
                ContactsContract.RawContacts.STARRED to 0,
                ContactsContract.RawContacts.ACCOUNT_NAME to accountName,
                ContactsContract.RawContacts.ACCOUNT_TYPE to accountType,
                ContactsContract.RawContacts.CUSTOM_RINGTONE to null,
                ContactsContract.RawContacts.CONTACT_ID to id,
            )

            private fun dataRow(
                rawId: Long, dataId: Long, mime: String,
                d1: Any? = null, d2: Any? = null, d3: Any? = null,
            ): Map<String, Any?> = mapOf(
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
                ContactsContract.Data.DATA15 to null,
            )

            val RAW_CONTACTS = listOf(
                rawRow(21L, "Sim Person", SIM_ACCOUNT_NAME, SIM_ACCOUNT_PROVIDER_TYPE),
                rawRow(22L, "Cloud Person", "a@gmail.com", "com.google"),
            )

            val DATA_ROWS = listOf(
                dataRow(21L, 300L, CDKSName.CONTENT_ITEM_TYPE, d2 = "Sim", d3 = "Person"),
                // The provider's verbatim copy of the ICC delimited field:
                // two addresses, each followed by the separator.
                dataRow(21L, 301L, CDKEmail.CONTENT_ITEM_TYPE, d1 = "sim@x.com, other@x.com,", d2 = CDKEmail.TYPE_HOME),
                dataRow(21L, 302L, CDKPhone.CONTENT_ITEM_TYPE, d1 = "+14155550102", d2 = CDKPhone.TYPE_MOBILE),
                dataRow(22L, 303L, CDKSName.CONTENT_ITEM_TYPE, d2 = "Cloud", d3 = "Person"),
                dataRow(22L, 304L, CDKEmail.CONTENT_ITEM_TYPE, d1 = "cloud@x.com,", d2 = CDKEmail.TYPE_HOME),
            )
        }
    }

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @BeforeTest
    fun register() {
        CapturingContactsProvider.reset()
        ShadowContentResolver.registerProviderInternal(
            ContactsContract.AUTHORITY, CapturingContactsProvider()
        )
    }

    @Test
    fun providerSimEmailRowReadsBackAsCleanSeparateAddresses() {
        val contacts = Contact.getContacts(
            ctx, null, listOf(ProviderAccount(SIM_ACCOUNT_NAME, SIM_ACCOUNT_PROVIDER_TYPE))
        )
        val sim = contacts.first { it.id == 21L }
        assertEquals(listOf("sim@x.com", "other@x.com"), sim.details.emails.map { it.address })
        // The first address keeps the stored row id so an edit updates it in
        // place; the split-off address is a new row.
        assertEquals(listOf(301L, 0L), sim.details.emails.map { it.id })
    }

    @Test
    fun nonSimProviderEmailIsReadExactlyAsStored() {
        val contacts = Contact.getContacts(
            ctx, null, listOf(ProviderAccount(SIM_ACCOUNT_NAME, SIM_ACCOUNT_PROVIDER_TYPE))
        )
        val cloud = contacts.first { it.id == 22L }
        assertEquals(listOf("cloud@x.com,"), cloud.details.emails.map { it.address })
    }

    @Test
    fun savingNewProviderSimContactStripsTheTrailingSeparator() {
        val details = ContactDetails.empty().copy(
            emails = listOf(Email(0, "new@x.com,", CDKEmail.TYPE_HOME)),
            names = listOf(Name(0, "", "New", "", "Person", "")),
        )
        val contact = Contact(
            id = 0, accountType = SIM_ACCOUNT_PROVIDER_TYPE, accountName = SIM_ACCOUNT_NAME,
            isFavorite = false, details = details,
        )
        val outcome = contact.saveWithOutcome(
            ctx, details, ContactDetails.empty(),
            listOf(ProviderAccount(SIM_ACCOUNT_NAME, SIM_ACCOUNT_PROVIDER_TYPE)),
        )
        assertEquals(SaveOutcome.SAVED, outcome)
        val emailWrites = CapturingContactsProvider.recordedInserts
            .filter { it.second.getAsString(ContactsContract.Data.MIMETYPE) == CDKEmail.CONTENT_ITEM_TYPE }
        assertEquals(listOf("new@x.com"), emailWrites.map { it.second.getAsString(CDKEmail.ADDRESS) })
    }

    @Test
    fun savingEditedProviderSimContactWritesACleanAddress() {
        val oldDetails = ContactDetails.empty().copy(
            emails = listOf(Email(301, "sim@x.com,", CDKEmail.TYPE_HOME)),
            names = listOf(Name(300, "", "Sim", "", "Person", "")),
        )
        val newDetails = oldDetails.copy(
            emails = listOf(Email(301, "edited@x.com,", CDKEmail.TYPE_HOME)),
        )
        val contact = Contact(
            id = 21, accountType = SIM_ACCOUNT_PROVIDER_TYPE, accountName = SIM_ACCOUNT_NAME,
            isFavorite = false, details = newDetails,
        )
        val outcome = contact.saveWithOutcome(
            ctx, newDetails, oldDetails,
            listOf(ProviderAccount(SIM_ACCOUNT_NAME, SIM_ACCOUNT_PROVIDER_TYPE)),
        )
        assertEquals(SaveOutcome.SAVED, outcome)
        val emailWrites = CapturingContactsProvider.recordedUpdates
            .filter { it.second.getAsString(CDKEmail.ADDRESS) != null }
        assertEquals(listOf("edited@x.com"), emailWrites.map { it.second.getAsString(CDKEmail.ADDRESS) })
    }

    @Test
    fun savingNonSimContactWritesTheAddressExactlyAsGiven() {
        val details = ContactDetails.empty().copy(
            emails = listOf(Email(0, "cloud@x.com,", CDKEmail.TYPE_HOME)),
            names = listOf(Name(0, "", "Cloud", "", "Person", "")),
        )
        val contact = Contact(
            id = 0, accountType = "com.google", accountName = "a@gmail.com",
            isFavorite = false, details = details,
        )
        val outcome = contact.saveWithOutcome(
            ctx, details, ContactDetails.empty(),
            listOf(ProviderAccount(SIM_ACCOUNT_NAME, SIM_ACCOUNT_PROVIDER_TYPE)),
        )
        assertEquals(SaveOutcome.SAVED, outcome)
        val emailWrites = CapturingContactsProvider.recordedInserts
            .filter { it.second.getAsString(ContactsContract.Data.MIMETYPE) == CDKEmail.CONTENT_ITEM_TYPE }
        assertEquals(listOf("cloud@x.com,"), emailWrites.map { it.second.getAsString(CDKEmail.ADDRESS) })
    }

    @Test
    fun delimitedNormalisationStripsSeparatorAndEfPadding() {
        assertEquals("a@x.com", normalizeSimDelimited("a@x.com,", ','))
        assertEquals("a@x.com,b@x.com", normalizeSimDelimited("a@x.com, b@x.com,", ','))
        assertEquals("a@x.com", normalizeSimDelimited("a@x.com,\u00FF", ','))
        assertEquals("a@x.com", normalizeSimDelimited("a@x.com\u0000,", ','))
        assertEquals("+999", normalizeSimDelimited("+999:\uFFFF", ':'))
        assertNull(normalizeSimDelimited(",,", ','))
        assertNull(normalizeSimDelimited(null, ','))
        assertEquals("a@x.com", normalizeSimEmail("a@x.com,b@x.com,"))
        assertNull(normalizeSimEmail(","))
    }

    @Test
    fun simAccountPredicateCoversVirtualAndProviderSimAccounts() {
        assertTrue(isSimAccount("5", SIM_ACCOUNT_TYPE, emptyList()))
        assertTrue(
            isSimAccount(
                SIM_ACCOUNT_NAME, SIM_ACCOUNT_PROVIDER_TYPE,
                listOf(ProviderAccount(SIM_ACCOUNT_NAME, SIM_ACCOUNT_PROVIDER_TYPE)),
            )
        )
        assertFalse(isSimAccount("a@gmail.com", "com.google", emptyList()))
        assertFalse(
            isSimAccount(
                SIM_ACCOUNT_NAME, "com.google",
                listOf(ProviderAccount(SIM_ACCOUNT_NAME, SIM_ACCOUNT_PROVIDER_TYPE)),
            )
        )
    }

    private companion object {
        const val SIM_ACCOUNT_NAME = "SIM1"
        const val SIM_ACCOUNT_PROVIDER_TYPE = "com.example.provider.sim"
    }
}
