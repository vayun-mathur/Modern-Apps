package com.vayunmathur.openassistant.ui

import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.library.downloadservice.ModelUrls
import com.vayunmathur.openassistant.data.Conversation
import com.vayunmathur.openassistant.data.Memory
import com.vayunmathur.openassistant.data.Message
import com.vayunmathur.openassistant.data.OpenAssistantPrefs
import com.vayunmathur.openassistant.data.OpenAssistantRepository
import com.vayunmathur.openassistant.domain.ASSISTANT_TOOL_SPECS
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E coverage for OpenAssistant across every user action and
 * app state:
 * - Startup & model-download gate verification (`ModelUrls.INITIAL` manifest +
 *   `InitialModelDownloadChecker` UI when weights are absent)
 * - Chat composer gating (Send disabled when blank, enabled on text, Attach
 *   image & Record voice controls present)
 * - Seeded multi-turn conversation rendering (user + assistant bubbles, Copy
 *   message action) & New conversation reset button
 * - Settings: System Prompt edit + Reset to default, seeded Memory list +
 *   delete memory, Wake word switch toggle + status line
 * - Tool specifications contract verification (`ASSISTANT_TOOL_SPECS` — note:
 *   OpenAssistant exposes all registered tools automatically in the system
 *   header with no per-tool UI toggles in Settings; Wake word is the Settings
 *   toggle)
 */
