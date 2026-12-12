package com.vayunmathur.email.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.email.data.EmailAccount
import com.vayunmathur.email.data.EmailRepository
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect test for Email: composing against the dead-localhost account (the
 * EmailOutboxTest seeding pattern) must fail the direct send, land in the
 * outbox, and show there as a UI row behind the drawer badge — then deleting
 * the queued row in the Outbox screen must remove it from UI and store.
 * The outbox is asserted on screen, not only in Room.
 */
@RunWith(AndroidJUnit4::class)
class EmailOutboxEffectTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val subject = "E2EFX queued ${System.currentTimeMillis() % 100000}"

    @After
    fun cleanup() {
        runBlocking {
            val repo = EmailRepository.get(targetContext)
            repo.outbox.getOutbox()
                .filter { it.subject == subject }
                .forEach { repo.outbox.deleteOutboxEntry(it) }
        }
    }

    @Test
    fun composeAgainstDeadAccount_queuesAndShowsInOutboxUi_thenDeleteRemovesIt() {
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        seedDeadAccount()
        launchInbox()

        // Compose through the UI: FAB -> Compose, fill To/Subject/Body, send.
        val compose = device.wait(Until.findObject(By.desc(ADD_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("compose FAB never appeared in the inbox", compose)
        compose!!.click()
        assertNotNull(
            "composer never opened",
            device.wait(Until.findObject(By.text(COMPOSE_TITLE)), CONTENT_TIMEOUT_MS),
        )
        fillField(TO_LABEL, "queue@example.com")
        fillField(SUBJECT_LABEL, subject)
        fillField(BODY_LABEL, "queued by the effect test")
        val send = device.wait(Until.findObject(By.desc(SEND_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("send action never appeared in the composer", send)
        send!!.click()

        // The dead host fails the direct send; the composer returns to the
        // inbox and the entry is queued (the send path's outbox fallback).
        assertNotNull(
            "inbox never returned after the failed send",
            device.wait(Until.findObject(By.text(INBOX_TITLE)), CONTENT_TIMEOUT_MS),
        )
        runBlocking {
            assertTrue(
                "failed send was not queued in the outbox store",
                EmailRepository.get(targetContext).outbox.getOutbox().any { it.subject == subject },
            )
        }

        // Outbox UI effect: the drawer badge names the queue, and the Outbox
        // screen lists the composed subject as a row.
        val menu = device.wait(Until.findObject(By.desc(MENU_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("drawer menu never appeared in the inbox", menu)
        menu!!.click()
        val badge = device.wait(Until.findObject(By.textStartsWith(OUTBOX_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("outbox badge/row never appeared in the drawer", badge)
        badge!!.click()
        assertNotNull(
            "queued mail never appeared as an Outbox row",
            device.wait(Until.findObject(By.text(subject)), CONTENT_TIMEOUT_MS),
        )

        // Delete the queued mail from the Outbox UI; UI and store must agree.
        val delete = device.wait(Until.findObject(By.desc(DELETE_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("outbox row delete affordance never appeared", delete)
        delete!!.click()
        assertNull(
            "deleted mail still shows as an Outbox row",
            device.wait(Until.findObject(By.text(subject)), GATE_TIMEOUT_MS),
        )
        runBlocking {
            assertFalse(
                "deleted mail still in the outbox store",
                EmailRepository.get(targetContext).outbox.getOutbox().any { it.subject == subject },
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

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
            // Start from a known queue: drop leftovers from earlier runs.
            repo.outbox.getOutbox()
                .filter { it.subject == subject }
                .forEach { repo.outbox.deleteOutboxEntry(it) }
        }
    }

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

    /** Taps the labelled field, then types into the focused EditText. */
    private fun fillField(label: String, value: String) {
        val labelled = device.wait(Until.findObject(By.text(label)), CONTENT_TIMEOUT_MS)
        assertNotNull("composer field '$label' never appeared", labelled)
        labelled!!.click()
        val focused = device.wait(Until.findObject(By.focused(true)), CONTENT_TIMEOUT_MS)
        assertNotNull("composer field '$label' never took focus", focused)
        focused!!.text = value
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission: nothing to do.
            } catch (ignored: IOException) {
                // Shell pipe failed: the content assertions below report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: the gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed: the gate assertion below reports it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 20_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val ACCOUNT_EMAIL = "e2efx@example.com"
        private const val INBOX_TITLE = "Unified Inbox"
        private const val COMPOSE_TITLE = "Compose"
        private const val OUTBOX_LABEL = "Outbox"
        private const val TO_LABEL = "To"
        private const val SUBJECT_LABEL = "Subject"
        private const val BODY_LABEL = "Body"
        private const val ADD_DESC = "Add"
        private const val SEND_DESC = "Send"
        private const val MENU_DESC = "Menu"
        private const val DELETE_DESC = "Delete"
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
