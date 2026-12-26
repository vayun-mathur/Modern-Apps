package com.vayunmathur.email.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.email.data.Attachment
import com.vayunmathur.email.data.BlockedSender
import com.vayunmathur.email.data.DraftEntry
import com.vayunmathur.email.data.EmailAccount
import com.vayunmathur.email.data.EmailFolder
import com.vayunmathur.email.data.EmailMessage
import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.email.data.EmailSettings
import com.vayunmathur.email.platform.IntentState
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * Shared deterministic harness for `:email` UiAutomator E2E tests.
 *
 * Centralises permission grants, full Room/Settings reset for order-independent
 * test isolation, offline-safe dead-localhost fixtures, `SystemClock.uptimeMillis()`
 * polling deadlines, scrolling, drawer navigation, and row swipe gestures.
 */
internal object EmailTestHarness {

    const val CONTENT_TIMEOUT_MS = 20_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val SHORT_TIMEOUT_MS = 3_000L
    const val POLL_INTERVAL_MS = 100L
    const val SETTLE_MS = 350L

    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val ADD_ACCOUNT_TITLE = "Add Account"
    const val PROVIDER_PICKER_TITLE = "Choose your email provider"
    const val INBOX_FOLDER = "INBOX"
    const val UNIFIED_INBOX_TITLE = "Unified Inbox"
    const val ALL_ACCOUNTS_LABEL = "All Accounts"
    const val SETTINGS_LABEL = "Settings"
    const val DRAFTS_LABEL = "Drafts"
    const val OUTBOX_LABEL = "Outbox"
    const val LOGOUT_LABEL = "Log out"
    const val COMPOSE_TITLE = "Compose"

    const val EDIT_TEXT_CLASS = "android.widget.EditText"

    const val MENU_DESC = "Menu"
    const val ADD_DESC = "Add"
    const val SEARCH_DESC = "Search"
    const val SEND_DESC = "Send"
    const val CLOSE_DESC = "Close"
    const val DELETE_DESC = "Delete"
    const val FORWARD_DESC = "Forward"
    const val BACK_DESC = "Back"
    const val MORE_DESC = "More"
    const val REPLY_DESC = "Reply"
    const val MARK_READ_DESC = "Mark Read"
    const val MARK_UNREAD_DESC = "Mark Unread"
    const val BULK_MARK_READ_DESC = "Mark as read"
    const val BULK_MARK_UNREAD_DESC = "Mark as unread"

    const val FIXED_DATE = "2026-12-12 10:00"
    const val FIXED_DATE_MILLIS = 1_797_069_600_000L
    const val FUTURE_SNOOZE_MILLIS = 4_102_444_800_000L

    private const val MAX_SCROLL_ATTEMPTS = 8
    private const val SCROLL_STEPS = 20
    private const val SWIPE_STEPS = 20

    private val SPECIAL_ACCESS_COMMANDS = arrayOf(
        "appops set %s SCHEDULE_EXACT_ALARM allow",
        "appops set %s USE_FULL_SCREEN_INTENT allow",
    )

