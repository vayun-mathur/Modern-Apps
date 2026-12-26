package com.vayunmathur.contacts.ui

import android.accounts.Account
import android.accounts.AccountManager
import android.app.UiAutomation
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.ContactsContract
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared UiAutomator + ContactsProvider harness for `:contacts` E2E tests.
 *
 * Uses UiDevice polling (not ComposeTestRule) so instrumentation runs cleanly on
 * current Android releases without Espresso hidden-API reflection failures, and
 * uses [SystemClock.uptimeMillis] for polling deadlines with deterministic fixtures.
 */
internal class ContactsE2eHarness {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice = UiDevice.getInstance(instrumentation)
    val targetContext: Context = instrumentation.targetContext
    val packageName: String = targetContext.packageName
    val resolver: ContentResolver = targetContext.contentResolver

    fun grantAllPermissions() {
        grantAllRequestedPermissions(
            instrumentation.uiAutomation,
            targetContext.packageManager,
            packageName,
        )
    }

    fun launchList() {
        grantAllPermissions()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "contacts list never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(CONTACTS_TAB)), CONTENT_TIMEOUT_MS),
        )
        // Wait for Route.Loading to resolve so the list/empty state is interactive.
        waitLoaded()
    }

    fun launchIntent(intent: Intent) {
        grantAllPermissions()
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    fun clearAccessibilityCache() {
        runCatching { instrumentation.uiAutomation.clearCache() }
    }

    fun waitForObject(
        selector: androidx.test.uiautomator.BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            if (SystemClock.uptimeMillis() >= deadline) return null
            SystemClock.sleep(POLL_MS)
        }
    }

    private fun waitLoaded() {
        val deadline = SystemClock.uptimeMillis() + CONTENT_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (device.findObject(By.desc(ADD_DESC)) != null ||
                device.findObject(By.text(NO_CONTACTS_YET)) != null
            ) {
                return
            }
            SystemClock.sleep(POLL_MS)
        }
    }

    fun waitText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(By.text(text), timeoutMs)
        assertNotNull("text never appeared: $text", obj)
        return obj!!
    }

    fun waitTextContains(
        substring: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(By.textContains(substring), timeoutMs)
        assertNotNull("text containing '$substring' never appeared", obj)
        return obj!!
    }

    fun waitDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(By.desc(desc), timeoutMs)
        assertNotNull("contentDescription never appeared: $desc", obj)
        return obj!!
    }

    fun waitButtonByText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        waitText(text, timeoutMs)
        val clickable = waitForObject(By.clickable(true).hasDescendant(By.text(text)), SHORT_TIMEOUT_MS)
        if (clickable != null) return clickable
        val label = waitText(text, SHORT_TIMEOUT_MS)
        return label.parent ?: label
    }

    fun waitGoneText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (device.findObject(By.text(text)) == null) return true
            SystemClock.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        return device.findObject(By.text(text)) == null
    }

    fun waitAny(
        vararg texts: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): String? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (t in texts) {
                if (device.findObject(By.text(t)) != null) return t
            }
            SystemClock.sleep(POLL_MS)
        }
        return null
    }

    fun clickText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val obj = waitText(text, timeoutMs)
        val clickable = waitForObject(By.clickable(true).hasDescendant(By.text(text)), SHORT_TIMEOUT_MS)
        if (clickable != null) {
            clickable.click()
        } else {
            val bounds = obj.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        SystemClock.sleep(SETTLE_MS)
    }

    fun clickDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val obj = waitDesc(desc, timeoutMs)
        val clickable =
            if (obj.isClickable) {
                obj
            } else {
                waitForObject(By.clickable(true).hasDescendant(By.desc(desc)), SHORT_TIMEOUT_MS)
            }
        if (clickable != null) {
            clickable.click()
        } else {
            obj.click()
        }
        SystemClock.sleep(SETTLE_MS)
    }

    fun clickContactRow(
        firstNameToken: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        waitText(firstNameToken, timeoutMs)
        val row = waitForObject(By.clickable(true).hasDescendant(By.text(firstNameToken)), timeoutMs)
        assertNotNull("contact row '$firstNameToken' is not tappable", row)
        row!!.click()
        SystemClock.sleep(SETTLE_MS)
    }

    fun longClickContactRow(
        firstNameToken: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        waitText(firstNameToken, timeoutMs)
        val row = waitForObject(By.clickable(true).hasDescendant(By.text(firstNameToken)), timeoutMs)
        assertNotNull("contact row '$firstNameToken' is not found for long-click", row)
        val b = row!!.visibleBounds
        // A zero-distance drag over 60 steps (~300ms+) reliably triggers Compose combinedClickable.onLongClick.
        device.drag(b.centerX(), b.centerY(), b.centerX(), b.centerY(), 60)
        SystemClock.sleep(SETTLE_MS)
    }

    fun fillFieldByLabel(
        label: String,
        value: String,
    ) {
        val labelled = scrollToText(label)
        labelled.click()
        SystemClock.sleep(250L)
        val focused = waitForObject(By.focused(true), CONTENT_TIMEOUT_MS)
        assertNotNull("form field '$label' never took focus", focused)
        focused!!.text = value
        SystemClock.sleep(250L)
    }

    fun fillLastFieldByLabel(
        label: String,
        value: String,
    ) {
        scrollToText(label)
        val deadline = SystemClock.uptimeMillis() + SHORT_TIMEOUT_MS
        var target: UiObject2? = null
        while (SystemClock.uptimeMillis() < deadline && target == null) {
            clearAccessibilityCache()
            val fields = device.findObjects(By.clazz(EDIT_TEXT_CLASS).hasDescendant(By.text(label)))
            target = fields.lastOrNull { it.text.isNullOrEmpty() || it.text == label }
            if (target == null) SystemClock.sleep(POLL_MS)
        }
        if (target != null) {
            target.click()
        } else {
            clearAccessibilityCache()
            val matches = device.findObjects(By.text(label))
            assertTrue("form field '$label' never appeared", matches.isNotEmpty())
            matches.last().click()
        }
        SystemClock.sleep(250L)
        val focused = waitForObject(By.focused(true), CONTENT_TIMEOUT_MS)
        assertNotNull("last form field '$label' never took focus", focused)
        focused!!.text = value
        SystemClock.sleep(250L)
    }

    fun fillEditTextAt(
        index: Int,
        value: String,
    ) {
        clearAccessibilityCache()
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("no EditText fields found", fields)
        assertTrue("missing EditText index $index of ${fields!!.size}", fields.size > index)
        fields[index].click()
        fields[index].text = value
        SystemClock.sleep(250L)
    }

    fun scrollDown() {
        // Keep the drag slow (no fling momentum) and inside the upper half so an open soft keyboard never intercepts it.
        device.swipe(
            device.displayWidth / 2,
            (device.displayHeight * 0.48).toInt(),
            device.displayWidth / 2,
            (device.displayHeight * 0.20).toInt(),
            40,
        )
        SystemClock.sleep(350L)
    }

    fun scrollUp() {
        device.swipe(
            device.displayWidth / 2,
            (device.displayHeight * 0.22).toInt(),
            device.displayWidth / 2,
            (device.displayHeight * 0.50).toInt(),
            40,
        )
        SystemClock.sleep(350L)
    }

    fun scrollToText(
        text: String,
        maxSwipes: Int = 12,
    ): UiObject2 {
        clearAccessibilityCache()
        device.findObject(By.text(text))?.let { return it }
        repeat(maxSwipes) {
            scrollDown()
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
        }
        repeat(maxSwipes) {
            scrollUp()
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
        }
        return waitText(text, SHORT_TIMEOUT_MS)
    }

    fun scrollToTextContains(
        substring: String,
        maxSwipes: Int = 12,
    ): UiObject2 {
        clearAccessibilityCache()
        device.findObject(By.textContains(substring))?.let { return it }
        repeat(maxSwipes) {
            scrollDown()
            clearAccessibilityCache()
            device.findObject(By.textContains(substring))?.let { return it }
        }
        repeat(maxSwipes) {
            scrollUp()
            clearAccessibilityCache()
            device.findObject(By.textContains(substring))?.let { return it }
        }
        return waitTextContains(substring, SHORT_TIMEOUT_MS)
    }

    fun insertRawContact(
        firstName: String,
        lastName: String = "",
        phones: List<String> = emptyList(),
        emails: List<String> = emptyList(),
        company: String = "",
        note: String = "",
        starred: Boolean = false,
    ): Long {
        val displayName = listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" ")
        val ops = arrayListOf<ContentProviderOperation>()
        ops +=
            ContentProviderOperation
                .newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null as String?)
                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null as String?)
                .withValue(ContactsContract.RawContacts.STARRED, if (starred) 1 else 0)
                .build()
        ops +=
            ContentProviderOperation
                .newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(
                    ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,
                ).withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, displayName)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME, firstName)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME, lastName)
                .build()
        for (number in phones) {
            ops +=
                ContentProviderOperation
                    .newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
                    ).withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, number)
                    .withValue(
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE,
                    ).build()
        }
        for (address in emails) {
            ops +=
                ContentProviderOperation
                    .newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,
                    ).withValue(ContactsContract.CommonDataKinds.Email.ADDRESS, address)
                    .withValue(
                        ContactsContract.CommonDataKinds.Email.TYPE,
                        ContactsContract.CommonDataKinds.Email.TYPE_HOME,
                    ).build()
        }
        if (company.isNotBlank()) {
            ops +=
                ContentProviderOperation
                    .newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE,
                    ).withValue(ContactsContract.CommonDataKinds.Organization.COMPANY, company)
                    .build()
        }
        if (note.isNotBlank()) {
            ops +=
                ContentProviderOperation
                    .newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE,
                    ).withValue(ContactsContract.CommonDataKinds.Note.NOTE, note)
                    .build()
        }
        val results = resolver.applyBatch(ContactsContract.AUTHORITY, ops)
        return results[0].uri!!.lastPathSegment!!.toLong()
    }

    fun insertGroup(title: String): Long {
        val values =
            ContentValues().apply {
                put(ContactsContract.Groups.TITLE, title)
                put(ContactsContract.Groups.GROUP_VISIBLE, 1)
            }
        val uri = resolver.insert(ContactsContract.Groups.CONTENT_URI, values)
        assertNotNull("group insert must return a uri", uri)
        return uri!!.lastPathSegment!!.toLong()
    }

    fun addMemberToGroup(
        rawContactId: Long,
        groupId: Long,
    ) {
        val op =
            ContentProviderOperation
                .newInsert(ContactsContract.Data.CONTENT_URI)
                .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawContactId)
                .withValue(
                    ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.GroupMembership.CONTENT_ITEM_TYPE,
                ).withValue(ContactsContract.CommonDataKinds.GroupMembership.GROUP_ROW_ID, groupId)
                .build()
        resolver.applyBatch(ContactsContract.AUTHORITY, arrayListOf(op))
    }

    fun providerContactIds(nameSubstring: String): List<Long> {
        val ids = mutableListOf<Long>()
        resolver
            .query(
                ContactsContract.Contacts.CONTENT_URI,
                arrayOf(ContactsContract.Contacts._ID),
                "${ContactsContract.Contacts.DISPLAY_NAME} LIKE ?",
                arrayOf("%$nameSubstring%"),
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) ids += cursor.getLong(0)
            }
        return ids
    }

    fun providerHasContactPhone(
        nameSubstring: String,
        phoneDigits: String,
    ): Boolean {
        val want = phoneDigits.filter { it.isDigit() }
        for (id in providerContactIds(nameSubstring)) {
            resolver
                .query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                    "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                    arrayOf(id.toString()),
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val digits = cursor.getString(0).orEmpty().filter { it.isDigit() }
                        if (digits.endsWith(want)) return true
                    }
                }
        }
        return false
    }

    fun providerHasContactEmail(
        nameSubstring: String,
        email: String,
    ): Boolean {
        for (id in providerContactIds(nameSubstring)) {
            resolver
                .query(
                    ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
                    "${ContactsContract.CommonDataKinds.Email.CONTACT_ID} = ?",
                    arrayOf(id.toString()),
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        if (cursor.getString(0).orEmpty().equals(email, ignoreCase = true)) return true
                    }
                }
        }
        return false
    }

    fun providerHasContactNote(
        nameSubstring: String,
        noteSubstring: String,
    ): Boolean {
        for (id in providerContactIds(nameSubstring)) {
            resolver
                .query(
                    ContactsContract.Data.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Note.NOTE),
                    "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?",
                    arrayOf(id.toString(), ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE),
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        if (cursor.getString(0).orEmpty().contains(noteSubstring)) return true
                    }
                }
        }
        return false
    }

    fun isProviderContactStarred(nameSubstring: String): Boolean {
        resolver
            .query(
                ContactsContract.Contacts.CONTENT_URI,
                arrayOf(ContactsContract.Contacts.STARRED),
                "${ContactsContract.Contacts.DISPLAY_NAME} LIKE ?",
                arrayOf("%$nameSubstring%"),
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) return cursor.getInt(0) == 1
            }
        return false
    }

    fun providerGroupIdsNamed(title: String): List<Long> {
        val ids = mutableListOf<Long>()
        resolver
            .query(
                ContactsContract.Groups.CONTENT_URI,
                arrayOf(ContactsContract.Groups._ID),
                "${ContactsContract.Groups.TITLE} = ? AND ${ContactsContract.Groups.DELETED} = 0",
                arrayOf(title),
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) ids += cursor.getLong(0)
            }
        return ids
    }

    fun deleteProviderContactsNamed(nameSubstring: String) {
        runCatching {
            val ids = providerContactIds(nameSubstring)
            for (id in ids) {
                resolver.delete(
                    ContactsContract.RawContacts.CONTENT_URI,
                    "${ContactsContract.RawContacts.CONTACT_ID} = ?",
                    arrayOf(id.toString()),
                )
            }
        }
    }

    fun deleteProviderGroupsNamed(title: String) {
        runCatching {
            resolver.delete(
                ContactsContract.Groups.CONTENT_URI,
                "${ContactsContract.Groups.TITLE} = ?",
                arrayOf(title),
            )
        }
    }

    fun removeLocalAccountsNamed(vararg names: String) {
        runCatching {
            val am = AccountManager.get(targetContext)
            for (name in names) {
                am.removeAccountExplicitly(Account(name, LOCAL_ACCOUNT_TYPE))
            }
        }
    }

    fun numberTail(number: String): String = number.filter { it.isDigit() }.takeLast(NUMBER_TAIL_LENGTH)

    companion object {
        const val CONTENT_TIMEOUT_MS = 20_000L
        const val ROW_TIMEOUT_MS = 30_000L
        const val GATE_TIMEOUT_MS = 5_000L
        const val ABSENT_TIMEOUT_MS = 4_000L
        const val SHORT_TIMEOUT_MS = 3_000L
        const val POLL_MS = 250L
        const val SETTLE_MS = 500L
        const val NUMBER_TAIL_LENGTH = 7

        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        const val CONTACTS_TAB = "Contacts"
        const val GROUPS_TAB = "Groups"
        const val SETTINGS_TAB = "Settings"
        const val NO_CONTACTS_YET = "No contacts yet"
        const val NO_CONTACTS_FOUND = "No contacts found"
        const val ADD_DESC = "Add"
        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val LOCAL_ACCOUNT_TYPE = "com.vayunmathur.contacts.local"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )

        fun grantAllRequestedPermissions(
            uiAutomation: UiAutomation,
            packageManager: PackageManager,
            packageName: String,
        ) {
            val info =
                try {
                    packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
                } catch (e: PackageManager.NameNotFoundException) {
                    throw AssertionError("package $packageName not installed", e)
                }
            for (permission in info.requestedPermissions.orEmpty()) {
                try {
                    uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
                } catch (_: SecurityException) {
                } catch (_: IOException) {
                }
            }
            for (command in SPECIAL_ACCESS_COMMANDS) {
                try {
                    uiAutomation.executeShellCommand(command.format(packageName)).close()
                } catch (_: SecurityException) {
                } catch (_: IOException) {
                }
            }
        }
    }
}
