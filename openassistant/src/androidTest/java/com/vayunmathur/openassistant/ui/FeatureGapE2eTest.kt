package com.vayunmathur.openassistant.ui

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
import com.vayunmathur.openassistant.data.Conversation
import com.vayunmathur.openassistant.data.Message
import com.vayunmathur.openassistant.data.OpenAssistantRepository
import kotlinx.coroutines.runBlocking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** Feature-gap e2e: surfaces ComprehensiveE2eTest does not cover (it covers
 * system-prompt persistence, single-conversation seed/rename/delete at the
 * repository level, and send-without-model).
 * - Settings model selection: CANNOT be exercised — SettingsScreen
 *   (ui/SettingsScreen.kt) contains exactly two sections, "System Prompt"
 *   and "Memories"; there is no model picker, model list, or current-model
 *   row anywhere in Settings (the model is the single bundled Gemma 4
 *   download, gated before Navigation). This test opens Settings, asserts
 *   the two real sections render, and asserts no model-selection
 *   affordance is presented.
 * - Conversation list with multiple conversations: seeds two conversations
 *   (plus one distinguishing message each) through
 *   [OpenAssistantRepository] — the same seam Comprehensive uses — then
 *   switches between them in the conversations drawer and asserts the
 *   switch effect (the other conversation's message becomes the visible
 *   one), and deletes one from the drawer, asserting the other remains
 *   both in the UI and in the repository. Comprehensive's repository test
 *   never touches the list UI, switching, or the drawer delete affordance. */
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
    /** Opens the conversation list: the drawer button on compact widths; on
     * expanded widths the navigation drawer is already permanent, so the
     * list is visible without any tap. */
    private fun openConversationList() {
        // Drawer button present on compact widths; absent (permanent
        // drawer already listing conversations) on expanded widths.
        val button = device.wait(Until.findObject(By.desc("Open conversations")), 3000)
        if (button != null) { button.click(); Thread.sleep(700) }
    }

    @Test fun settings_noModelPicker_showsOnlyPromptAndMemories() {
        launch(); waitAny("Ask anything", "Message…", "OpenAssistant")
        clickDesc("Settings")
        waitText("Settings")
        // The two real Settings sections (strings verified against main).
        waitText("System Prompt")
        scrollToText("Memories")
        // Cannot: no model picker exists in Settings (see class doc), so
        // there is no model list or current-model selection to assert.
        assertNull(
            "unexpected model selection in Settings",
            device.wait(Until.findObject(By.text("Model")), 3000),
        )
        assertNull(
            "unexpected model picker in Settings",
            device.findObject(By.textContains("Select model")),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test fun conversationList_seedTwo_switchShowsOtherAndDeleteKeepsOther() = runBlocking {
        val repo = OpenAssistantRepository.get(targetContext)
        val alphaId = repo.upsertConversation(Conversation(title = ALPHA_TITLE, timestamp = FIXED_TS))
        val betaId = repo.upsertConversation(Conversation(title = BETA_TITLE, timestamp = FIXED_TS + 1_000L))
        repo.upsertMessage(Message(conversationId = alphaId, text = ALPHA_MESSAGE, role = "user", timestamp = FIXED_TS))
        repo.upsertMessage(Message(conversationId = betaId, text = BETA_MESSAGE, role = "user", timestamp = FIXED_TS + 1_000L))
        assertTrue("seeded alpha missing", repo.getConversation(alphaId)?.title == ALPHA_TITLE)
        assertTrue("seeded beta missing", repo.getConversation(betaId)?.title == BETA_TITLE)
        try {
            launch(); waitAny("Ask anything", "Message…")
            openConversationList()
            // Both seeded conversations are listed (newest, Beta, first).
            waitText(BETA_TITLE)
            waitText(ALPHA_TITLE)
            // Switch effect: opening Alpha renders Alpha's message, not Beta's.
            clickText(ALPHA_TITLE)
            waitText(ALPHA_MESSAGE)
            assertNull(
                "beta message leaked into alpha conversation",
                device.findObject(By.text(BETA_MESSAGE)),
            )
            // Delete Beta from the list (first row = newest = Beta); Alpha remains.
            openConversationList()
            waitText(BETA_TITLE)
            val deleteButtons = device.wait(Until.findObjects(By.desc("Delete conversation")), TIMEOUT_MS)
            assertNotNull("no delete affordance in conversation list", deleteButtons)
            assertTrue("expected a delete affordance per conversation", deleteButtons!!.isNotEmpty())
            deleteButtons.first().click(); Thread.sleep(700)
            assertTrue(
                "deleted conversation still listed",
                device.wait(Until.gone(By.text(BETA_TITLE)), TIMEOUT_MS),
            )
            waitText(ALPHA_TITLE)
            // Repository effect: Beta (and only Beta) is gone.
            assertNull("deleted conversation still in repository", repo.getConversation(betaId))
            assertEquals(ALPHA_TITLE, repo.getConversation(alphaId)?.title)
            assertEquals(packageName, device.currentPackageName)
        } finally {
            repo.getConversation(alphaId)?.let { repo.deleteConversation(it) }
            repo.getConversation(betaId)?.let { repo.deleteConversation(it) }
        }
        Unit
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"
        val SPECIAL = arrayOf("appops set %s SCHEDULE_EXACT_ALARM allow", "appops set %s USE_FULL_SCREEN_INTENT allow")
        const val ALPHA_TITLE = "E2E Alpha Chat"
        const val BETA_TITLE = "E2E Beta Chat"
        const val ALPHA_MESSAGE = "E2E alpha message"
        const val BETA_MESSAGE = "E2E beta message"
        const val FIXED_TS = 1_781_000_000_000L

    }
}
