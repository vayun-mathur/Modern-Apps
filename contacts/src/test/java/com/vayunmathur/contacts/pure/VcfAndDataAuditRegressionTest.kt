package com.vayunmathur.contacts.pure

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.contacts.data.Address
import com.vayunmathur.contacts.data.CDKEmail
import com.vayunmathur.contacts.data.CDKEvent
import com.vayunmathur.contacts.data.CDKPhone
import com.vayunmathur.contacts.data.CDKPhoto
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactDetails
import com.vayunmathur.contacts.data.ContactSourceLoader
import com.vayunmathur.contacts.data.Name
import com.vayunmathur.contacts.data.Note
import com.vayunmathur.contacts.data.PhoneNumber
import com.vayunmathur.contacts.data.Photo
import com.vayunmathur.contacts.data.SIM_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.SaveOutcome
import com.vayunmathur.contacts.data.SimContact
import com.vayunmathur.contacts.data.SimContactsDataSource
import com.vayunmathur.contacts.data.VcfUtils
import com.vayunmathur.contacts.data.getDetails
import com.vayunmathur.contacts.ui.sanitizeVcfFilename
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver

/** Regression tests for vCard, provider, SIM, and ContactSourceLoader audit fixes. */
@OptIn(ExperimentalEncodingApi::class)
@RunWith(RobolectricTestRunner::class)
class VcfAndDataAuditRegressionTest {

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    private fun parse(vcf: String): List<Contact> =
        VcfUtils.parseContacts(ByteArrayInputStream(vcf.toByteArray(Charsets.UTF_8)))

    @Test
    fun vcfUnfoldingPreservesSpaceAfterFoldBreak() {
        // Place a real space right at the 75-char fold boundary ("NOTE:" + 70 chars + " tail").
        val original = "a".repeat(70) + " tail"
        val contact = Contact(
            id = 0L,
            accountType = null,
            accountName = null,
            isFavorite = false,
            details = ContactDetails.empty().copy(
                names = listOf(Name(0, "", "Ada", "", "", "")),
                notes = listOf(Note(0, original)),
            ),
        )
        val out = ByteArrayOutputStream()
        runBlocking { VcfUtils.exportContacts(listOf(contact), out) }
        val reparsed = parse(out.toString(Charsets.UTF_8.name())).single()
        assertEquals(original, reparsed.note.content)
    }

    @Test
    fun vcfQuotedPrintableSoftLineBreakUnfoldsAndDecodesUtf8() {
        val vcf = "BEGIN:VCARD\r\n" +
            "VERSION:2.1\r\n" +
            "FN;ENCODING=QUOTED-PRINTABLE;CHARSET=UTF-8:J=C3=\r\n" +
            "=BCrgen M=C3=BCller\r\n" +
            "END:VCARD\r\n"
        val parsed = parse(vcf).single()
        assertEquals("Jürgen Müller", parsed.name.value)
    }

    @Test
    fun vcfPhotoNormalizesUrlSafeBase64AndDataUriToStandardBase64() {
        // Bytes [0xFB, 0xEF, 0xFF] -> standard Base64 "++//", URL-safe "--__"
        val bytes = byteArrayOf(0xFB.toByte(), 0xEF.toByte(), 0xFF.toByte())
        val urlSafe = Base64.UrlSafe.encode(bytes)
        val std = Base64.encode(bytes)
        assertTrue(urlSafe != std)

        val vcf = "BEGIN:VCARD\r\n" +
            "VERSION:4.0\r\n" +
            "FN:UrlSafe\r\n" +
            "PHOTO;ENCODING=b:$urlSafe\r\n" +
            "END:VCARD\r\n" +
            "BEGIN:VCARD\r\n" +
            "VERSION:4.0\r\n" +
            "FN:DataUri\r\n" +
            "PHOTO:data:image/png;base64,$std\r\n" +
            "END:VCARD\r\n"
        val contacts = parse(vcf)
        assertEquals(2, contacts.size)
        assertEquals(std, contacts[0].photo?.photo)
        assertTrue(bytes.contentEquals(Base64.decode(contacts[0].photo!!.photo)))
        assertEquals(std, contacts[1].photo?.photo)
    }

    @Test
    fun vcfTypeDetectionIgnoresNonTypeParamsAndQuotedDelimiters() {
        val vcf = "BEGIN:VCARD\r\n" +
            "VERSION:3.0\r\n" +
            "FN:Param Check\r\n" +
            "TEL;CHARSET=X-MAC-ROMAN;X-META=\"a:b;c\";TYPE=WORK:+15550101\r\n" +
            "END:VCARD\r\n"
        val phone = parse(vcf).single().details.phoneNumbers.single()
        assertEquals(CDKPhone.TYPE_WORK, phone.type)
        assertEquals("", phone.label)
        assertEquals("+15550101", phone.number)
    }

