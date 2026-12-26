package com.vayunmathur.openassistant.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Home journey: launches OpenAssistant and verifies either:
 * - When the Gemma 4 model files are present: chat renders, typing a message
 *   enables the "Send message" button (`cd_send_message`), sending posts the
 *   user bubble into the thread and clears the composer.
 * - On an offline/fresh emulator without the ~3.5 GB Gemma 4 weights: the
 *   startup model-download gate (`InitialModelDownloadChecker`) renders
 *   "Initializing System", "Downloading required files.", and the Gemma 4
 *   component rows honestly without crashing or hanging.
 */
@RunWith(AndroidJUnit4::class)
class AssistantHomeTest {
    @Test
    fun launch_sendMessageOrShowsModelDownloadGate() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)

        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )

        val landed = waitAny(device, NEW_CONVERSATION_TITLE, EMPTY_CHAT_PROMPT, DOWNLOAD_GATE_TITLE)
        if (landed == DOWNLOAD_GATE_TITLE) {
            assertNotNull(
                "download gate subtitle missing",
                device.wait(Until.findObject(By.text(DOWNLOAD_GATE_SUBTITLE)), SHORT_TIMEOUT_MS),
            )
            assertNotNull(
                "Gemma 4 Text Model row missing on download gate",
                device.wait(Until.findObject(By.text(GEMMA_TEXT_MODEL)), SHORT_TIMEOUT_MS),
            )
            assertEquals(packageName, device.currentPackageName)
            return
        }

        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), SHORT_TIMEOUT_MS)
        assertNotNull("chat input never appeared", field)
        field!!.click()
        field.setText(JOURNEY_MESSAGE)

        val send = device.wait(Until.findObject(By.desc(SEND_DESCRIPTION)), SHORT_TIMEOUT_MS)
        assertNotNull("send button never appeared", send)
        send!!.click()

        assertNotNull(
            "sent message never appeared in the thread",
            device.wait(Until.findObject(By.text(JOURNEY_MESSAGE)), RESPONSE_TIMEOUT_MS),
        )
        assertInputCleared(device)
        assertEquals(packageName, device.currentPackageName)
    }

    private fun waitAny(
        device: UiDevice,
        vararg texts: String,
    ): String {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                if (device.findObject(By.text(t)) != null) return t
            }
            Thread.sleep(250L)
        }
        throw AssertionError("neither chat nor model-download gate appeared: ${texts.joinToString()}")
    }

    private fun assertInputCleared(device: UiDevice) {
        val deadline = System.currentTimeMillis() + CLEAR_TIMEOUT_MS
        var cleared = false
        while (System.currentTimeMillis() < deadline && !cleared) {
            val field = device.findObject(By.clazz(EDIT_TEXT_CLASS))
            cleared = field == null || field.text != JOURNEY_MESSAGE
            if (!cleared) Thread.sleep(200L)
        }
        assertTrue("chat input still holds the message; the send may not have dispatched", cleared)
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info =
            try {
                packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 25_000L
        private const val GATE_TIMEOUT_MS = 4_000L
        private const val SHORT_TIMEOUT_MS = 15_000L
        private const val RESPONSE_TIMEOUT_MS = 30_000L
        private const val CLEAR_TIMEOUT_MS = 10_000L
        private const val NEW_CONVERSATION_TITLE = "New Conversation"
        private const val EMPTY_CHAT_PROMPT = "Ask anything"
        private const val DOWNLOAD_GATE_TITLE = "Initializing System"
        private const val DOWNLOAD_GATE_SUBTITLE = "Downloading required files."
        private const val GEMMA_TEXT_MODEL = "Gemma 4 Text Model"
        private const val SEND_DESCRIPTION = "Send message"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val JOURNEY_MESSAGE = "Hello assistant"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
