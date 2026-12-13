package com.vayunmathur.email.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.email.data.EmailAccount
import com.vayunmathur.email.data.EmailMessage
import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.email.data.EmailSettings
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Feature-gap effect tests for Email. [EmailOutboxEffectTest] already
 * covers compose-to-Outbox against a dead-localhost account and
 * [EmailAddAccountTest] / [EmailAddAccountEffectTest] cover the Gmail
 * preset form; this class adds the journeys they do not assert:
 * composer drafts autosaving into Drafts, opening a seeded thread,
 * searching seeded mail, the Settings remote-images switch, and the
 * Yahoo preset form (a non-Gmail preset navigation).
 *
 * Seeding reuses the dead-localhost account pattern from
 * [EmailOutboxEffectTest]; the seeded thread row is inserted straight
 * into the message store under INBOX, which is what the unified inbox
 * and its search query. The composer has no explicit save-draft
 * button: [com.vayunmathur.email.ui.ComposerScreen] autosaves through
 * `EmailDraftActions` after an 800 ms debounce, so the draft test
 * types, waits for that save, leaves, and asserts the Drafts row.
 *
 * Asserted labels are the app's own strings (see
 * `res/values/strings.xml`): "Compose", "To", "Subject", "Body",
 * "Drafts", "Unified Inbox", "Settings", "Load remote images",
 * "Add Account", "Choose your email provider", "Yahoo Mail",
 * "Email address", "App password", "Test connection & save".
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class FeatureGapE2eTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName

    @Test
    fun a_composeDraft_autosavesAndShowsInDrafts() {
        grantAll()
        seedDeadAccount()
        launchInbox()

        val compose = device.wait(Until.findObject(By.desc(ADD_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("compose FAB never appeared in the inbox", compose)
        compose!!.click()
        assertNotNull(
            "composer never opened",
            device.wait(Until.findObject(By.text(COMPOSE_TITLE)), CONTENT_TIMEOUT_MS),
        )
        fillField(TO_LABEL, "draft@example.com")
        fillField(SUBJECT_LABEL, DRAFT_SUBJECT)
        fillField(BODY_LABEL, "drafted by the feature-gap test")

        // No save button exists: the composer autosaves debounced.
        Thread.sleep(AUTOSAVE_WAIT_MS)
        device.pressBack()

        openDrawerItem(DRAFTS_LABEL)
        assertNotNull(
            "Drafts screen never opened",
            device.wait(Until.findObject(By.text(DRAFTS_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "autosaved draft subject never appeared in Drafts",
            device.wait(Until.findObject(By.text(DRAFT_SUBJECT)), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "Drafts claimed to be empty while the draft row shows",
            device.findObject(By.text(NO_DRAFTS_TEXT)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun b_seededThread_openShowsBody() {
        grantAll()
        seedDeadAccount()
        seedThreadMessage()
        launchInbox()

        val row = device.wait(Until.findObject(By.text(SEEDED_SUBJECT)), CONTENT_TIMEOUT_MS)
        assertNotNull("seeded subject never appeared in the inbox", row)
        clickCenter(row!!)

        assertNotNull(
            "seeded thread body never rendered",
            device.wait(Until.findObject(By.textContains(SEEDED_BODY_MARKER)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun c_searchSeededMail_findsSeededSubject() {
        grantAll()
        seedDeadAccount()
        seedThreadMessage()
        launchInbox()
        assertNotNull(
            "seeded subject never appeared before searching",
            device.wait(Until.findObject(By.text(SEEDED_SUBJECT)), CONTENT_TIMEOUT_MS),
        )

        // The search action is the top bar's right-hand icon button.
        clickTopBarAction()
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("search field never opened", field)
        field!!.click()
        field.setText(SEARCH_QUERY)

        assertNotNull(
            "seeded subject never appeared as a search result",
            device.wait(Until.findObject(By.text(SEEDED_SUBJECT)), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "search reported no matches while the seeded result shows",
            device.findObject(By.text(NO_MATCHING_TEXT)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun d_settings_loadRemoteImagesTogglePersists() {
        grantAll()
        seedDeadAccount()
        launchInbox()

        openDrawerItem(SETTINGS_LABEL)
        assertNotNull(
            "Settings never opened from the drawer",
            device.wait(Until.findObject(By.text(LOAD_IMAGES_LABEL)), CONTENT_TIMEOUT_MS),
        )

        val settings = EmailSettings.get(targetContext)
        val before = settings.loadRemoteImages.value
        clickText(LOAD_IMAGES_LABEL)
        assertTrue(
            "Load remote images choice was not persisted by the Settings switch",
            waitForSetting(settings, expected = !before),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun e_addAccount_yahooPreset_showsPasswordForm() {
        grantAll()
        seedDeadAccount()
        launchInbox()

        openDrawerItem(ADD_ACCOUNT_LABEL)
        assertNotNull(
            "provider picker never appeared",
            device.wait(Until.findObject(By.text(PROVIDER_PICKER_TITLE)), CONTENT_TIMEOUT_MS),
        )
        clickText(YAHOO_PRESET)

        // The Yahoo preset lands on its app-password form.
        assertNotNull(
            "Yahoo preset form title never appeared",
            device.wait(Until.findObject(By.text(YAHOO_PRESET)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "preset form email field never appeared",
            device.wait(Until.findObject(By.text(EMAIL_FIELD_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "preset form app-password field never appeared",
            device.wait(Until.findObject(By.text(APP_PASSWORD_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "preset form save action never appeared",
            device.wait(Until.findObject(By.text(SAVE_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "preset app-password help link never appeared",
            device.wait(Until.findObject(By.text(YAHOO_HELP_TEXT)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Seeding (dead-account pattern from EmailOutboxEffectTest)
    // ------------------------------------------------------------------

    private fun seedDeadAccount() {
        runBlocking {
            val repo = EmailRepository.get(targetContext)
            if (repo.accounts.getAccountByEmail(ACCOUNT_EMAIL) == null) {
                repo.accounts.insertAccount(
                    EmailAccount(
                        email = ACCOUNT_EMAIL,
                        provider = "custom",
                        imapHost = "127.0.0.1",
                        imapPort = 10993,
                        imapUseSsl = false,
                        smtpHost = "127.0.0.1",
                        smtpPort = 11025,
                        smtpUseSsl = false,
                        authType = "password",
                    ),
                )
            }
        }
    }

    private fun seedThreadMessage() {
        runBlocking {
            EmailRepository.get(targetContext).messages.insertMessages(
                listOf(
                    EmailMessage(
                        accountEmail = ACCOUNT_EMAIL,
                        folderName = INBOX_FOLDER,
                        id = SEEDED_UID,
                        threadId = SEEDED_THREAD_ID,
                        subject = SEEDED_SUBJECT,
                        from = SEEDED_FROM,
                        to = ACCOUNT_EMAIL,
                        date = SEEDED_DATE,
                        dateMillis = SEEDED_DATE_MILLIS,
                        body = SEEDED_BODY,
                        peekContent = SEEDED_BODY_MARKER,
                    ),
                ),
            )
        }
    }

    // ------------------------------------------------------------------
    // Navigation helpers
    // ------------------------------------------------------------------

    private fun launchInbox() {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "inbox never opened past the seeded account",
            device.wait(Until.findObject(By.text(INBOX_TITLE)), CONTENT_TIMEOUT_MS),
        )
    }

    /** Opens the navigation drawer and taps its [label] item. */
    private fun openDrawerItem(label: String) {
        val menu = device.wait(Until.findObject(By.desc(MENU_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("drawer menu never appeared in the inbox", menu)
        menu!!.click()
        clickText(label)
    }

    /** Taps the rightmost small clickable in the top app bar. */
    private fun clickTopBarAction() {
        val candidates = device.findObjects(By.clickable(true)).orEmpty()
            .filter {
                it.visibleBounds.top < TOP_BAR_MAX_TOP_PX &&
                    it.visibleBounds.width() in 1..TOP_BAR_ICON_MAX_PX
            }
            .sortedByDescending { it.visibleBounds.right }
        assertTrue("no top-bar action found", candidates.isNotEmpty())
        clickCenter(candidates.first())
        Thread.sleep(SETTLE_MS)
    }

    /** Taps the labelled field, then types into the focused EditText. */
    private fun fillField(label: String, value: String) {
        val labelled = device.wait(Until.findObject(By.text(label)), CONTENT_TIMEOUT_MS)
        assertNotNull("composer field '$label' never appeared", labelled)
        labelled!!.click()
        val focused = device.wait(Until.findObject(By.focused(true)), CONTENT_TIMEOUT_MS)
        assertNotNull("composer field '$label' never took focus", focused)
        focused!!.text = value
    }

    private fun clickText(text: String) {
        val obj = device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        clickCenter(obj!!)
    }

    private fun waitForSetting(settings: EmailSettings, expected: Boolean): Boolean {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (settings.loadRemoteImages.value == expected) return true
            Thread.sleep(POLL_MS)
        }
        return false
    }

    private fun clickCenter(obj: UiObject2) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
    }

    private fun grantAll() {
        val uiAutomation: UiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info = try {
            pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 20_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val SETTLE_MS = 600L
        private const val POLL_MS = 250L
        private const val AUTOSAVE_WAIT_MS = 3_000L
        private const val TOP_BAR_MAX_TOP_PX = 300
        private const val TOP_BAR_ICON_MAX_PX = 200

        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val ACCOUNT_EMAIL = "gapfx@example.com"
        private const val INBOX_FOLDER = "INBOX"

        private const val INBOX_TITLE = "Unified Inbox"
        private const val COMPOSE_TITLE = "Compose"
        private const val TO_LABEL = "To"
        private const val SUBJECT_LABEL = "Subject"
        private const val BODY_LABEL = "Body"
        private const val DRAFTS_LABEL = "Drafts"
        private const val NO_DRAFTS_TEXT = "No drafts"
        private const val NO_MATCHING_TEXT = "No matching messages"
        private const val SETTINGS_LABEL = "Settings"
        private const val LOAD_IMAGES_LABEL = "Load remote images"
        private const val ADD_ACCOUNT_LABEL = "Add Account"
        private const val PROVIDER_PICKER_TITLE = "Choose your email provider"
        private const val YAHOO_PRESET = "Yahoo Mail"
        private const val EMAIL_FIELD_LABEL = "Email address"
        private const val APP_PASSWORD_LABEL = "App password"
        private const val SAVE_BUTTON = "Test connection & save"
        private const val YAHOO_HELP_TEXT = "Open Yahoo Mail app-password help"

        private const val ADD_DESC = "Add"
        private const val MENU_DESC = "Menu"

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

        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
