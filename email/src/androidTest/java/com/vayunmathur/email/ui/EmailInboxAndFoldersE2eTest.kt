package com.vayunmathur.email.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.email.data.EmailFolder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for seeded inbox states, filter chips, multi-account switching,
 * Unified Inbox (`All Accounts`), hierarchical folder navigation, and search.
 */
@RunWith(AndroidJUnit4::class)
class EmailInboxAndFoldersE2eTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName

    @Before
    fun setUp() {
        EmailTestHarness.grantAllRequestedPermissions(instrumentation, targetContext)
        EmailTestHarness.resetAppState(targetContext)
    }

    @After
    fun tearDown() {
        EmailTestHarness.resetAppState(targetContext)
    }

    @Test
    fun emptyInbox_rendersEmptyStatePrompt() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_ALPHA)
        EmailTestHarness.launchToInbox(device, targetContext, expectedTitle = EmailTestHarness.INBOX_FOLDER)

        assertNotNull(
            "empty inbox title never appeared",
            device.wait(Until.findObject(By.text(NO_MESSAGES_TEXT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "pull-to-refresh hint never appeared",
            device.wait(Until.findObject(By.text(PULL_TO_REFRESH_TEXT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun filterChips_filterUnreadAndAttachments_andHideSnoozedMessages() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_ALPHA)
        EmailTestHarness.seedMessages(
            targetContext,
            listOf(
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_ALPHA,
                    uid = 101L,
                    subject = UNREAD_SUBJECT,
                    from = "Alice <alice@example.com>",
                    body = "Unread plain message body.",
                    isRead = false,
                    hasAttachments = false,
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 300L,
                ),
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_ALPHA,
                    uid = 102L,
                    subject = ATTACHMENT_SUBJECT,
                    from = "Bob <bob@example.com>",
                    body = "Read message carrying an invoice attachment.",
                    isRead = true,
                    hasAttachments = true,
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 200L,
                ),
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_ALPHA,
                    uid = 103L,
                    subject = SNOOZED_SUBJECT,
                    from = "Snoozed <snooze@example.com>",
                    body = "This message is snoozed far into the future.",
                    isRead = false,
                    snoozedUntil = EmailTestHarness.FUTURE_SNOOZE_MILLIS,
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 100L,
                ),
            ),
        )

        EmailTestHarness.launchToInbox(device, targetContext, expectedTitle = EmailTestHarness.INBOX_FOLDER)

        // All filter: unread + read visible; future-snoozed hidden.
        assertNotNull(
            "unread message missing under All",
            device.wait(Until.findObject(By.text(UNREAD_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "attachment message missing under All",
            device.wait(Until.findObject(By.text(ATTACHMENT_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "snoozed message must stay hidden from the inbox",
            device.findObject(By.text(SNOOZED_SUBJECT)),
        )

        // Unread filter: keeps unread, hides read.
        EmailTestHarness.clickText(device, UNREAD_CHIP)
        assertNotNull(
            "unread message missing under Unread chip",
            device.wait(Until.findObject(By.text(UNREAD_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "read message remained visible under Unread chip",
            EmailTestHarness.waitForGone(device, By.text(ATTACHMENT_SUBJECT)),
        )

        // Attachments filter: keeps attachment row, hides non-attachment row.
        EmailTestHarness.clickText(device, ATTACHMENTS_CHIP)
        assertNotNull(
            "attachment message missing under Attachments chip",
            device.wait(Until.findObject(By.text(ATTACHMENT_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "non-attachment message remained visible under Attachments chip",
            EmailTestHarness.waitForGone(device, By.text(UNREAD_SUBJECT)),
        )

        // All filter restores both rows.
        EmailTestHarness.clickText(device, ALL_CHIP)
        assertNotNull(
            "unread message did not return under All chip",
            device.wait(Until.findObject(By.text(UNREAD_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "attachment message did not return under All chip",
            device.wait(Until.findObject(By.text(ATTACHMENT_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun drawer_foldersAndAccountSwitching_andUnifiedInbox() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_ALPHA)
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_BETA)
        EmailTestHarness.seedFolders(
            targetContext,
            listOf(
                EmailFolder(ACCOUNT_ALPHA, "INBOX", "INBOX"),
                EmailFolder(ACCOUNT_ALPHA, "Sent", "Sent"),
                EmailFolder(ACCOUNT_ALPHA, "Archive", "Archive"),
                EmailFolder(ACCOUNT_ALPHA, "Work", "Work", parentFullName = null, holdsMessages = false),
                EmailFolder(ACCOUNT_ALPHA, "Work/Projects", "Projects", parentFullName = "Work", holdsMessages = true),
            ),
        )
        EmailTestHarness.seedMessages(
            targetContext,
            listOf(
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_ALPHA,
                    uid = 201L,
                    folderName = "INBOX",
                    subject = ALPHA_INBOX_SUBJECT,
                    from = "Alpha Sender <a@example.com>",
                    body = "Alpha inbox body.",
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 400L,
                ),
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_ALPHA,
                    uid = 202L,
                    folderName = "Sent",
                    subject = ALPHA_SENT_SUBJECT,
                    from = ACCOUNT_ALPHA,
                    body = "Alpha sent body.",
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 300L,
                ),
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_ALPHA,
                    uid = 203L,
                    folderName = "Archive",
                    subject = ALPHA_ARCHIVE_SUBJECT,
                    from = "Archivist <arch@example.com>",
                    body = "Alpha archived body.",
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 200L,
                ),
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_ALPHA,
                    uid = 204L,
                    folderName = "Work/Projects",
                    subject = ALPHA_PROJECTS_SUBJECT,
                    from = "PM <pm@example.com>",
                    body = "Alpha nested folder body.",
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 100L,
                ),
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_BETA,
                    uid = 205L,
                    folderName = "INBOX",
                    subject = BETA_INBOX_SUBJECT,
                    from = "Beta Sender <b@example.com>",
                    body = "Beta inbox body.",
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 500L,
                ),
            ),
        )

        EmailTestHarness.launchToInbox(device, targetContext, expectedTitle = EmailTestHarness.INBOX_FOLDER)
        assertNotNull(
            "initial account inbox message missing",
            device.wait(Until.findObject(By.text(ALPHA_INBOX_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "second account mail should not appear in single-account view",
            device.findObject(By.text(BETA_INBOX_SUBJECT)),
        )

        // Switch to Sent folder via drawer.
        EmailTestHarness.openDrawerItem(device, "Sent")
        assertNotNull(
            "Sent folder title never appeared",
            device.wait(Until.findObject(By.text("Sent")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Sent folder message missing",
            device.wait(Until.findObject(By.text(ALPHA_SENT_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "INBOX message leaked into Sent folder",
            device.findObject(By.text(ALPHA_INBOX_SUBJECT)),
        )

        // Switch to Archive folder via drawer.
        EmailTestHarness.openDrawerItem(device, "Archive")
        assertNotNull(
            "Archive folder title never appeared",
            device.wait(Until.findObject(By.text("Archive")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Archive folder message missing",
            device.wait(Until.findObject(By.text(ALPHA_ARCHIVE_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Switch to nested child folder Work/Projects via drawer.
        EmailTestHarness.openDrawerItem(device, "Projects")
        assertNotNull(
            "nested folder title Work/Projects never appeared",
            device.wait(Until.findObject(By.text("Work/Projects")), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "nested folder message missing",
            device.wait(Until.findObject(By.text(ALPHA_PROJECTS_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Switch to Unified Inbox (All Accounts): merges both accounts' INBOXes.
        EmailTestHarness.openDrawerItem(device, EmailTestHarness.ALL_ACCOUNTS_LABEL)
        assertNotNull(
            "Unified Inbox title never appeared after picking All Accounts",
            device.wait(
                Until.findObject(By.text(EmailTestHarness.UNIFIED_INBOX_TITLE)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Alpha inbox mail missing from Unified Inbox",
            device.wait(Until.findObject(By.text(ALPHA_INBOX_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Beta inbox mail missing from Unified Inbox",
            device.wait(Until.findObject(By.text(BETA_INBOX_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // In Unified Inbox mode, Folders and Log out are hidden in the drawer.
        EmailTestHarness.openDrawer(device)
        assertNull(
            "Folders section should be hidden in Unified Inbox mode",
            device.findObject(By.text("Folders")),
        )
        assertNull(
            "Log out should be hidden in Unified Inbox mode",
            device.findObject(By.text(EmailTestHarness.LOGOUT_LABEL)),
        )

        // Switch to second account directly from open drawer.
        val betaItem = EmailTestHarness.scrollInDrawerAndFind(device, By.text(ACCOUNT_BETA))
        assertNotNull("Beta account entry missing from drawer", betaItem)
        EmailTestHarness.clickCenter(device, betaItem!!)
        assertNotNull(
            "INBOX title missing after selecting Beta account",
            device.wait(Until.findObject(By.text(EmailTestHarness.INBOX_FOLDER)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Beta inbox mail missing after selecting Beta account",
            device.wait(Until.findObject(By.text(BETA_INBOX_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "Alpha inbox mail remained visible after switching to Beta account",
            EmailTestHarness.waitForGone(device, By.text(ALPHA_INBOX_SUBJECT)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun search_matchesQuery_showsEmptyOnMiss_clearsAndExits() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_ALPHA)
        EmailTestHarness.seedMessages(
            targetContext,
            listOf(
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_ALPHA,
                    uid = 301L,
                    subject = BUDGET_SUBJECT,
                    from = "Finance <finance@example.com>",
                    body = "Approved quarterly forecast numbers.",
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 200L,
                ),
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_ALPHA,
                    uid = 302L,
                    subject = HIKE_SUBJECT,
                    from = "Outdoors <trail@example.com>",
                    body = "Meet at the north trailhead at 7am.",
                    dateMillis = EmailTestHarness.FIXED_DATE_MILLIS + 100L,
                ),
            ),
        )

        EmailTestHarness.launchToInbox(device, targetContext, expectedTitle = EmailTestHarness.INBOX_FOLDER)
        assertNotNull(
            "Budget message missing before search",
            device.wait(Until.findObject(By.text(BUDGET_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Open search via top-bar Search icon and filter by matching term.
        EmailTestHarness.clickDesc(device, EmailTestHarness.SEARCH_DESC)
        val searchField =
            device.wait(
                Until.findObject(By.clazz(EmailTestHarness.EDIT_TEXT_CLASS)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("search EditText never opened", searchField)
        searchField!!.click()
        searchField.text = "Quarterly"

        assertNotNull(
            "matching search result missing",
            device.wait(Until.findObject(By.text(BUDGET_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "non-matching message was not filtered out by search",
            EmailTestHarness.waitForGone(device, By.text(HIKE_SUBJECT)),
        )

        // Non-matching query displays "No matching messages".
        searchField.text = "zxqv-unmatched-token"
        assertNotNull(
            "empty search state never appeared for unmatched query",
            device.wait(Until.findObject(By.text(NO_MATCHING_TEXT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Clear search query via trailing Close button -> restores both messages.
        EmailTestHarness.clickDesc(device, EmailTestHarness.CLOSE_DESC)
        assertNotNull(
            "Budget message did not return after clearing search",
            device.wait(Until.findObject(By.text(BUDGET_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Hike message did not return after clearing search",
            device.wait(Until.findObject(By.text(HIKE_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        // Exit search mode via top-bar Back icon -> INBOX title returns.
        EmailTestHarness.clickDesc(device, EmailTestHarness.BACK_DESC)
        assertNotNull(
            "INBOX title did not return after exiting search",
            device.wait(Until.findObject(By.text(EmailTestHarness.INBOX_FOLDER)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val ACCOUNT_ALPHA = "alpha.e2e@example.com"
        private const val ACCOUNT_BETA = "beta.e2e@example.com"

        private const val NO_MESSAGES_TEXT = "No messages"
        private const val PULL_TO_REFRESH_TEXT = "Pull down to refresh"
        private const val NO_MATCHING_TEXT = "No matching messages"

        private const val ALL_CHIP = "All"
        private const val UNREAD_CHIP = "Unread"
        private const val ATTACHMENTS_CHIP = "Attachments"

        private const val UNREAD_SUBJECT = "Inbox Unread Item"
        private const val ATTACHMENT_SUBJECT = "Inbox Invoice Attachment"
        private const val SNOOZED_SUBJECT = "Future Snoozed Item"

        private const val ALPHA_INBOX_SUBJECT = "Alpha Inbox Notice"
        private const val ALPHA_SENT_SUBJECT = "Alpha Sent Receipt"
        private const val ALPHA_ARCHIVE_SUBJECT = "Alpha Archived Note"
        private const val ALPHA_PROJECTS_SUBJECT = "Alpha Project Roadmap"
        private const val BETA_INBOX_SUBJECT = "Beta Account Alert"

        private const val BUDGET_SUBJECT = "Quarterly Budget Review"
        private const val HIKE_SUBJECT = "Weekend Hike Plans"
    }
}
