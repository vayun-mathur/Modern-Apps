package com.vayunmathur.email.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.email.data.EmailSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Core feature-gap E2E journeys for Email:
 * - Composer draft autosave (debounced 800 ms) into Drafts
 * - Opening a seeded thread and verifying its body renders
 * - Searching seeded mail via the scaffold search action (`By.desc("Search")`)
 * - Settings remote-images switch persistence
 * - Opening the Yahoo Mail preset form from the navigation drawer
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class FeatureGapE2eTest {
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
    fun a_composeDraft_autosavesAndShowsInDrafts() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        EmailTestHarness.launchToInbox(device, targetContext, expectedTitle = EmailTestHarness.INBOX_FOLDER)

        EmailTestHarness.clickDesc(device, EmailTestHarness.ADD_DESC)
        assertNotNull(
            "composer never opened",
            device.wait(Until.findObject(By.text(EmailTestHarness.COMPOSE_TITLE)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        EmailTestHarness.fillLabeledField(device, TO_LABEL, "draft@example.com")
        EmailTestHarness.fillLabeledField(device, SUBJECT_LABEL, DRAFT_SUBJECT)
        EmailTestHarness.fillComposerBody(device, "drafted by the feature-gap test")

        // Wait deterministically for the 800 ms debounced autosave to land in Room.
        assertTrue(
            "autosaved draft never persisted to Room",
            EmailTestHarness.waitUntil {
                runBlocking {
                    EmailRepository
                        .get(targetContext)
                        .outbox
                        .getDraftsFlow()
                        .first()
                        .any { it.subject == DRAFT_SUBJECT }
                }
            },
        )
        EmailTestHarness.clickDesc(device, EmailTestHarness.BACK_DESC)
        assertNotNull(
            "inbox did not return after backing out of composer",
            device.wait(Until.findObject(By.text(EmailTestHarness.INBOX_FOLDER)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        EmailTestHarness.openDrawerItem(device, EmailTestHarness.DRAFTS_LABEL)
        assertNotNull(
            "Drafts screen never opened",
            EmailTestHarness.findFresh(device, By.text(EmailTestHarness.DRAFTS_LABEL)),
        )
        assertNotNull(
            "autosaved draft subject never appeared in Drafts",
            EmailTestHarness.findFresh(device, By.text(DRAFT_SUBJECT)),
        )
        assertNull(
            "Drafts claimed to be empty while the draft row shows",
            device.findObject(By.text(NO_DRAFTS_TEXT)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun b_seededThread_openShowsBody() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        seedThreadMessage()
        EmailTestHarness.launchToInbox(device, targetContext, expectedTitle = EmailTestHarness.INBOX_FOLDER)

        val row = device.wait(Until.findObject(By.text(SEEDED_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("seeded subject never appeared in the inbox", row)
        EmailTestHarness.clickCenter(device, row!!)

        assertNotNull(
            "seeded thread body never rendered",
            device.wait(Until.findObject(By.textContains(SEEDED_BODY_MARKER)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun c_searchSeededMail_findsSeededSubject() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        seedThreadMessage()
        EmailTestHarness.launchToInbox(device, targetContext, expectedTitle = EmailTestHarness.INBOX_FOLDER)
        assertNotNull(
            "seeded subject never appeared before searching",
            device.wait(Until.findObject(By.text(SEEDED_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        EmailTestHarness.clickDesc(device, EmailTestHarness.SEARCH_DESC)
        val field =
            device.wait(
                Until.findObject(By.clazz(EmailTestHarness.EDIT_TEXT_CLASS)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("search field never opened", field)
        field!!.click()
        field.text = SEARCH_QUERY

        assertNotNull(
            "seeded subject never appeared as a search result",
            device.wait(Until.findObject(By.text(SEEDED_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "search reported no matches while the seeded result shows",
            device.findObject(By.text(NO_MATCHING_TEXT)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun d_settings_loadRemoteImagesTogglePersists() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        EmailTestHarness.launchToInbox(device, targetContext, expectedTitle = EmailTestHarness.INBOX_FOLDER)

        EmailTestHarness.openDrawerItem(device, EmailTestHarness.SETTINGS_LABEL)
        assertNotNull(
            "Settings never opened from the drawer",
            device.wait(Until.findObject(By.text(LOAD_IMAGES_LABEL)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )

        val settings = EmailSettings.get(targetContext)
        val before = settings.loadRemoteImages.value
        EmailTestHarness.clickText(device, LOAD_IMAGES_LABEL)
        assertTrue(
            "Load remote images choice was not persisted by the Settings switch",
            EmailTestHarness.waitUntil { settings.loadRemoteImages.value == !before },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun e_addAccount_yahooPreset_showsPasswordForm() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        EmailTestHarness.launchToInbox(device, targetContext, expectedTitle = EmailTestHarness.INBOX_FOLDER)

        EmailTestHarness.openDrawerItem(device, EmailTestHarness.ADD_ACCOUNT_TITLE)
        assertNotNull(
            "provider picker never appeared",
            device.wait(
                Until.findObject(By.text(EmailTestHarness.PROVIDER_PICKER_TITLE)),
                EmailTestHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        val yahooRow = EmailTestHarness.scrollToAndFind(device, By.text(YAHOO_PRESET))
        assertNotNull("Yahoo preset missing", yahooRow)
        EmailTestHarness.clickCenter(device, yahooRow!!)

        assertNotNull(
            "Yahoo preset form title never appeared",
            device.wait(Until.findObject(By.text(YAHOO_PRESET)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "preset form email field never appeared",
            device.wait(Until.findObject(By.text(EMAIL_FIELD_LABEL)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "preset form app-password field never appeared",
            device.wait(Until.findObject(By.text(APP_PASSWORD_LABEL)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "preset form save action never appeared",
            device.wait(Until.findObject(By.text(SAVE_BUTTON)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "preset app-password help link never appeared",
            EmailTestHarness.scrollToAndFind(device, By.text(YAHOO_HELP_TEXT)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun seedThreadMessage() {
        EmailTestHarness.seedMessages(
            targetContext,
            listOf(
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_EMAIL,
                    uid = SEEDED_UID,
                    threadId = SEEDED_THREAD_ID,
                    subject = SEEDED_SUBJECT,
                    from = SEEDED_FROM,
                    body = SEEDED_BODY,
                    date = SEEDED_DATE,
                    dateMillis = SEEDED_DATE_MILLIS,
                ),
            ),
        )
    }

    private companion object {
        private const val ACCOUNT_EMAIL = "gapfx@example.com"
        private const val TO_LABEL = "To"
        private const val SUBJECT_LABEL = "Subject"
        private const val NO_DRAFTS_TEXT = "No drafts"
        private const val NO_MATCHING_TEXT = "No matching messages"
        private const val LOAD_IMAGES_LABEL = "Load remote images"
        private const val YAHOO_PRESET = "Yahoo Mail"
        private const val EMAIL_FIELD_LABEL = "Email address"
        private const val APP_PASSWORD_LABEL = "App password"
        private const val SAVE_BUTTON = "Test connection & save"
        private const val YAHOO_HELP_TEXT = "Open Yahoo Mail app-password help"

        private const val DRAFT_SUBJECT = "Gap Draft Subject Alpha"
        private const val SEEDED_SUBJECT = "Gap Seeded Subject Alpha"
        private const val SEARCH_QUERY = "Gap Seeded"
        private const val SEEDED_BODY_MARKER = "Gap seeded body marker"
        private const val SEEDED_BODY = "Gap seeded body marker for thread reading."
        private const val SEEDED_FROM = "Gap Sender <gap.sender@example.com>"
        private const val SEEDED_DATE = "2026-12-12"
        private const val SEEDED_DATE_MILLIS = 1_796_000_000_000L
        private const val SEEDED_UID = 900_101L
        private const val SEEDED_THREAD_ID = "gap-thread-1"
    }
}