    @Test
    fun vcfAddressPreservesPoBoxAndExtendedAndParsesAnniversary() {
        val vcf = "BEGIN:VCARD\r\n" +
            "VERSION:4.0\r\n" +
            "FN:Full Addr\r\n" +
            "ADR;TYPE=HOME:PO Box 12;Apt 4B;123 Main St;Metropolis;NY;10001;USA\r\n" +
            "ANNIVERSARY:2018-06-15\r\n" +
            "END:VCARD\r\n"
        val contact = parse(vcf).single()
        assertEquals(
            "PO Box 12, Apt 4B, 123 Main St, Metropolis, NY, 10001, USA",
            contact.details.addresses.single().formattedAddress,
        )
        val anniv = contact.details.dates.single()
        assertEquals(CDKEvent.TYPE_ANNIVERSARY, anniv.type)
        assertEquals("2018-06-15", anniv.startDate.toString())
    }

    @Test
    fun vcfExportEscapesCrLfSanitizesCustomLabelAndPreservesEmojiAcrossFold() {
        // Place a surrogate-pair emoji right across the 75-char fold boundary.
        val noteWithCrAndEmoji = "a".repeat(69) + "\uD83D\uDE00" + "line1\r\nline2\rline3"
        val contact = Contact(
            id = 0L,
            accountType = null,
            accountName = null,
            isFavorite = false,
            details = ContactDetails.empty().copy(
                names = listOf(Name(0, "", "Emoji", "", "Test", "")),
                phoneNumbers = listOf(PhoneNumber(0, "+1555", CDKPhone.TYPE_CUSTOM, "My\r\n\"Label=1\"")),
                notes = listOf(Note(0, noteWithCrAndEmoji)),
            ),
        )
        val out = ByteArrayOutputStream()
        runBlocking { VcfUtils.exportContacts(listOf(contact), out) }
        val exported = out.toString(Charsets.UTF_8.name())
        // No unescaped stray \r inside property values (every \r must be followed by \n).
        for (i in exported.indices) {
            if (exported[i] == '\r') {
                assertTrue(i + 1 < exported.length && exported[i + 1] == '\n')
            }
        }
        val reparsed = parse(exported).single()
        assertEquals("a".repeat(69) + "\uD83D\uDE00" + "line1\nline2\nline3", reparsed.note.content)
        assertEquals("MyLabel1", reparsed.details.phoneNumbers.single().label)
    }

    @Test
    fun sanitizeVcfFilenameNeutralizesSlashesTraversalAndBlankNames() {
        assertEquals("John _ Jane.vcf", sanitizeVcfFilename("John / Jane.vcf"))
        assertEquals("contact.vcf", sanitizeVcfFilename(".vcf"))
        assertEquals("contact.vcf", sanitizeVcfFilename("   "))
        assertFalse(sanitizeVcfFilename("../../etc/passwd.vcf").contains("/"))
        assertFalse(sanitizeVcfFilename("../../etc/passwd.vcf").contains(".."))
    }

    @Test
    fun processDetailsDoesNotDuplicateSingleWordDisplayNameAndKeepsMiddleWords() {
        ShadowContentResolver.registerProviderInternal(
            ContactsContract.AUTHORITY,
            SingleWordDisplayNameProvider(),
        )
        val contacts = Contact.getAllContacts(ctx)
        val madonna = contacts.first { it.id == 1L }
        assertEquals("Madonna", madonna.name.firstName)
        assertEquals("", madonna.name.lastName)
        assertEquals("Madonna", madonna.name.value)

        val triple = contacts.first { it.id == 2L }
        assertEquals("John", triple.name.firstName)
        assertEquals("Robert Smith", triple.name.lastName)
        assertEquals("John Robert Smith", triple.name.value)
    }

    @Test
    fun saveWithOutcomeReturnsFailedOnMalformedPhotoBase64InsteadOfThrowing() {
        val badContact = Contact(
            id = 0L,
            accountType = null,
            accountName = null,
            isFavorite = false,
            details = ContactDetails.empty().copy(
                names = listOf(Name(0, "", "Ada", "", "", "")),
                photos = listOf(Photo(0, "!!!not-base64!!!")),
            ),
        )
        assertEquals(
            SaveOutcome.FAILED,
            badContact.saveWithOutcome(ctx, badContact.details, ContactDetails.empty()),
        )
    }

    @Test
    fun getDetailsContinuesScanningAfterBrokenFallbackPhotoRow() {
        ShadowContentResolver.registerProviderInternal(
            ContactsContract.AUTHORITY,
            PhotoBeforeEmailProvider(),
        )
        val details = getDetails(ctx, 7L)
        assertEquals(listOf("after@photo.example"), details.emails.map { it.address })
    }