@RunWith(AndroidJUnit4::class)
class OpenAssistantComprehensiveE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Test
    fun startupGate_manifestPinnedAndInitialScreenHonest() {
        // Verify the pinned Gemma 4 download manifest used by InitialModelDownloadChecker.
        assertEquals(7, ModelUrls.INITIAL.size)
        for (item in ModelUrls.INITIAL) {
            assertTrue("missing SHA-256 pin for ${item.fileName}", !item.sha256.isNullOrBlank())
            assertTrue("missing byte size pin for ${item.fileName}", (item.expectedBytes ?: 0L) > 0L)
        }

        val landed = launch()
        if (landed == DOWNLOAD_GATE_TITLE) {
            waitText("Downloading required files.")
            waitText("Gemma 4 Text Model")
            waitText("Gemma 4 Embeddings")
            // Offline/in-flight state: Downloading or Download failed. + Retry.
            val progressOrFail = waitAny("Downloading", "Download failed.", "Completed")
            assertTrue(progressOrFail.isNotEmpty())
            val retry = device.findObject(By.text("Retry"))
            if (retry != null) {
                retry.click()
                Thread.sleep(500L)
            }
        } else {
            waitText("Ask anything")
            waitDesc("Attach image")
            waitDesc("Record voice message")
            val sendBtn = waitDesc("Send message")
            assertFalse("Send message must be disabled when composer is blank", sendBtn.isEnabled)
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun seededConversation_rendersUserAndAssistantTurns_andNewChatResets() =
        runBlocking {
            val repo = OpenAssistantRepository.get(targetContext)
            val convId = repo.upsertConversation(Conversation(title = CONV_TITLE, timestamp = FIXED_TS))
            repo.upsertMessage(Message(conversationId = convId, text = USER_TURN, role = "user", timestamp = FIXED_TS))
            repo.upsertMessage(
                Message(
                    conversationId = convId,
                    text = ASSISTANT_TURN,
                    role = "assistant",
                    timestamp = FIXED_TS + 500L,
                ),
            )
            try {
                val landed = launch()
                if (landed == DOWNLOAD_GATE_TITLE) {
                    // Verify Room persistence even while the 3.5 GB download gate holds.
                    val messages = repo.getMessagesForConversation(convId)
                    assertEquals(2, messages.size)
                    assertEquals(USER_TURN, messages[0].text)
                    assertEquals(ASSISTANT_TURN, messages[1].text)
                    assertEquals(packageName, device.currentPackageName)
                    return@runBlocking
                }

                openDrawer()
                clickText(CONV_TITLE)
                waitText(USER_TURN)
                waitText(ASSISTANT_TURN)
                waitDesc("Copy message")

                // Tap New conversation button in top bar -> resets to fresh empty chat.
                waitDesc("New conversation").click()
                Thread.sleep(SETTLE_MS)
                waitText("New Conversation")
                waitText("Ask anything")
                assertEquals(packageName, device.currentPackageName)
            } finally {
                repo.getConversation(convId)?.let { repo.deleteConversation(it) }
            }
            Unit
        }

    @Test
    fun settings_promptResetMemoryDeleteAndWakeWordToggle() =
        runBlocking {
            val repo = OpenAssistantRepository.get(targetContext)
            val memId = repo.upsertMemory(Memory(content = SEEDED_MEMORY_TEXT))
            OpenAssistantPrefs.resetSystemPrompt(targetContext)
            OpenAssistantPrefs.setWakeWordEnabled(targetContext, false)
            try {
                val landed = launch()
                if (landed == DOWNLOAD_GATE_TITLE) {
                    // Verify prefs & memory repository contracts while download gate holds.
                    OpenAssistantPrefs.setSystemPrompt(targetContext, CUSTOM_PROMPT)
                    assertEquals(CUSTOM_PROMPT, OpenAssistantPrefs.systemPromptAwait(targetContext))
                    OpenAssistantPrefs.resetSystemPrompt(targetContext)
                    assertEquals(
                        OpenAssistantPrefs.defaultSystemPrompt,
                        OpenAssistantPrefs.systemPromptAwait(targetContext),
                    )
                    assertTrue(repo.getAllMemories().any { it.id == memId && it.content == SEEDED_MEMORY_TEXT })
                    repo.deleteMemoryById(memId)
                    assertFalse(repo.getAllMemories().any { it.id == memId })
                    assertEquals(packageName, device.currentPackageName)
                    return@runBlocking
                }

                waitDesc("Settings").click()
                Thread.sleep(SETTLE_MS)
                waitText("Settings")
                waitText("System Prompt")

                // Edit system prompt -> Reset to default becomes enabled -> restores default.
                val promptField = device.wait(Until.findObject(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
                assertNotNull("system prompt EditText missing", promptField)
                promptField!!.click()
                promptField.setText(CUSTOM_PROMPT)
                Thread.sleep(SETTLE_MS)
                assertEquals(CUSTOM_PROMPT, OpenAssistantPrefs.systemPromptAwait(targetContext))
                clickText("Reset to default")
                Thread.sleep(SETTLE_MS)
                assertEquals(
                    OpenAssistantPrefs.defaultSystemPrompt,
                    OpenAssistantPrefs.systemPromptAwait(targetContext),
                )

                // Seeded Memory appears and Delete memory removes it from UI and Room.
                scrollToText("Memories")
                scrollToText(SEEDED_MEMORY_TEXT)
                val delMem = waitDesc("Delete memory")
                delMem.click()
                Thread.sleep(SETTLE_MS)
                assertTrue(
                    "deleted memory stayed visible",
                    device.wait(Until.gone(By.text(SEEDED_MEMORY_TEXT)), TIMEOUT_MS),
                )
                assertFalse("deleted memory remained in Room", repo.getAllMemories().any { it.id == memId })

                // Wake word section: toggle switch on -> persists & shows honest status -> toggle off.
                scrollToText("Wake word")
                val wakeSwitch = device.wait(Until.findObject(By.checkable(true)), TIMEOUT_MS)
                assertNotNull("Wake word switch missing", wakeSwitch)
                assertFalse("Wake word should start off", wakeSwitch!!.isChecked)
                wakeSwitch.click()
                Thread.sleep(SETTLE_MS)
                assertTrue(
                    "Wake word opt-in did not persist true",
                    OpenAssistantPrefs.wakeWordEnabledAwait(targetContext),
                )
                // Restore off.
                device.findObject(By.checkable(true))?.click()
                Thread.sleep(SETTLE_MS)
                assertFalse(
                    "Wake word opt-in did not restore false",
                    OpenAssistantPrefs.wakeWordEnabledAwait(targetContext),
                )
                assertEquals(packageName, device.currentPackageName)
            } finally {
                repo.deleteMemoryById(memId)
                OpenAssistantPrefs.resetSystemPrompt(targetContext)
                OpenAssistantPrefs.setWakeWordEnabled(targetContext, false)
            }
            Unit
        }

    @Test
    fun toolSpecs_allRegisteredToolsHaveValidUniqueSchemas() {
        assertTrue("expected registered OpenAssistant tool specs", ASSISTANT_TOOL_SPECS.isNotEmpty())
        val names = mutableSetOf<String>()
        for (spec in ASSISTANT_TOOL_SPECS) {
            assertTrue("blank tool name", spec.name.isNotBlank())
            assertTrue("duplicate tool name: ${spec.name}", names.add(spec.name))
            assertTrue("blank description for ${spec.name}", spec.description.isNotBlank())
            assertTrue(
                "tool name must be snake_case: ${spec.name}",
                spec.name.all { it.isLowerCase() || it.isDigit() || it == '_' },
            )
        }
    }

    // -- Helpers -------------------------------------------------------------

    private fun launch(): String {
        val ua = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info = pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            runCatching { ua.executeShellCommand("pm grant $packageName $p").close() }
        }
        for (c in SPECIAL) {
            runCatching { ua.executeShellCommand(c.format(packageName)).close() }
        }
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
        return waitAny("Ask anything", "New Conversation", "Message…", DOWNLOAD_GATE_TITLE)
    }

    private fun openDrawer() {
        val btn = device.wait(Until.findObject(By.desc("Open conversations")), 3_000L)
        if (btn != null) {
            btn.click()
            Thread.sleep(SETTLE_MS)
        }
    }

    private fun waitText(text: String): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", o)
        return o!!
    }

    private fun waitDesc(desc: String): UiObject2 {
        val o = device.wait(Until.findObject(By.desc(desc)), TIMEOUT_MS)
        assertNotNull("never appeared desc: $desc", o)
        return o!!
    }

    private fun clickText(text: String) {
        val o = waitText(text)
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
    }

    private fun waitAny(vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(250L)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun scrollToText(text: String): UiObject2 {
        repeat(8) {
            device.findObject(By.text(text))?.let { return it }
            device.swipe(
                device.displayWidth / 2,
                (device.displayHeight * 0.75).toInt(),
                device.displayWidth / 2,
                (device.displayHeight * 0.30).toInt(),
                18,
            )
            Thread.sleep(400L)
        }
        return waitText(text)
    }

    private companion object {
        const val TIMEOUT_MS = 25_000L
        const val GATE_MS = 4_000L
        const val SETTLE_MS = 600L
        const val GATE = "Grant Required Permissions"
        const val DOWNLOAD_GATE_TITLE = "Initializing System"
        const val EDIT_TEXT = "android.widget.EditText"

        const val CONV_TITLE = "E2E Seeded Multi-Turn Chat"
        const val USER_TURN = "E2E user prompt turn"
        const val ASSISTANT_TURN = "E2E assistant response turn"
        const val SEEDED_MEMORY_TEXT = "E2E prefers concise answers"
        const val CUSTOM_PROMPT = "E2E custom system prompt"
        const val FIXED_TS = 1_781_000_000_000L

        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
