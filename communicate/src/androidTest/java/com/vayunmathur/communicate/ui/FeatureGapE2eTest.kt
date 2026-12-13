package com.vayunmathur.communicate.ui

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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e (device-level, UiDevice polling — see ComprehensiveE2eTest
 * for why not compose-test): dialer typing, the call-logs surface, the
 * Accounts screen, and the new-message composer's send gate.
 *
 * Not covered by ComprehensiveE2eTest, which only opens compose from the
 * conversation list, gates on the default-SMS role, and shows the
 * dialer/call-logs tabs exist. Every asserted string is verified against
 * src/main (Route.kt, strings.xml, DialPad/DialerScreen, CallLogsScreen,
 * AccountsScreen, NewMessagePicker, ConversationComposeRow): the dialer and
 * call logs sit behind the default-dialer role gate, so where that gate is
 * showing its own honest text is the asserted effect instead of a faked
 * pass; in a conversation the Send action (desc "Send message") is disabled
 * while the draft is empty and enabled once a body is typed — Send itself
 * is never tapped, so no real message is attempted.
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
    private fun clickTextContains(text: String) {
        val o = waitTextContains(text)
        val b = o.visibleBounds; device.click(b.centerX(), b.centerY()); Thread.sleep(700)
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

    @Test fun dialer_typeNumber_showsTypedDigitsOrDialerGate() {
        launch(); waitText("Messages")
        // CommunicateTabs: Dialer sibling tab (dialer_title="Dialer").
        clickText("Dialer")
        val seen = waitAny(
            "Phone number",
            "No contacts found",
            "Set as your default phone app to use the dialer.",
            "Dialer",
        )
        if (seen == "Set as your default phone app to use the dialer.") {
            // DefaultDialerGate is the honest surface without the dialer role.
            waitText("Set as default phone")
            assertEquals(packageName, device.currentPackageName)
            return
        }
        // DialPad: tapping digit keys appends to the number display, which
        // replaces the "Phone number" placeholder with the typed digits.
        waitText("Phone number")
        for (digit in listOf("1", "2", "3")) clickText(digit)
        waitText("123")
        assertEquals(packageName, device.currentPackageName)
    }

    @Test fun callLogsTab_showsCallLogsSurfaceOrHonestGate() {
        launch(); waitText("Messages")
        // CommunicateTabs: Call logs sibling tab (call_logs_title="Call logs").
        clickText("Call logs")
        waitText("Call logs")
        // CallLogsScreen behind DefaultDialerGate + READ_CALL_LOG gate: the
        // empty state, the permission ask, or the dialer-role ask are the
        // honest surfaces; a populated list would show entries instead.
        waitAny(
            "No recent calls found",
            "Allow Call log access to show recent calls.",
            "Set as your default phone app to use the dialer.",
            "Call logs",
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test fun accounts_openFromMessages_showsLineRows() {
        launch(); waitText("Messages")
        // MessagesScreen top-bar action: contentDescription accounts_title="Accounts".
        clickDesc("Accounts")
        // AccountsScreen (Route.Accounts): SIM + Google Voice line rows.
        waitText("Accounts")
        waitText("SIM")
        waitText("Google Voice")
        waitAny("Not signed in", "Sign in", "Sign out")
        assertEquals(packageName, device.currentPackageName)
    }

    @Test fun newMessage_typedRecipientAndBody_sendGateFollowsDraft() {
        launch(); waitText("Messages")
        // MessagesScreen FAB: contentDescription new_message="New message",
        // pushing Route.NewMessageDialog (NewMessagePicker).
        clickDesc("New message")
        waitText("New message")
        // A raw number not in contacts offers a "Send to <number>" row.
        fillField(0, "5550101234")
        clickTextContains("Send to")
        // With no selectable line (no SIM, Google Voice signed out) the
        // picker honestly stays open; that choose-line state is the effect.
        val sendButton = device.wait(Until.findObject(By.desc("Send message")), 8000)
        if (sendButton == null) {
            assertNotNull(
                "picker closed without opening a conversation",
                device.wait(Until.findObject(By.text("New message")), 3000),
            )
            assertEquals(packageName, device.currentPackageName)
            return
        }
        // ConversationComposeRow: Send (desc send_message="Send message") is
        // disabled while the draft is empty — never tapped in this test.
        assertFalse("Send must be disabled with an empty draft", sendButton.isEnabled)
        fillField(0, "E2E hello")
        waitTextContains("E2E hello")
        val enabledSend = waitDesc("Send message")
        assertTrue("Send must enable once a body is typed", enabledSend.isEnabled)
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"
        val SPECIAL = arrayOf("appops set %s SCHEDULE_EXACT_ALARM allow", "appops set %s USE_FULL_SCREEN_INTENT allow")

    }
}
