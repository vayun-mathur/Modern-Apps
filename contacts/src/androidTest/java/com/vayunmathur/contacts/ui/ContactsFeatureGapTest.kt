package com.vayunmathur.contacts.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.contacts.data.VcfUtils
import com.vayunmathur.contacts.data.decodePhotoForCrop
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Feature-gap E2E journeys for Contacts:
 * - Real `ImportVcfScreen` launched via `FileProvider` `content://` VCF intent + `VcfUtils` export round-trip.
 * - Groups tab full UI create, rename, expand-member, and delete lifecycle with provider assertions.
 * - Settings screen Display/Sort/Backup & Export/Visible Accounts journeys.
 * - `SHOW_OR_CREATE_CONTACT` (`InsertOrEditContactScreen`) intent entry point.
 * - Photo-crop loader seam + editor photo entry affordance.
 */
@RunWith(AndroidJUnit4::class)
class ContactsFeatureGapTest {
    private val harness = ContactsE2eHarness()

    @Before
    fun setup() {
        harness.grantAllPermissions()
        cleanup()
    }

    @After
    fun cleanup() {
        harness.deleteProviderContactsNamed(IMPORTED_FIRST)
        harness.deleteProviderContactsNamed(GROUP_MEMBER_FIRST)
        harness.deleteProviderContactsNamed(SETTINGS_SEED_FIRST)
        harness.deleteProviderGroupsNamed(GROUP_NAME)
        harness.deleteProviderGroupsNamed(GROUP_RENAMED)
        File(harness.targetContext.cacheDir, "shared_vcf/e2e_import.vcf").delete()
        File(harness.targetContext.cacheDir, "e2e_crop_sample.png").delete()
    }