    fun grantAllRequestedPermissions(
        instrumentation: Instrumentation,
        context: Context,
    ) {
        val uiAutomation: UiAutomation = instrumentation.uiAutomation
        val pm = context.packageManager
        val packageName = context.packageName
        val info = try {
            pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission.
            } catch (ignored: IOException) {
                // Shell pipe failed; downstream gate assertions report any missing grant.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release.
            } catch (ignored: IOException) {
                // Shell pipe failed; downstream gate assertions report it.
            }
        }
    }

    /** Clears all Room state, settings, and pending navigation intents for test isolation. */
    fun resetAppState(context: Context) {
        IntentState.navigationRoute = null
        val settings = EmailSettings.get(context)
        settings.setLoadRemoteImages(false)
        settings.setHasAskedNotifications()
        runBlocking {
            val repo = EmailRepository.get(context)
            repo.accounts.getAccounts().forEach { account ->
                repo.messages.clearMessages(account.email)
                repo.accounts.clearFolders(account.email)
                repo.accounts.deleteAccount(account)
            }
            repo.outbox.getOutbox().forEach { entry ->
                repo.outbox.deleteOutboxEntry(entry)
            }
            repo.outbox.getDraftsFlow().first().forEach { draft ->
                repo.outbox.deleteDraftById(draft.id)
            }
            repo.accounts.getBlockedSendersFlow().first().forEach { blocked ->
                repo.accounts.deleteBlockedSender(blocked.address)
            }
        }
    }

    fun seedDeadAccount(
        context: Context,
        email: String,
        signature: String = "",
        allowInsecureCertificates: Boolean = false,
        provider: String = "custom",
    ): EmailAccount {
        val account = EmailAccount(
            email = email,
            provider = provider,
            imapHost = "127.0.0.1",
            imapPort = 10993,
            imapUseSsl = false,
            smtpHost = "127.0.0.1",
            smtpPort = 11025,
            smtpUseSsl = false,
            authType = "password",
            signature = signature,
            allowInsecureCertificates = allowInsecureCertificates,
        )
        runBlocking {
            EmailRepository.get(context).accounts.insertAccount(account)
        }
        return account
    }

    fun seedFolders(
        context: Context,
        folders: List<EmailFolder>,
    ) {
        runBlocking {
            EmailRepository.get(context).accounts.insertFolders(folders)
        }
    }

    fun seedMessages(
        context: Context,
        messages: List<EmailMessage>,
    ) {
        runBlocking {
            EmailRepository.get(context).messages.insertMessages(messages)
        }
    }

    fun seedAttachments(
        context: Context,
        attachments: List<Attachment>,
    ) {
        runBlocking {
            EmailRepository.get(context).messages.insertAttachments(attachments)
        }
    }

    fun seedDraft(
        context: Context,
        draft: DraftEntry,
    ): Long = runBlocking {
        EmailRepository.get(context).outbox.insertDraft(draft)
    }

    fun seedBlockedSender(
        context: Context,
        address: String,
    ) {
        runBlocking {
            EmailRepository.get(context).accounts.insertBlockedSender(BlockedSender(address.lowercase()))
        }
    }

    fun deadMessage(
        accountEmail: String,
        uid: Long,
        subject: String,
        from: String,
        body: String,
        folderName: String = INBOX_FOLDER,
        threadId: String = "thread-$uid",
        date: String = FIXED_DATE,
        dateMillis: Long = FIXED_DATE_MILLIS + uid,
        isHtml: Boolean = false,
        isRead: Boolean = false,
        hasAttachments: Boolean = false,
        snoozedUntil: Long = 0L,
        listUnsubscribe: String? = null,
        listUnsubscribePost: String? = null,
        serverId: String? = "<msg-$uid@example.com>",
    ): EmailMessage = EmailMessage(
        accountEmail = accountEmail,
        folderName = folderName,
        id = uid,
        serverId = serverId,
        threadId = threadId,
        subject = subject,
        from = from,
        to = accountEmail,
        date = date,
        dateMillis = dateMillis,
        body = body,
        isHtml = isHtml,
        isRead = isRead,
        hasAttachments = hasAttachments,
        snoozedUntil = snoozedUntil,
        listUnsubscribe = listUnsubscribe,
        listUnsubscribePost = listUnsubscribePost,
    )

    fun launchApp(
        device: UiDevice,
        context: Context,
    ) {
        val packageName = context.packageName
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    fun launchToInbox(
        device: UiDevice,
        context: Context,
        expectedTitle: String = INBOX_FOLDER,
    ) {
        launchApp(device, context)
        assertNotNull(
            "inbox title '$expectedTitle' never appeared",
            device.wait(Until.findObject(By.text(expectedTitle)), CONTENT_TIMEOUT_MS),
        )
    }

    fun launchToAddAccountGate(
        device: UiDevice,
        context: Context,
    ) {
        launchApp(device, context)
        assertNotNull(
            "add-account gate never appeared",
            device.wait(Until.findObject(By.text(ADD_ACCOUNT_TITLE)), CONTENT_TIMEOUT_MS),
        )
    }

    fun waitUntil(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return true
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return condition()
    }

    fun waitForGone(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): Boolean = waitUntil(timeoutMs) { device.findObject(selector) == null }

    fun clickCenter(
        device: UiDevice,
        obj: UiObject2,
    ) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        SystemClock.sleep(SETTLE_MS)
    }

    fun clickText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val obj = device.wait(Until.findObject(By.text(text)), timeoutMs)
        assertNotNull("text never appeared: '$text'", obj)
        clickCenter(device, obj!!)
    }

    fun clickDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val obj = device.wait(Until.findObject(By.desc(desc)), timeoutMs)
        assertNotNull("contentDescription never appeared: '$desc'", obj)
        clickCenter(device, obj!!)
    }

    /** Scrolls vertically down in the main content area until [selector] appears. */
    fun scrollToAndFind(
        device: UiDevice,
        selector: BySelector,
        maxScrolls: Int = MAX_SCROLL_ATTEMPTS,
    ): UiObject2? {
        device.wait(Until.findObject(selector), SHORT_TIMEOUT_MS)?.let { return it }
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.75f).toInt()
        val endY = (device.displayHeight * 0.25f).toInt()
        repeat(maxScrolls) {
            device.swipe(x, startY, x, endY, SCROLL_STEPS)
            SystemClock.sleep(SETTLE_MS)
            device.findObject(selector)?.let { return it }
        }
        return device.findObject(selector)
    }

    /** Scrolls vertically down inside the left navigation drawer until [selector] appears. */
    fun scrollInDrawerAndFind(
        device: UiDevice,
        selector: BySelector,
        maxScrolls: Int = MAX_SCROLL_ATTEMPTS,
    ): UiObject2? {
        device.wait(Until.findObject(selector), SHORT_TIMEOUT_MS)?.let { return it }
        val x = (device.displayWidth * 0.30f).toInt()
        val startY = (device.displayHeight * 0.75f).toInt()
        val endY = (device.displayHeight * 0.25f).toInt()
        repeat(maxScrolls) {
            device.swipe(x, startY, x, endY, SCROLL_STEPS)
            SystemClock.sleep(SETTLE_MS)
            device.findObject(selector)?.let { return it }
        }
        return device.findObject(selector)
    }

    fun openDrawer(device: UiDevice) {
        clickDesc(device, MENU_DESC)
        assertNotNull(
            "navigation drawer never opened",
            device.wait(Until.findObject(By.text(ALL_ACCOUNTS_LABEL)), CONTENT_TIMEOUT_MS),
        )
    }

    fun openDrawerItem(
        device: UiDevice,
        label: String,
    ) {
        openDrawer(device)
        val item = scrollInDrawerAndFind(device, By.text(label))
        assertNotNull("drawer item never appeared: '$label'", item)
        clickCenter(device, item!!)
    }

    fun openDrawerItemStartingWith(
        device: UiDevice,
        prefix: String,
    ) {
        openDrawer(device)
        val item = scrollInDrawerAndFind(device, By.textStartsWith(prefix))
        assertNotNull("drawer item starting with '$prefix' never appeared", item)
        clickCenter(device, item!!)
    }

    /** Taps the labelled Compose text field and assigns [value] to the focused EditText. */
    fun fillLabeledField(
        device: UiDevice,
        label: String,
        value: String,
    ) {
        val labelled = scrollToAndFind(device, By.text(label))
        assertNotNull("field '$label' never appeared", labelled)
        labelled!!.click()
        val focused = device.wait(Until.findObject(By.focused(true)), CONTENT_TIMEOUT_MS)
        assertNotNull("field '$label' never took focus", focused)
        focused!!.text = value
        SystemClock.sleep(SETTLE_MS)
    }

    /** Locates the composer's bottom-most RichEditText body editor and sets [value]. */
    fun fillComposerBody(
        device: UiDevice,
        value: String,
    ) {
        val bodyField = device.wait(Until.findObject(By.hint("Body")), SHORT_TIMEOUT_MS)
            ?: device.findObjects(By.clazz(EDIT_TEXT_CLASS))
                .orEmpty()
                .maxByOrNull { it.visibleBounds.bottom }
        assertNotNull("composer body EditText never appeared", bodyField)
        bodyField!!.click()
        bodyField.text = value
        SystemClock.sleep(SETTLE_MS)
    }

    /** Strictly horizontal Start-to-End swipe across a message row (triggers mark read/unread). */
    fun swipeRowRight(
        device: UiDevice,
        row: UiObject2,
    ) {
        val y = row.visibleBounds.centerY()
        val startX = (device.displayWidth * 0.20f).toInt()
        val endX = (device.displayWidth * 0.80f).toInt()
        device.swipe(startX, y, endX, y, SWIPE_STEPS)
        SystemClock.sleep(SETTLE_MS)
    }

    /** Strictly horizontal End-to-Start swipe across a message row (triggers swipe-delete). */
    fun swipeRowLeft(
        device: UiDevice,
        row: UiObject2,
    ) {
        val y = row.visibleBounds.centerY()
        val startX = (device.displayWidth * 0.80f).toInt()
        val endX = (device.displayWidth * 0.20f).toInt()
        device.swipe(startX, y, endX, y, SWIPE_STEPS)
        SystemClock.sleep(SETTLE_MS)
    }

    fun assertButtonEnabled(
        button: UiObject2,
        message: String,
    ) {
        assertTrue(message, button.isEnabled && button.isClickable)
    }

    fun assertButtonDisabled(
        button: UiObject2,
        message: String,
    ) {
        assertTrue(message, !button.isEnabled || !button.isClickable)
    }
}
