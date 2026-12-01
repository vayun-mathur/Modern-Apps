package com.vayunmathur.contacts.pure

import android.provider.ContactsContract
import com.vayunmathur.contacts.data.Address
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactDetails
import com.vayunmathur.contacts.data.Name
import com.vayunmathur.contacts.data.VcfUtils
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/**
 * Regression tests for the bugcheck-contacts fixes, exercising the real
 * VcfUtils exporter/parser pair (not mirrored copies).
 */
class BugcheckVcardRegressionTest {

    private fun contactWithAddress(type: Int, label: String = ""): Contact {
        val details = ContactDetails.empty().copy(
            names = listOf(Name(0, "", "Ada", "", "Lovelace", "")),
            addresses = listOf(Address(0, "1 Work Way", type, label)),
        )
        return Contact(0L, null, null, false, details)
    }

    private fun exportAndReparse(contact: Contact): Contact {
        val out = ByteArrayOutputStream()
        runBlocking { VcfUtils.exportContacts(listOf(contact), out) }
        return VcfUtils.parseContacts(
            ByteArrayInputStream(out.toByteArray())
        ).single()
    }

    @Test
    fun workAddressSurvivesExportImportRoundTrip() {
        val parsed = exportAndReparse(
            contactWithAddress(ContactsContract.CommonDataKinds.StructuredPostal.TYPE_WORK)
        )
        assertEquals(
            ContactsContract.CommonDataKinds.StructuredPostal.TYPE_WORK,
            parsed.details.addresses.single().type,
        )
    }

    @Test
    fun uriPhotoIsDroppedInsteadOfStoredVerbatim() {
        val vcf = """
            BEGIN:VCARD
            VERSION:4.0
            FN:Uri Photo
            PHOTO:https://example.com/avatar.jpg
            TEL:+15550101
            END:VCARD
            BEGIN:VCARD
            VERSION:3.0
            FN:Good Photo
            PHOTO;ENCODING=b:iVBORw0KGgo=
            TEL:+15550102
            END:VCARD
        """.trimIndent()
        val parsed = VcfUtils.parseContacts(
            ByteArrayInputStream(vcf.toByteArray(Charsets.UTF_8))
        )
        assertEquals(2, parsed.size)
        assertEquals("+15550101", parsed[0].details.phoneNumbers.single().number)
        assertEquals(0, parsed[0].details.photos.size)
        // A real Base64 photo still imports.
        assertEquals("iVBORw0KGgo=", parsed[1].details.photos.single().photo)
    }

    @Test
    fun compactNoYearBirthdayParses() {
        val vcf = """
            BEGIN:VCARD
            VERSION:3.0
            FN:Compact Date
            BDAY:--0102
            END:VCARD
        """.trimIndent()
        val parsed = VcfUtils.parseContacts(
            ByteArrayInputStream(vcf.toByteArray(Charsets.UTF_8))
        ).single()
        val birthday = parsed.details.dates.single()
        assertEquals("1604-01-02", birthday.startDate.toString())
    }

    @Test
    fun groupNamesExportAndResolveOnImport() {
        val details = ContactDetails.empty().copy(
            names = listOf(Name(0, "", "Ada", "", "Lovelace", "")),
            groups = listOf(
                com.vayunmathur.contacts.data.GroupMembership(0, 42L)
            ),
        )
        val contact = Contact(0L, null, null, false, details)
        val out = ByteArrayOutputStream()
        runBlocking {
            VcfUtils.exportContacts(listOf(contact), out, mapOf(42L to "Family"))
        }
        val text = out.toString(Charsets.UTF_8.name())
        assertEquals(true, text.contains("CATEGORIES:Family"), "export must carry names: $text")
        assertEquals(false, text.contains("CATEGORIES:42"), "export must not carry raw ids: $text")

        val parsed = VcfUtils.parseContacts(
            ByteArrayInputStream(out.toByteArray())
        ) { names ->
            names.map { com.vayunmathur.contacts.data.GroupMembership(0, 7L) }
        }.single()
        assertEquals(7L, parsed.details.groups.single().groupId)
    }

    @Test
    fun escapedBackslashBeforeNIsNotDecodedAsNewline() {
        // Foreign card: "C:\\new" is an escaped backslash followed by 'n',
        // i.e. the literal path C:\new — not "C:\" + newline + "ew".
        val vcf = """
            BEGIN:VCARD
            VERSION:3.0
            FN:Path Note
            NOTE:C:\\new folder
            END:VCARD
        """.trimIndent()
        val parsed = VcfUtils.parseContacts(
            ByteArrayInputStream(vcf.toByteArray(Charsets.UTF_8))
        ).single()
        assertEquals("C:\\new folder", parsed.details.notes.single().content)
    }

    @Test
    fun literalBackslashNSurvivesExportImportRoundTrip() {
        val details = ContactDetails.empty().copy(
            names = listOf(Name(0, "", "Ada", "", "Lovelace", "")),
            notes = listOf(com.vayunmathur.contacts.data.Note(0, "C:\\new folder")),
        )
        val parsed = exportAndReparse(Contact(0L, null, null, false, details))
        assertEquals("C:\\new folder", parsed.details.notes.single().content)
    }

    @Test
    fun homeAddressStillRoundTripsAsHome() {
        val parsed = exportAndReparse(
            contactWithAddress(ContactsContract.CommonDataKinds.StructuredPostal.TYPE_HOME)
        )
        assertEquals(
            ContactsContract.CommonDataKinds.StructuredPostal.TYPE_HOME,
            parsed.details.addresses.single().type,
        )
    }
}