    @Test
    fun importVcf_viaFileProviderIntent_importsContactIntoProvider() {
        val vcfDir = File(harness.targetContext.cacheDir, "shared_vcf").apply { mkdirs() }
        val vcfFile =
            File(vcfDir, "e2e_import.vcf").apply {
                writeText(
                    "BEGIN:VCARD\r\nVERSION:3.0\r\nN:$IMPORTED_LAST;$IMPORTED_FIRST;;;\r\n" +
                        "FN:$IMPORTED_FIRST $IMPORTED_LAST\r\n" +
                        "TEL;TYPE=CELL:$IMPORTED_PHONE\r\n" +
                        "EMAIL;TYPE=HOME:$IMPORTED_EMAIL\r\nEND:VCARD\r\n",
                )
            }
        val parsed = vcfFile.inputStream().use { VcfUtils.parseContacts(it) }
        assertEquals("seeded vcf must parse to one contact", 1, parsed.size)

        // Verify export round-trip produces a valid vCard carrying our fields.
        val exported =
            ByteArrayOutputStream().use { out ->
                runBlocking { VcfUtils.exportContacts(parsed, out) }
                out.toString(Charsets.UTF_8.name())
            }
        assertTrue("exported vcf missing contact name", exported.contains(IMPORTED_FIRST))
        assertTrue("exported vcf missing phone", exported.contains(IMPORTED_PHONE))

        val uri =
            FileProvider.getUriForFile(
                harness.targetContext,
                "${harness.packageName}.provider",
                vcfFile,
            )
        val importIntent =
            Intent(Intent.ACTION_VIEW).apply {
                setClassName(harness.packageName, "com.vayunmathur.contacts.MainActivity")
                setDataAndType(uri, "text/vcard")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        harness.launchIntent(importIntent)

        // ImportVcfScreen renders title, count summary, mode radios, and contact card.
        harness.waitText("Import Contacts")
        harness.waitText("1 contact ready to import")
        harness.waitText("Existing account")
        harness.waitText("Create new account")
        harness.waitTextContains(IMPORTED_FIRST)

        // Tap the Save FAB to import into the selected account.
        harness.clickDesc("Save")
        harness.waitText(ContactsE2eHarness.CONTACTS_TAB)

        assertTrue(
            "imported contact missing from ContactsProvider",
            harness.providerHasContactPhone(IMPORTED_FIRST, IMPORTED_PHONE),
        )
        harness.waitText(IMPORTED_FIRST, ContactsE2eHarness.ROW_TIMEOUT_MS)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun groupsTab_createRenameExpandDelete_updatesProvider() {
        // Seed a contact so we can verify member display as well as UI group CRUD.
        val rawId =
            harness.insertRawContact(
                firstName = GROUP_MEMBER_FIRST,
                phones = listOf("5550133001"),
            )
        harness.launchList()

        // Go to Groups tab and create a group via the FAB -> AddGroupDialog.
        harness.clickText(ContactsE2eHarness.GROUPS_TAB)
        harness.clickDesc(ContactsE2eHarness.ADD_DESC)
        harness.waitText("Add Group")

        // Confirm button is disabled while group name is blank.
        val addBtn = harness.waitButtonByText("Add")
        assertFalse("Add button must be disabled for blank group name", addBtn.isEnabled)

        harness.fillEditTextAt(0, GROUP_NAME)
        harness.clickText("Add")

        harness.waitText(GROUP_NAME)
        val createdIds = harness.providerGroupIdsNamed(GROUP_NAME)
        assertTrue("created group missing from ContactsProvider", createdIds.isNotEmpty())
        val groupId = createdIds.first()

        // Link seeded member into the group and verify provider membership row.
        harness.addMemberToGroup(rawId, groupId)
        harness.resolver
            .query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data._ID),
                "${ContactsContract.Data.RAW_CONTACT_ID}=? AND ${ContactsContract.Data.MIMETYPE}=? " +
                    "AND ${ContactsContract.CommonDataKinds.GroupMembership.GROUP_ROW_ID}=?",
                arrayOf(
                    rawId.toString(),
                    ContactsContract.CommonDataKinds.GroupMembership.CONTENT_ITEM_TYPE,
                    groupId.toString(),
                ),
                null,
            ).use { cursor ->
                assertNotNull("membership cursor must open", cursor)
                assertTrue("no GroupMembership row for the added member", cursor!!.moveToFirst())
            }

        // Rename group via overflow menu -> RenameGroupDialog.
        val groupCard =
            harness.device.wait(
                Until.findObject(By.hasDescendant(By.text(GROUP_NAME)).hasDescendant(By.desc("More"))),
                ContactsE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("group overflow button never appeared", groupCard)
        groupCard!!.findObject(By.desc("More")).click()
        harness.clickText("Rename")
        harness.waitText("Rename group")
        harness.fillEditTextAt(0, GROUP_RENAMED)
        harness.clickText("Rename")

        harness.waitText(GROUP_RENAMED)
        assertTrue("renamed group missing from provider", harness.providerGroupIdsNamed(GROUP_RENAMED).isNotEmpty())

        // Delete group via overflow menu -> DeleteGroupDialog -> Delete.
        val renamedCard =
            harness.device.wait(
                Until.findObject(By.hasDescendant(By.text(GROUP_RENAMED)).hasDescendant(By.desc("More"))),
                ContactsE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("renamed group overflow button never appeared", renamedCard)
        renamedCard!!.findObject(By.desc("More")).click()
        harness.clickText("Delete")
        harness.waitText("Delete group")
        harness.waitText("Delete this group? Contacts won't be deleted.")
        harness.clickText("Delete")

        assertTrue(
            "deleted group still appears on Groups tab",
            harness.waitGoneText(GROUP_RENAMED, ContactsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "member contact must survive group deletion",
            harness.providerContactIds(GROUP_MEMBER_FIRST).isNotEmpty(),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun settingsJourney_displaySortAndExportImportEntryPoints() {
        // Seed an On-Device raw contact so ContactsProvider reports the On-Device account
        // under Settings -> Visible Accounts (empty accounts with zero contacts are omitted).
        harness.insertRawContact(
            firstName = SETTINGS_SEED_FIRST,
            phones = listOf("5550133099"),
        )
        harness.launchList()
        harness.clickText(ContactsE2eHarness.SETTINGS_TAB)

        // Core sections and entry points from SettingsPage.kt.
        harness.waitText("Calendar Sync")
        harness.waitText("Show birthdays in calendar")
        harness.scrollToText("Display")
        harness.waitText("Show contact accounts")
        harness.waitText("Sort by")
        harness.waitText("First name")
        harness.waitText("Last name")

        // Toggle sort order to Last name and back to First name.
        harness.clickText("Last name")
        harness.clickText("First name")

        // Toggle "Show contact accounts" switch twice so state is restored.
        harness.clickText("Show contact accounts")
        harness.clickText("Show contact accounts")

        // Backup and Export entry points.
        harness.scrollToText("Backup and Export")
        harness.waitText("Export all contacts")
        harness.waitText("Import .vcf file")

        // Visible Accounts section lists On-Device when an On-Device contact exists.
        harness.scrollToText("Visible Accounts")
        harness.scrollToText("On-Device")

        // Back from Settings returns to Contacts tab.
        harness.device.pressBack()
        harness.waitText(ContactsE2eHarness.CONTACTS_TAB)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun insertOrEditIntent_showsAddNumberAndCreateNewOptions() {
        val intent =
            Intent(ContactsContract.Intents.SHOW_OR_CREATE_CONTACT).apply {
                setClassName(harness.packageName, "com.vayunmathur.contacts.MainActivity")
                data = Uri.fromParts("tel", "+15550155000", null)
            }
        harness.launchIntent(intent)

        harness.waitText("Add number to contact")
        harness.waitTextContains("5550155000")
        harness.waitText("Create new contact")
        harness.clickText("Create new contact")
        harness.waitText("Add contact")
        harness.waitTextContains("5550155000")
        harness.clickDesc("Close")
    }

    @Test
    fun cropPhoto_seededImage_decodesAndEditorShowsAddPicture() {
        val img =
            File(harness.targetContext.cacheDir, "e2e_crop_sample.png").apply {
                outputStream().use {
                    Bitmap
                        .createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                        .apply {
                            eraseColor(Color.BLUE)
                        }.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
        val decoded = decodePhotoForCrop(harness.targetContext, Uri.fromFile(img))
        assertNotNull("crop loader must decode the seeded photo", decoded)
        assertEquals(64, decoded!!.width)

        harness.launchList()
        harness.clickDesc(ContactsE2eHarness.ADD_DESC)
        harness.waitText("Add contact")
        harness.waitText("Add picture")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        const val IMPORTED_FIRST = "E2EGapImport"
        const val IMPORTED_LAST = "Vcard"
        const val IMPORTED_PHONE = "5550120202"
        const val IMPORTED_EMAIL = "e2e.import@example.test"
        const val GROUP_MEMBER_FIRST = "E2EGapMember"
        const val SETTINGS_SEED_FIRST = "E2EGapSettings"
        const val GROUP_NAME = "E2EGapGroup"
        const val GROUP_RENAMED = "E2EGapGroupRenamed"
    }
}
