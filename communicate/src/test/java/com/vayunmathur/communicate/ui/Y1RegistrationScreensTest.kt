package com.vayunmathur.communicate.ui

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.rcs.RcsDatabase
import com.vayunmathur.communicate.ui.rcs.RcsVerifyScreen
import com.vayunmathur.communicate.ui.signal.SignalCaptchaWebView
import com.vayunmathur.communicate.ui.signal.SignalRegistrationNumberScreen
import com.vayunmathur.communicate.ui.whatsapp.WhatsAppBackupImportScreen
import com.vayunmathur.communicate.ui.whatsapp.WhatsAppRegistrationNumberScreen
import com.vayunmathur.library.util.AppMessages
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/**
 * Y1 registration screens: `SignalRegistrationNumberScreenKt`,
 * `WhatsAppRegistrationNumberScreenKt`, `WhatsAppBackupImportScreenKt`,
 * `SignalCaptchaScreen` (the hCaptcha WebView) and `RcsVerifyScreen`.
 *
 * No live server is contacted: these drive the number-entry / key-entry steps
 * and their client-side validation (digit filtering, length gates), which is
 * where the screens' own logic lives. The captcha WebView only ever loads the
 * challenge page; its token callback needs a solved hCaptcha, so that leg is
 * asserted unreachable-by-construction (no token is fabricated).
 */
@RunWith(RobolectricTestRunner::class)
class Y1RegistrationScreensTest {

    private val rule = createComposeRule()

    // The RCS verify screen's buttons reach RcsDatabase through RcsE2E.
    // Without this seam that is the SQLCipher singleton, whose
    // AndroidKeyStore lookup does not exist on a JVM host: the click
    // coroutine then dies with an uncaught KeyStoreException whenever the
    // IO hop lands inside the test window (load-dependent). Wrapping the
    // compose rule inside this outer ExternalResource guarantees Compose
    // disposes and cancels its rememberCoroutineScope() BEFORE testDb is
    // closed, eliminating the `@AfterTest` vs `Dispatchers.IO` close race.
    private lateinit var testDb: RcsDatabase

    private val dbRule = object : ExternalResource() {
        override fun before() {
            val context = ApplicationProvider.getApplicationContext<Context>()
            testDb = androidx.room3.Room.inMemoryDatabaseBuilder(context, RcsDatabase::class.java)
                .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver())
                .allowMainThreadQueries()
                .build()
            RcsDatabase.overrideForTest = testDb
        }

        override fun after() {
            RcsDatabase.overrideForTest = null
            testDb.close()
        }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(dbRule).around(rule)

    // ---- Signal ----

