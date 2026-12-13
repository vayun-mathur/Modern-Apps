package com.vayunmathur.securemail.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException
import com.vayunmathur.securemail.data.MailConfig
import com.vayunmathur.securemail.data.MailFolder
import com.vayunmathur.securemail.data.MailRepository
import com.vayunmathur.securemail.data.StoredMessage
import kotlinx.coroutines.runBlocking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e (device-level, UiDevice polling — see ComprehensiveE2eTest
 * for why not compose-test): composer from the inbox, a seeded reader,
 * Settings, the Out page, and the Trash Delete-forever confirmation.
 *
 * Not covered by ComprehensiveE2eTest, which only covers onboarding
 * invalid/valid input and the seeded-identity lock gate. Getting to the
 * inbox reuses exactly that test's seeding (`MailConfig.setIdentity`): on a
 * device with no Keystore identity there is nothing to unwrap, so the app
 * proceeds past the gate; on a device where the lock does appear, these
 * tests tap Unlock and then require the inbox — a biometric prompt that
 * cannot be completed headlessly fails honestly at that wait, it is never
 * faked. The reader/trash rows are seeded through [MailRepository]'s
 * message DAO (the data-layer seam): `unencrypted = true` rows return
 * early from decrypt, so no passphrase/Keystore access is needed to read
 * them. Every asserted string is verified against src/main (Route.kt,
 * strings.xml, ComposeScreen/ReaderScreen/SettingsScreen/OutScreen/
 * InboxScreen/DeleteForeverDialog).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    private fun launch() {
        grantAll()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
    }
    private fun grantAll() {
        val ua = instrumentation.uiAutomation; val pm = targetContext.packageManager
        val info = try { pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS) } catch (e: PackageManager.NameNotFoundException) { throw AssertionError("package not installed", e) }
        for (p in info.requestedPermissions.orEmpty()) try { ua.executeShellCommand("pm grant $packageName $p").close() } catch (e: Exception) {}
        for (c in SPECIAL) try { ua.executeShellCommand(c.format(packageName)).close() } catch (e: Exception) {}
    }
    private fun waitText(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), timeout)
        assertNotNull("never appeared: $text", o); return o!!
    }
    private fun waitTextContains(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.textContains(text)), timeout)
        assertNotNull("never appeared (contains): $text", o); return o!!
    }
    private fun waitDesc(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.desc(text)), timeout)
        assertNotNull("never appeared desc: $text", o); return o!!
    }
    private fun waitAny(vararg texts: String, timeout: Long = TIMEOUT_MS): String {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }
    private fun clickText(text: String) {
        val o = waitText(text)
        val clickable = device.wait(Until.findObject(By.clickable(true).hasDescendant(By.text(text))), 3000)
        if (clickable != null) clickable.click() else { val b = o.visibleBounds; device.click(b.centerX(), b.centerY()) }
        Thread.sleep(700)
    }
    private fun clickDesc(text: String) { waitDesc(text).click(); Thread.sleep(700) }
    private fun clickTextIfPresent(text: String, waitMs: Long = 3000): Boolean {
        val o = device.wait(Until.findObject(By.text(text)), waitMs) ?: return false
        val b = o.visibleBounds; device.click(b.centerX(), b.centerY()); Thread.sleep(700); return true
    }
    private fun fillField(index: Int, value: String) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("no edit fields", fields); assertTrue("missing field $index of ${fields!!.size}", fields.size > index)
        fields[index].click(); fields[index].setText(value); Thread.sleep(400)
    }
    private fun fillFieldIfPresent(index: Int, value: String): Boolean {
        val fields = device.findObjects(By.clazz(EDIT_TEXT)).orEmpty()
        if (fields.size <= index) return false
        fields[index].click(); fields[index].setText(value); Thread.sleep(400); return true
    }
    private fun swipeUp() { device.swipe(device.displayWidth/2, (device.displayHeight*0.75).toInt(), device.displayWidth/2, (device.displayHeight*0.35).toInt(), 20); Thread.sleep(400) }
    private fun scrollToText(text: String): UiObject2 {
        repeat(8) { device.findObject(By.text(text))?.let { return it }; swipeUp() }
        return waitText(text, 3000)
    }

    // ---- Feature-gap helpers (seeded identity, as in Comprehensive) ----

    private fun seedIdentity() = runBlocking { MailConfig(targetContext).setIdentity(SEEDED_ADDRESS, "armor", "ABCD") }
    private fun clearIdentity() = runBlocking { MailConfig(targetContext).clear() }

    /**
     * Seeds the identity the Comprehensive lock-gate test seeds, launches,
     * and requires the inbox (bottom-bar "Inbox" / empty state). If the
     * lock gate appears instead, taps Unlock once and re-requires the
     * inbox: a headless biometric prompt then fails this wait honestly.
     */
    private fun launchToInbox() {
        seedIdentity()
        launch()
        val seen = waitAny("Inbox", "SecureMail locked", "Set up SecureMail")
        if (seen == "SecureMail locked") {
            clickTextIfPresent("Unlock", 3000)
            waitAny("Inbox", "No mail yet.")
        } else {
            assertEquals("expected inbox after seeded identity, saw $seen", "Inbox", seen)
            waitAny("Inbox", "No mail yet.")
        }
    }

    private fun seededMessage(id: String, subject: String, folder: MailFolder) = StoredMessage(
        id = id,
        from = SEEDED_FROM,
        toJson = SEEDED_ADDRESS,
        dateMillis = 1_700_000_000_000L,
        messageId = id,
        blobBase64 = "",
        decryptedBody = SEEDED_BODY,
        decryptedSubject = subject,
        unencrypted = true,
        isRead = false,
        folder = folder,
    )

    @Test fun composer_openFromInbox_showsComposerFields() {
        try {
            launchToInbox()
            // InboxScreen FAB: contentDescription "Compose message" (a11y_compose_message).
            clickDesc("Compose message")
            // ComposeScreen (Route.Composer): recipient/subject/body labels + actions.
            waitText("To"); waitText("Subject"); waitText("Message")
            waitText("Send"); waitText("Discard")
            val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
            assertNotNull("composer rendered no editable fields", fields)
            assertTrue("composer should have recipient/subject/body fields", fields!!.size >= 3)
            assertEquals(packageName, device.currentPackageName)
        } finally { clearIdentity() }
    }

    @Test fun reader_seededMessage_showsReader() = runBlocking {
        val repo = MailRepository.get(targetContext)
        repo.messageDao().upsert(seededMessage(READER_ID, READER_SUBJECT, MailFolder.INBOX))
        try {
            launchToInbox()
            clickText(READER_SUBJECT)
            // ReaderScreen (Route.Reader): subject title, sender, trust line, Reply.
            waitText(READER_SUBJECT)
            waitTextContains(SEEDED_FROM)
            waitText("Not encrypted")
            waitTextContains(SEEDED_BODY)
            waitText("Reply")
            assertEquals(packageName, device.currentPackageName)
        } finally {
            repo.messageDao().delete(READER_ID)
            clearIdentity()
        }
        Unit
    }

    @Test fun settings_openFromInbox_showsAddressesAndRelay() {
        try {
            launchToInbox()
            // MailBottomBar Settings tab (library-ui "Settings").
            clickText("Settings")
            // SettingsScreen (Route.Settings): Addresses card + relay state.
            waitText("Addresses")
            waitText(SEEDED_ADDRESS)
            waitTextContains("Relay:")
            waitText("Show public key")
            waitText("Forget identity on this device")
            assertEquals(packageName, device.currentPackageName)
        } finally { clearIdentity() }
    }

    @Test fun out_openFromInbox_showsHonestEmptySections() {
        try {
            launchToInbox()
            // MailBottomBar Out tab (tab_out="Out").
            clickText("Out")
            // OutScreen (Route.Out): Drafts / Outbox / Sent sections, honest empties.
            waitText("Drafts"); waitText("No drafts.")
            waitText("Outbox"); waitText("Nothing waiting to send.")
            waitText("Sent"); waitText("Nothing sent yet.")
            // "Retry all" (out_retry_all) only renders with a non-empty outbox.
            assertNull(
                "Retry all must not render for an empty outbox",
                device.wait(Until.findObject(By.text("Retry all")), 3000),
            )
            assertEquals(packageName, device.currentPackageName)
        } finally { clearIdentity() }
    }

    @Test fun deleteForever_trashSelection_showsDialogAndCancelKeepsMessage() = runBlocking {
        val repo = MailRepository.get(targetContext)
        repo.messageDao().upsert(seededMessage(TRASH_ID, TRASH_SUBJECT, MailFolder.TRASH))
        try {
            launchToInbox()
            // MailBottomBar Trash tab (tab_trash="Trash").
            clickText("Trash")
            waitText(TRASH_SUBJECT)
            // Long-press starts multi-select (InboxScreen SelectionBar), then
            // its delete-forever action pushes Route.DeleteForeverDialog.
            waitText(TRASH_SUBJECT).longClick(); Thread.sleep(700)
            waitText("1 selected")
            clickDesc("Delete selected forever")
            // DeleteForeverDialog: inbox_delete_forever_title + permanent body.
            waitText("Delete forever?")
            waitTextContains("will be permanently deleted")
            clickText("Cancel")
            assertNull(
                "dialog did not dismiss on Cancel",
                device.wait(Until.findObject(By.text("Delete forever?")), 3000),
            )
            // Effect of cancelling: the seeded Trash row is still there.
            assertNotNull(repo.messageDao().get(TRASH_ID))
            assertEquals(packageName, device.currentPackageName)
        } finally {
            repo.messageDao().delete(TRASH_ID)
            clearIdentity()
        }
        Unit
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"
        val SPECIAL = arrayOf("appops set %s SCHEDULE_EXACT_ALARM allow", "appops set %s USE_FULL_SCREEN_INTENT allow")
        const val SEEDED_ADDRESS = "e2e@maemail.org"
        const val SEEDED_FROM = "alice@example.org"
        const val SEEDED_BODY = "E2E reader body"
        const val READER_ID = "e2e-reader-1"
        const val READER_SUBJECT = "E2E Reader Subject"
        const val TRASH_ID = "e2e-trash-1"
        const val TRASH_SUBJECT = "E2E Trash Subject"
    }
}