    @Test
    fun findBackingSimContactNeverReturnsUnrelatedRowOnSameSim() {
        ShadowContentResolver.registerProviderInternal("icc", SameSimIccProvider())
        val stale = Contact(
            id = -123456L,
            accountType = SIM_ACCOUNT_TYPE,
            accountName = "5",
            isFavorite = false,
            details = ContactDetails.empty().copy(
                names = listOf(Name(0, "", "Deleted", "", "Person", "")),
                phoneNumbers = listOf(PhoneNumber(0, "+19990001111", CDKPhone.TYPE_MOBILE)),
            ),
        )
        assertNull(SimContactsDataSource.findBackingSimContact(ctx, stale))
    }

    @Test
    fun contactSourceLoaderPublishesSlowDeviceEvenWhenSimIsWedgedAndDropsSupersededLoad() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            val deviceContact = Contact(1L, null, null, false, ContactDetails.empty())
            val freshContact = Contact(2L, null, null, false, ContactDetails.empty())
            val published = mutableListOf<List<Contact>>()
            val releaseWedgedSim = CompletableDeferred<List<Contact>>()

            // Both time out; device lands late while SIM stays wedged forever.
            loader.loadContacts(
                deviceLoader = { delay(180); listOf(deviceContact) },
                simLoader = { releaseWedgedSim.await() },
                timeoutMillis = 60,
                publish = { published.add(it) },
            )
            withTimeout(5_000) {
                while (published.lastOrNull() != listOf(deviceContact)) delay(20)
            }

            // Now verify an overlapping superseded load cannot overwrite a newer load's result.
            val staleGate = CompletableDeferred<Unit>()
            val job1 = launch {
                loader.loadContacts(
                    deviceLoader = { staleGate.await(); listOf(deviceContact) },
                    simLoader = { emptyList() },
                    timeoutMillis = 2_000,
                    publish = { published.add(it) },
                )
            }
            delay(40)
            loader.loadContacts(
                deviceLoader = { listOf(freshContact) },
                simLoader = { emptyList() },
                timeoutMillis = 2_000,
                publish = { published.add(it) },
            )
            staleGate.complete(Unit)
            job1.join()
            assertEquals(listOf(freshContact), published.last())
            releaseWedgedSim.complete(emptyList())
        } finally {
            loader.close()
        }
        Unit
    }

    private class SingleWordDisplayNameProvider : ContentProvider() {
        override fun onCreate(): Boolean = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            if (uri.toString().contains("raw_contacts")) {
                val cols = projection ?: arrayOf(
                    ContactsContract.RawContacts._ID,
                    ContactsContract.RawContacts.DISPLAY_NAME_PRIMARY,
                    ContactsContract.RawContacts.STARRED,
                    ContactsContract.RawContacts.ACCOUNT_NAME,
                    ContactsContract.RawContacts.ACCOUNT_TYPE,
                    ContactsContract.RawContacts.CUSTOM_RINGTONE,
                )
                return MatrixCursor(cols).apply {
                    addRow(arrayOf<Any?>(1L, "Madonna", 0, null, null, null))
                    addRow(arrayOf<Any?>(2L, "John Robert Smith", 0, null, null, null))
                }
            }
            val cols = projection ?: arrayOf(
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
            return MatrixCursor(cols)
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class PhotoBeforeEmailProvider : ContentProvider() {
        override fun onCreate(): Boolean = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val cols = projection ?: arrayOf(
                ContactsContract.Data.RAW_CONTACT_ID, ContactsContract.Data._ID,
                ContactsContract.Data.MIMETYPE, ContactsContract.Data.CONTACT_ID,
                ContactsContract.Data.DATA1, ContactsContract.Data.DATA2, ContactsContract.Data.DATA3,
                ContactsContract.Data.DATA4, ContactsContract.Data.DATA5, ContactsContract.Data.DATA6,
                ContactsContract.Data.DATA7, ContactsContract.Data.DATA8, ContactsContract.Data.DATA9,
                ContactsContract.Data.DATA10, ContactsContract.Data.DATA15,
            )
            return MatrixCursor(cols).apply {
                if (uri.toString().contains("data")) {
                    // Row 1: photo with null DATA15 blob -> triggers fallback photo stream which throws.
                    addRow(arrayOf<Any?>(7L, 1L, CDKPhoto.CONTENT_ITEM_TYPE, 7L, null, null, null, null, null, null, null, null, null, null, null))
                    // Row 2: email AFTER the broken photo row; must still be read.
                    addRow(arrayOf<Any?>(7L, 2L, CDKEmail.CONTENT_ITEM_TYPE, 7L, "after@photo.example", CDKEmail.TYPE_HOME, null, null, null, null, null, null, null, null, null))
                }
            }
        }

        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
            throw FileNotFoundException("broken photo stream")
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class SameSimIccProvider : ContentProvider() {
        override fun onCreate(): Boolean = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            return MatrixCursor(arrayOf("name", "number", "emails", "_id")).apply {
                addRow(arrayOf<Any?>("Innocent Bystander", "+14155550199", null, 1L))
            }
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
