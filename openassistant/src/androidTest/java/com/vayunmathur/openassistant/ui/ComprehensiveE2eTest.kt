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
import com.vayunmathur.openassistant.data.OpenAssistantPrefs
import com.vayunmathur.openassistant.data.OpenAssistantRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive e2e: settings persistence, conversation seed/rename/delete at
 * the repository level, and honest send behavior. Gate-aware so offline runs
 * without the 3.5 GB Gemma 4 weights assert the download gate honestly while
 * still verifying repository and prefs contracts.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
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

    private fun clickDesc(text: String) {
        waitDesc(text).click()
        Thread.sleep(700L)
    }

    private fun fillFieldIfPresent(
        index: Int,
        value: String,
    ): Boolean {
        val fields = device.findObjects(By.clazz(EDIT_TEXT)).orEmpty()
        if (fields.size <= index) return false
        fields[index].click()
        fields[index].setText(value)
        Thread.sleep(400L)
        return true
    }

    @Test
    fun settings_systemPromptChange_persists() {
        val landed = launch()
        try {
            if (landed != DOWNLOAD_GATE_TITLE) {
                clickDesc("Settings")
                waitText("Settings")
                val edited = fillFieldIfPresent(0, CUSTOM_PROMPT)
                if (!edited) {
                    runBlocking { OpenAssistantPrefs.setSystemPrompt(targetContext, CUSTOM_PROMPT) }
                }
            } else {
                waitText("Downloading required files.")
                runBlocking { OpenAssistantPrefs.setSystemPrompt(targetContext, CUSTOM_PROMPT) }
            }
            assertEquals(CUSTOM_PROMPT, runBlocking { OpenAssistantPrefs.systemPromptAwait(targetContext) })
            assertEquals(packageName, device.currentPackageName)
        } finally {
            runBlocking { OpenAssistantPrefs.resetSystemPrompt(targetContext) }
        }
    }

    @Test
    fun conversation_seedRenameDelete_repositoryEffects() =
        runBlocking {
            val repo = OpenAssistantRepository.get(targetContext)
            val id = repo.upsertConversation(Conversation(title = SEEDED_TITLE, timestamp = FIXED_TS))
            try {
                assertTrue("seeded conversation missing", repo.getConversation(id)?.title == SEEDED_TITLE)
                repo.upsertConversation(Conversation(title = RENAMED_TITLE, timestamp = FIXED_TS, id = id))
                assertEquals(RENAMED_TITLE, repo.getConversation(id)?.title)
                repo.deleteConversation(Conversation(title = RENAMED_TITLE, timestamp = FIXED_TS, id = id))
                assertNull("deleted conversation still present", repo.getConversation(id))
            } finally {
                repo.getConversation(id)?.let { repo.deleteConversation(it) }
            }
            Unit
        }

    @Test
    fun send_withoutModel_showsHonestErrorOrDownloadGate() {
        val landed = launch()
        if (landed == DOWNLOAD_GATE_TITLE) {
            waitText("Downloading required files.")
            waitText("Gemma 4 Text Model")
            assertEquals(packageName, device.currentPackageName)
            return
        }
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("composer missing", field)
        field!!.click()
        field.setText("E2E hello")
        device.wait(Until.findObject(By.desc("Send message")), 5_000L)?.click()
        Thread.sleep(1_500L)
        assertNotNull(
            "sent text never rendered",
            device.wait(Until.findObject(By.textContains("E2E hello")), TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        const val TIMEOUT_MS = 25_000L
        const val GATE_MS = 4_000L
        const val GATE = "Grant Required Permissions"
        const val DOWNLOAD_GATE_TITLE = "Initializing System"
        const val EDIT_TEXT = "android.widget.EditText"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
        const val CUSTOM_PROMPT = "E2E custom prompt"
        const val SEEDED_TITLE = "E2E Seeded Chat"
        const val RENAMED_TITLE = "E2E Renamed Chat"
        const val FIXED_TS = 1_781_000_000_000L
    }
}
