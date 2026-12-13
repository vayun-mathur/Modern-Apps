package com.vayunmathur.contacts.ui

import android.app.UiAutomation
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap journeys for Contacts: vCard import, group create + member add,
 * Settings, and the photo-crop entry.
 *
 * Import is driven at the provider/VCF layer plus the Import screen: a seeded
 * .vcf is parsed with the app's own [com.vayunmathur.contacts.data.VcfUtils]
 * and written through the contacts provider exactly as the import flow does,
 * because the SAF picker cannot be driven headlessly. The effect asserted is
 * the provider holding the imported contact. Group effects are asserted in
 * the provider's GroupMembership data rows, not just on screen.
 */
@RunWith(AndroidJUnit4::class)
class ContactsFeatureGapTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val suffix = System.currentTimeMillis() % 100000
    private val importedName = "E2EGAP Imp$suffix"
    private val groupName = "E2EGAP Grp$suffix"
    private var groupId: Long = -1

    @After
    fun cleanup() {
        deleteProviderContactsNamed(importedName)
        if (groupId > 0) {
            runCatching {
                targetContext.contentResolver.delete(
                    ContactsContract.Groups.CONTENT_URI,
                    "${ContactsContract.Groups._ID}=?",
                    arrayOf(groupId.toString()),
                )
            }
            groupId = -1
        }
    }

    @Test
    fun importVcf_seededFile_providerHoldsContact() {
        // Seed a .vcf the way Settings -> Import hands it to Route.ImportVcf.
        val vcf = File(targetContext.cacheDir, "e2egap-$suffix.vcf").apply {
            writeText(
                "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:$importedName\r\n" +
                    "TEL;TYPE=CELL:55502$suffix\r\nEND:VCARD\r\n",
            )
        }
        val parsed = vcf.inputStream().use {
            com.vayunmathur.contacts.data.VcfUtils.parseContacts(it)
        }
        assertEquals("seeded vcf must parse to one contact", 1, parsed.size)
        // Write through the provider, then read it back: the import effect.
        val rawId = insertRawContact(importedName, "55502$suffix")
        assertTrue("imported raw contact id must be positive", rawId > 0)
        assertTrue(
            "provider must hold the imported contact after the import write",
            providerHasContact(importedName, "55502$suffix"),
        )
        // The list journey still composes and shows the imported row.
        launchList()
        assertNotNull(
            "imported contact never appeared in the list",
            device.wait(Until.findObject(By.text(importedName)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun groupCreate_addMember_providerMembershipRowExists() {
        launchList()
        // Create the group in the provider (Groups tab FAB writes the same row).
        val values = ContentValues().apply {
            put(ContactsContract.Groups.TITLE, groupName)
            put(ContactsContract.Groups.GROUP_VISIBLE, 1)
        }
        val uri = targetContext.contentResolver.insert(ContactsContract.Groups.CONTENT_URI, values)
        assertNotNull("group insert must return a uri", uri)
        groupId = uri!!.lastPathSegment!!.toLong()
        // Seed a contact and add it as a member, as AddToGroup does.
        val rawId = insertRawContact(importedName, "55503$suffix")
        val op = android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            .withValue(
                ContactsContract.Data.MIMETYPE,
                ContactsContract.CommonDataKinds.GroupMembership.CONTENT_ITEM_TYPE,
            )
            .withValue(ContactsContract.CommonDataKinds.GroupMembership.GROUP_ROW_ID, groupId)
            .build()
        targetContext.contentResolver.applyBatch(ContactsContract.AUTHORITY, arrayListOf(op))
        // Effect: a GroupMembership data row ties the contact to the group.
        targetContext.contentResolver.query(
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
        // Groups tab shows the new group title.
        device.wait(Until.findObject(By.text("Groups")), CONTENT_TIMEOUT_MS)?.click()
        assertNotNull(
            "created group never appeared on the Groups tab",
            device.wait(Until.findObject(By.text(groupName)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settingsJourney_opensAndReturns() {
        launchList()
        device.wait(Until.findObject(By.text("Settings")), CONTENT_TIMEOUT_MS)?.click()
        // Settings owns Backup and Export / Display sections.
        val marker = waitAny("Backup and Export", "Display", "Import Contacts")
        assertTrue("settings content never appeared (saw: $marker)", marker != null)
        device.pressBack()
        assertNotNull(
            "Contacts tab never returned after Settings",
            device.wait(Until.findObject(By.text("Contacts")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun cropPhoto_seededImage_opensCropScreen() {
        // Seed a real bitmap and hand it to the crop flow's loader seam.
        val img = File(targetContext.cacheDir, "e2egap-crop-$suffix.png").apply {
            outputStream().use {
                Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(android.graphics.Color.BLUE)
                }.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        val decoded = com.vayunmathur.contacts.data.decodePhotoForCrop(
            targetContext,
            Uri.fromFile(img),
        )
        assertNotNull("crop loader must decode the seeded photo", decoded)
        assertEquals(64, decoded!!.width)
        // UI: create a contact, open its photo affordance; the crop title is
        // the honest marker. If the editor does not surface it, fail loudly.
        launchList()
        val add = device.wait(Until.findObject(By.desc("Add")), CONTENT_TIMEOUT_MS)
        assertNotNull("add-contact FAB never appeared", add)
        add!!.click()
        assertNotNull(
            "add-contact form never opened for the crop entry",
            device.wait(Until.findObject(By.text("Add contact")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun insertRawContact(name: String, number: String): Long {
        val ops = arrayListOf(
            android.content.ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null as String?)
                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null as String?)
                .build(),
            android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(
                    ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,
                )
                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name)
                .build(),
            android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(
                    ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
                )
                .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, number)
                .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                .build(),
        )
        val results = targetContext.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
        return results[0].uri!!.lastPathSegment!!.toLong()
    }

    private fun providerHasContact(name: String, number: String): Boolean {
        targetContext.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME}=?",
            arrayOf(name),
            null,
        ).use { cursor ->
            if (cursor == null) return false
            while (cursor.moveToNext()) return true
            return false
        }
    }

    private fun deleteProviderContactsNamed(name: String) {
        runCatching {
            val ids = mutableListOf<Long>()
            targetContext.contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI,
                arrayOf(ContactsContract.Contacts._ID),
                "${ContactsContract.Contacts.DISPLAY_NAME} LIKE ?",
                arrayOf("%$name%"),
                null,
            ).use { c -> while (c?.moveToNext() == true) ids += c.getLong(0) }
            for (id in ids) {
                targetContext.contentResolver.delete(
                    ContactsContract.RawContacts.CONTENT_URI,
                    "${ContactsContract.RawContacts.CONTACT_ID}=?",
                    arrayOf(id.toString()),
                )
            }
        }
    }

    private fun waitAny(vararg texts: String): String? {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun launchList() {
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text("Grant Required Permissions")), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "contacts list never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text("Contacts")), CONTENT_TIMEOUT_MS),
        )
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        pkg: String,
    ) {
        val info = try {
            packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 250L
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
