package com.vayunmathur.communicate.ui

import android.app.UiAutomation
import android.content.ContentProviderOperation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.ContactsContract
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.communicate.data.CommunicatePrefs
import com.vayunmathur.communicate.domain.CallBlockingMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared UiAutomator + ContactsProvider + DataStore harness for `:communicate` E2E tests.
 */
internal class CommunicateE2eHarness {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice = UiDevice.getInstance(instrumentation)
    val targetContext: Context = instrumentation.targetContext
    val packageName: String = targetContext.packageName

    fun grantAllPermissions() {
        val ua: UiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (cmd in SPECIAL_ACCESS_COMMANDS) {
            try {
                ua.executeShellCommand(cmd.format(packageName)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    fun launch() {
        grantAllPermissions()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        waitText(MESSAGES_TAB)
    }

    fun launchSettingsViaAppInfo() {
        grantAllPermissions()
        val intent =
            Intent(Intent.ACTION_APPLICATION_PREFERENCES).apply {
                setClassName(packageName, "com.vayunmathur.communicate.MainActivity")
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    fun launchSmsConversation(
        address: String,
        body: String? = null,
    ) {
        grantAllPermissions()
        val intent =
            Intent(Intent.ACTION_SENDTO, Uri.parse("sms:$address")).apply {
                setClassName(packageName, "com.vayunmathur.communicate.MainActivity")
                if (body != null) putExtra("sms_body", body)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    fun resetCallBlockingPrefs() =
        runBlocking {
            val prefs = CommunicatePrefs.get(targetContext)
            prefs.setCallBlockingMode(CallBlockingMode.OFF)
            for (existing in prefs.blockedNumbersAwait()) {
                prefs.removeBlockedNumber(existing)
            }
        }

    fun clearAccessibilityCache() {
        runCatching { instrumentation.uiAutomation.clearCache() }
    }

    fun waitForObject(
        selector: BySelector,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            if (SystemClock.uptimeMillis() >= deadline) return null
            SystemClock.sleep(POLL_MS)
        }
    }

    fun waitText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(By.text(text), timeoutMs)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    fun waitTextContains(
        substring: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(By.textContains(substring), timeoutMs)
        assertNotNull("never appeared (contains): $substring", obj)
        return obj!!
    }

    fun waitDesc(
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(By.pkg(packageName).desc(desc), timeoutMs)
        assertNotNull("never appeared desc: $desc", obj)
        return obj!!
    }

    /**
     * Resolves the Material 3 clickable button container wrapping [text].
     *
     * In Compose Material 3 `Button`/`TextButton`, the outer clickable container
     * carries `enabled`, while the inner `TextView` child always reports `enabled = true`.
     */
    fun waitButtonByText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            try {
                clearAccessibilityCache()
                val containers =
                    device.findObjects(By.pkg(packageName).clickable(true).hasDescendant(By.text(text))).orEmpty()
                val innermost =
                    containers.minByOrNull { node ->
                        val b = node.visibleBounds
                        b.width().toLong() * b.height().toLong()
                    }
                if (innermost != null) return innermost
                val direct = device.findObject(By.pkg(packageName).text(text).clickable(true))
                if (direct != null) return direct
            } catch (_: StaleObjectException) {
            }
            SystemClock.sleep(POLL_MS)
        }
        val label = waitText(text, SHORT_TIMEOUT_MS)
        return label.parent ?: label
    }

    /**
     * Resolves the Material 3 clickable button container associated with contentDescription [desc].
     */
    fun waitButtonByDesc(
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            try {
                clearAccessibilityCache()
                val containers =
                    device.findObjects(By.pkg(packageName).clickable(true).hasDescendant(By.desc(desc))).orEmpty()
                val innermost =
                    containers.minByOrNull { node ->
                        val b = node.visibleBounds
                        b.width().toLong() * b.height().toLong()
                    }
                if (innermost != null) return innermost
                val direct = device.findObject(By.pkg(packageName).desc(desc).clickable(true))
                if (direct != null) return direct
                val labelled = device.findObject(By.pkg(packageName).desc(desc))
                if (labelled != null) {
                    val childClickable = labelled.findObject(By.clickable(true))
                    if (childClickable != null) return childClickable
                    return labelled
                }
            } catch (_: StaleObjectException) {
            }
            SystemClock.sleep(POLL_MS)
        }
        return waitDesc(desc, SHORT_TIMEOUT_MS)
    }

    fun waitGoneText(
        text: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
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
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (t in texts) {
                if (device.findObject(By.text(t)) != null) return t
            }
            SystemClock.sleep(POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun clickText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val obj = waitText(text, timeoutMs)
        val clickable =
            waitForObject(
                By.pkg(packageName).clickable(true).hasDescendant(By.text(text)),
                SHORT_TIMEOUT_MS,
            )
        if (clickable != null) {
            clickable.click()
        } else {
            val b = obj.visibleBounds
            device.click(b.centerX(), b.centerY())
        }
        SystemClock.sleep(SETTLE_MS)
    }

    fun clickTextContains(
        substring: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val obj = waitTextContains(substring, timeoutMs)
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        SystemClock.sleep(SETTLE_MS)
    }

    fun clickDesc(
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val obj = waitDesc(desc, timeoutMs)
        val clickable =
            if (obj.isClickable) {
                obj
            } else {
                waitForObject(
                    By.pkg(packageName).clickable(true).hasDescendant(By.desc(desc)),
                    SHORT_TIMEOUT_MS,
                )
            }
        if (clickable != null) {
            clickable.click()
        } else {
            obj.click()
        }
        SystemClock.sleep(SETTLE_MS)
    }

    fun clickTextIfPresent(
        text: String,
        waitMs: Long = SHORT_TIMEOUT_MS,
    ): Boolean {
        val obj = device.wait(Until.findObject(By.text(text)), waitMs) ?: return false
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        SystemClock.sleep(SETTLE_MS)
        return true
    }

    fun fillField(
        index: Int,
        value: String,
    ) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("no edit fields", fields)
        assertTrue("missing field $index of ${fields!!.size}", fields.size > index)
        fields[index].click()
        fields[index].text = value
        SystemClock.sleep(350L)
    }

    fun swipeUp() {
        device.swipe(
            device.displayWidth / 2,
            (device.displayHeight * 0.78).toInt(),
            device.displayWidth / 2,
            (device.displayHeight * 0.28).toInt(),
            18,
        )
        SystemClock.sleep(350L)
    }

    fun scrollToText(
        text: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        device.findObject(By.text(text))?.let { return it }
        repeat(maxSwipes) {
            swipeUp()
            device.findObject(By.text(text))?.let { return it }
        }
        return waitText(text, SHORT_TIMEOUT_MS)
    }

    fun waitForCondition(
        timeoutMs: Long = TIMEOUT_MS,
        predicate: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return true
            SystemClock.sleep(POLL_MS)
        }
        return predicate()
    }

    fun seedContact(
        displayName: String,
        phoneNumber: String,
    ): Long {
        val ops =
            arrayListOf(
                ContentProviderOperation
                    .newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null as String?)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null as String?)
                    .build(),
                ContentProviderOperation
                    .newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,
                    ).withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, displayName)
                    .build(),
                ContentProviderOperation
                    .newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
                    ).withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, phoneNumber)
                    .withValue(
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE,
                    ).build(),
            )
        val results = targetContext.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
        return results[0].uri!!.lastPathSegment!!.toLong()
    }

    fun deleteContactsNamed(nameSubstring: String) {
        runCatching {
            val resolver = targetContext.contentResolver
            val ids = mutableListOf<Long>()
            resolver
                .query(
                    ContactsContract.Contacts.CONTENT_URI,
                    arrayOf(ContactsContract.Contacts._ID),
                    "${ContactsContract.Contacts.DISPLAY_NAME} LIKE ?",
                    arrayOf("%$nameSubstring%"),
                    null,
                )?.use { c -> while (c.moveToNext()) ids += c.getLong(0) }
            for (id in ids) {
                resolver.delete(
                    ContactsContract.RawContacts.CONTENT_URI,
                    "${ContactsContract.RawContacts.CONTACT_ID} = ?",
                    arrayOf(id.toString()),
                )
            }
        }
    }

    companion object {
        const val TIMEOUT_MS = 25_000L
        const val GATE_TIMEOUT_MS = 5_000L
        const val SHORT_TIMEOUT_MS = 3_500L
        const val POLL_MS = 250L
        const val SETTLE_MS = 550L

        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"

        const val MESSAGES_TAB = "Messages"
        const val DIALER_TAB = "Dialer"
        const val CALL_LOGS_TAB = "Call logs"

        // Verified against communicate/src/main/res/values/strings.xml.
        const val DEFAULT_SMS_GATE = "Set as your default SMS app to manage messages."
        const val DEFAULT_SMS_BUTTON = "Set as default SMS"
        const val DEFAULT_DIALER_GATE = "Set as your default phone app to use the dialer."
        const val DEFAULT_DIALER_BUTTON = "Set as default phone"

        const val EMPTY_MESSAGES = "No conversations yet"
        const val EMPTY_CONTACTS = "No contacts found"
        const val EMPTY_CALL_LOGS = "No recent calls found"

        val MESSAGES_SURFACES =
            arrayOf(
                EMPTY_MESSAGES,
                DEFAULT_SMS_GATE,
                "Allow SMS access to view conversations.",
            )
        val DIALER_SURFACES =
            arrayOf(
                "Phone number",
                EMPTY_CONTACTS,
                "Contacts",
                DEFAULT_DIALER_GATE,
            )
        val CALL_LOG_SURFACES =
            arrayOf(
                EMPTY_CALL_LOGS,
                "Allow Call log access to show recent calls.",
                DEFAULT_DIALER_GATE,
            )

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