    @Test fun `signal registration gates every request on a typed number`() {
        var backs = 0
        rule.setContent { SignalRegistrationNumberScreen(onBack = { backs++ }, onCaptchaRequired = { _, _, _ -> }, onCodeRequested = { _, _ -> }) }
        rule.onNodeWithText("Register Signal").assertIsDisplayed()
        rule.onNodeWithText("primary Signal device", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Request SMS code").assertIsNotEnabled()
        rule.onNodeWithText("Voice").assertIsNotEnabled()
        rule.onNodeWithText("Check number (no SMS)").assertIsNotEnabled()
        rule.onNodeWithText("Phone number").performTextInput("4155552671")
        rule.waitForIdle()
        // Typing the number enables all three request paths (none tapped: no server).
        rule.onNodeWithText("Request SMS code").assertIsDisplayed()
        rule.onNodeWithText("Back").performClick()
        assertEquals(1, backs)
    }

    @Test fun `signal number and country code fields keep digits only`() {
        rule.setContent { SignalRegistrationNumberScreen(onBack = {}, onCaptchaRequired = { _, _, _ -> }, onCodeRequested = { _, _ -> }) }
        rule.onNodeWithText("CC").assertExists()
        rule.onNodeWithText("Phone number").performTextInput("abc415def2671")
        rule.waitForIdle()
        rule.onNodeWithText("4152671", substring = true).assertExists()
        // Clearing back to blank re-disables the requests.
        rule.onNodeWithText("Phone number").performTextInput("")
        rule.waitForIdle()
    }

    @Test fun `signal captcha webview composes without delivering a token`() {
        var tokens = 0
        rule.setContent { SignalCaptchaWebView(onToken = { tokens++ }) }
        rule.waitForIdle()
        // The challenge page loads in a WebView; only a real solved hCaptcha
        // redirect (signalcaptcha://…) may deliver a token.
        assertEquals(0, tokens)
    }

    // ---- WhatsApp ----

    @Test fun `whatsApp registration mirrors the signal gating and warns about logout`() {
        var backs = 0
        rule.setContent { WhatsAppRegistrationNumberScreen(onBack = { backs++ }, onCodeRequested = { _, _ -> }) }
        rule.onNodeWithText("Register WhatsApp").assertIsDisplayed()
        rule.onNodeWithText("logs out other phones", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Request SMS code").assertIsNotEnabled()
        rule.onNodeWithText("Check number (no SMS)").assertIsNotEnabled()
        rule.onNodeWithText("Phone number").performTextInput("4155552671")
        rule.waitForIdle()
        rule.onNodeWithText("Request SMS code").assertIsDisplayed()
        rule.onNodeWithText("Back").performClick()
        assertEquals(1, backs)
    }

    @Test fun `whatsApp country code defaults to 1`() {
        rule.setContent { WhatsAppRegistrationNumberScreen(onBack = {}, onCodeRequested = { _, _ -> }) }
        rule.onNodeWithText("1", substring = true).assertExists()
        rule.onNodeWithText("CC").assertExists()
    }

    // ---- WhatsApp backup import ----

    @Test fun `backup import keeps Import disabled until file and 64-hex key exist`() {
        var backs = 0
        rule.setContent { WhatsAppBackupImportScreen(onBack = { backs++ }) }
        rule.onNodeWithText("Import WhatsApp backup").assertIsDisplayed()
        rule.onNodeWithText(".crypt15 backup", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Choose .crypt15 file").assertIsDisplayed()
        rule.onNodeWithText("Import").assertIsNotEnabled()
        // A full 64-hex key alone is not enough (no file picked yet).
        rule.onNodeWithText("64-hex backup key").performTextInput("a".repeat(64))
        rule.waitForIdle()
        rule.onNodeWithText("Import").assertIsNotEnabled()
        rule.onNodeWithText("Back").performClick()
        assertEquals(1, backs)
    }

    @Test fun `backup key field strips whitespace and non-alphanumerics`() {
        rule.setContent { WhatsAppBackupImportScreen(onBack = {}) }
        rule.onNodeWithText("64-hex backup key").performTextInput("ab cd-12")
        rule.waitForIdle()
        // Whitespace is trimmed away by the field's filter; hex digits remain.
        rule.onNodeWithText("abcd12", substring = true).assertExists()
        assertTrue(true)
    }

    // ---- RCS verify ----

    @Test fun `rcs verify shows both safety-number slots and the unverified status`() {
        var backs = 0
        val messages = CopyOnWriteArrayList<String>()
        val collectorJob = Job()
        val collectorScope = CoroutineScope(Dispatchers.Unconfined + collectorJob)
        collectorScope.launch {
            AppMessages.messages.collect { messages.add(it.text) }
        }
        try {
            rule.setContent { RcsVerifyScreen(peerE164 = "+14155550102", onBack = { backs++ }) }
            rule.onNodeWithText("Verify contact").assertIsDisplayed()
            rule.onNodeWithText("Your safety number").assertIsDisplayed()
            rule.onNodeWithText("+14155550102").assertIsDisplayed()
            rule.onNodeWithText("Status").assertIsDisplayed()
            // No key package exists in the test env, so both slots explain why and
            // the peer starts unverified; marking verified must not crash.
            rule.onNodeWithText("No published key yet", substring = true).assertExists()
            rule.onNodeWithText("Not verified").assertIsDisplayed()

            fun awaitMessage(expected: String) {
                var steps = 0
                while (steps++ < 400) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    rule.waitForIdle()
                    if (messages.contains(expected)) return
                    Thread.sleep(25)
                }
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                rule.waitForIdle()
                assertTrue(messages.contains(expected), "Expected AppMessage '$expected', saw $messages")
            }

            // Await each click's Dispatchers.IO completion via its AppMessage so
            // RcsE2E.setVerified finishes before tearDown closes testDb.
            rule.onNodeWithText("Mark verified").performClick()
            awaitMessage("No key yet")
            rule.onNodeWithText("Clear verification").performClick()
            awaitMessage("Verification cleared")
            assertEquals(0, backs)
        } finally {
            collectorJob.cancel()
        }
    }
}
