package com.vayunmathur.openassistant.ui

import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.openassistant.data.Conversation
import com.vayunmathur.openassistant.data.Message
import com.vayunmathur.openassistant.data.OpenAssistantRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for OpenAssistant:
 * - Settings sections: verifies the three real sections ("System Prompt",
 *   "Memories", "Wake word") and absence of any model-picker affordance (single
 *   bundled Gemma 4 download gated by InitialModelDownloadChecker).
 * - Multi-conversation drawer: seeds two conversations + messages, switches
 *   between them in the drawer, and deletes one from the drawer, verifying UI
 *   and Room state.
 *
 * Gate-aware when Gemma 4 model weights are not pre-installed on an offline
 * emulator: asserts the download gate honestly without flaking.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    private fun launch(): String {
        grantAll()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
        return waitAny("Ask anything", "New Conversation", "Message…", DOWNLOAD_GATE_TITLE)
    }

    private fun grantAll() {
        val ua = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info = pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            runCatching { ua.executeShellCommand("pm grant $packageName $p").close() }
        }
        for (c in SPECIAL) {
            runCatching { ua.executeShellCommand(c.format(packageName)).close() }
        }
    }

    private fun waitText(
        text: String,
        timeout: Long = TIMEOUT_MS,
    ): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), timeout)
        assertNotNull("never appeared: $text", o)
        return o!!
    }

    private fun waitDesc(
        text: String,
        timeout: Long = TIMEOUT_MS,
    ): UiObject2 {
        val o = device.wait(Until.findObject(By.desc(text)), timeout)
        assertNotNull("never appeared desc: $text", o)
        return o!!
    }

    private fun waitAny(
        vararg texts: String,
        timeout: Long = TIMEOUT_MS,
    ): String {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(250L)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(text: String) {
        val o = waitText(text)
        val clickable = device.wait(Until.findObject(By.clickable(true).hasDescendant(By.text(text))), 3_000L)
        if (clickable != null) {
            clickable.click()
        } else {
            val b = o.visibleBounds
            device.click(b.centerX(), b.centerY())
        }
        Thread.sleep(700L)
    }

    private fun clickDesc(text: String) {
        waitDesc(text).click()
        Thread.sleep(700L)
    }

    private fun swipeUp() {
        device.swipe(
            device.displayWidth / 2,
            (device.displayHeight * 0.75).toInt(),
            device.displayWidth / 2,
            (device.displayHeight * 0.35).toInt(),
            20,
        )
        Thread.sleep(400L)
    }

    private fun scrollToText(text: String): UiObject2 {
        repeat(8) {
            device.findObject(By.text(text))?.let { return it }
            swipeUp()
        }
        return waitText(text, 3_000L)
    }

    private fun openConversationList() {
        val button = device.wait(Until.findObject(By.desc("Open conversations")), 3_000L)
        if (button != null) {
            button.click()
            Thread.sleep(700L)
        }
    }

    @Test
    fun settings_noModelPicker_showsPromptMemoriesAndWakeWord() {
        val landed = launch()
        if (landed == DOWNLOAD_GATE_TITLE) {
            waitText("Downloading required files.")
            assertEquals(packageName, device.currentPackageName)
            return
        }
        clickDesc("Settings")
        waitText("Settings")
        waitText("System Prompt")
        scrollToText("Memories")
        scrollToText("Wake word")
        assertNull(
            "unexpected model selection in Settings",
            device.wait(Until.findObject(By.text("Model")), 2_000L),
        )
        assertNull(
            "unexpected model picker in Settings",
            device.findObject(By.textContains("Select model")),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun conversationList_seedTwo_switchShowsOtherAndDeleteKeepsOther() =
        runBlocking {
            val repo = OpenAssistantRepository.get(targetContext)
            val alphaId = repo.upsertConversation(Conversation(title = ALPHA_TITLE, timestamp = FIXED_TS))
            val betaId = repo.upsertConversation(Conversation(title = BETA_TITLE, timestamp = FIXED_TS + 1_000L))
            repo.upsertMessage(
                Message(conversationId = alphaId, text = ALPHA_MESSAGE, role = "user", timestamp = FIXED_TS),
            )
            repo.upsertMessage(
                Message(conversationId = betaId, text = BETA_MESSAGE, role = "user", timestamp = FIXED_TS + 1_000L),
            )
            assertTrue("seeded alpha missing", repo.getConversation(alphaId)?.title == ALPHA_TITLE)
            assertTrue("seeded beta missing", repo.getConversation(betaId)?.title == BETA_TITLE)
            try {
                val landed = launch()
                if (landed == DOWNLOAD_GATE_TITLE) {
                    waitText("Downloading required files.")
                    assertEquals(packageName, device.currentPackageName)
                    return@runBlocking
                }
                openConversationList()
                waitText(BETA_TITLE)
                waitText(ALPHA_TITLE)
                clickText(ALPHA_TITLE)
                waitText(ALPHA_MESSAGE)
                assertNull("beta message leaked into alpha conversation", device.findObject(By.text(BETA_MESSAGE)))
                openConversationList()
                waitText(BETA_TITLE)
                val deleteButtons = device.wait(Until.findObjects(By.desc("Delete conversation")), TIMEOUT_MS)
                assertNotNull("no delete affordance in conversation list", deleteButtons)
                assertTrue("expected a delete affordance per conversation", deleteButtons!!.isNotEmpty())
                deleteButtons.first().click()
                Thread.sleep(700L)
                assertTrue(
                    "deleted conversation still listed",
                    device.wait(Until.gone(By.text(BETA_TITLE)), TIMEOUT_MS),
                )
                waitText(ALPHA_TITLE)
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
        const val TIMEOUT_MS = 25_000L
        const val GATE_MS = 4_000L
        const val GATE = "Grant Required Permissions"
        const val DOWNLOAD_GATE_TITLE = "Initializing System"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
        const val ALPHA_TITLE = "E2E Alpha Chat"
        const val BETA_TITLE = "E2E Beta Chat"
        const val ALPHA_MESSAGE = "E2E alpha message"
        const val BETA_MESSAGE = "E2E beta message"
        const val FIXED_TS = 1_781_000_000_000L
    }
}
