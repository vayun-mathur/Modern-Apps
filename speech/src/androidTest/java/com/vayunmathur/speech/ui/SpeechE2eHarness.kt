package com.vayunmathur.speech.ui

import android.Manifest
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared UiAutomator helpers and verified UI selectors for `:speech` instrumentation tests.
 *
 * Uses [UiDevice] polling rather than Compose's Espresso idle-sync rule (which reflects on
 * removed hidden InputManager APIs on current Android releases). Every selector mirrors the
 * exact English resource in `speech/src/main/res/values/strings.xml` or
 * `library/ui/src/main/res/values/strings.xml`.
 */
internal object SpeechE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val NEGATIVE_TIMEOUT_MS = 2_500L
    const val GATE_TIMEOUT_MS = 4_000L

    // AppPermissionsGate (library/ui/src/main/res/values/strings.xml)
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val PERMISSION_MICROPHONE_NAME = "Microphone"
    const val PERMISSION_MICROPHONE_PURPOSE = "Audio recording"
    const val PERMISSION_GRANT_BUTTON = "Grant"

    // Broken install card (must never appear on a valid APK with bundled assets)
    const val BROKEN_INSTALL_TITLE = "Install looks damaged"
    const val BROKEN_INSTALL_BODY = "Reinstall the app to restore speech models."

    // Setup step headings and buttons (speech/src/main/res/values/strings.xml)
    const val STEP_MIC_PENDING = "1. Microphone access"
    const val STEP_MIC_DONE = "1. Microphone access  ✓"
    const val GRANT_MICROPHONE_BUTTON = "Grant microphone"

    const val STEP_RECOGNIZER_PENDING = "2. Set as speech recognizer"
    const val STEP_RECOGNIZER_DONE = "2. Set as speech recognizer  ✓"
    const val OPEN_VOICE_INPUT_SETTINGS = "Open voice input settings"

    const val STEP_TTS_PENDING = "3. Set as text-to-speech engine"
    const val STEP_TTS_DONE = "3. Set as text-to-speech engine  ✓"
    const val OPEN_TTS_SETTINGS = "Open text-to-speech settings"

    // STT test card
    const val TRY_IT_HEADING = "Try it"
    const val TEST_MICROPHONE_BUTTON = "Test microphone"
    const val HEARD_PREFIX = "Heard:"

    val STT_HONEST_UNAVAILABLE_OR_ACTIVE_STATUSES =
        listOf(
            "Listening…",
            "Transcribing…",
            "Select a recognizer in step 2.",
            "No speech heard.",
            "Audio error.",
            "Recognizer busy.",
            "Microphone permission needed.",
            "Speech recognizer failed to start.",
            "Error (",
        )

    val STT_ALL_VALID_STATUSES = STT_HONEST_UNAVAILABLE_OR_ACTIVE_STATUSES + HEARD_PREFIX

    // TTS test card
    const val TRY_THE_VOICE_HEADING = "Try the voice"
    const val SPEAK_SAMPLE_BUTTON = "Speak sample"
    const val DEFAULT_TTS_DISPLAY = "English"
    const val DEFAULT_TTS_MENU = "English (en)"
    const val GERMAN_TTS_DISPLAY = "Deutsch (German)"
    const val GERMAN_TTS_MENU = "Deutsch · German (de)"
    const val SPANISH_TTS_DISPLAY = "Español (Spanish)"
    const val SPANISH_TTS_MENU = "Español · Spanish (es)"

    val TTS_ALL_VALID_STATUSES =
        listOf(
            "Loading…",
            "Voices unavailable.",
            "Engine failed to start.",
            "Unable to speak sample.",
        )

    // Settings fallback snackbar
    const val SETTINGS_UNAVAILABLE_MESSAGE = "Unable to open system settings."

    // Settings.Secure keys read by SetupScreen
    const val SECURE_VOICE_RECOGNITION_SERVICE = "voice_recognition_service"
    const val SECURE_TTS_DEFAULT_SYNTH = "tts_default_synth"

    fun instrumentation(): Instrumentation = InstrumentationRegistry.getInstrumentation()

    fun targetContext(): Context = instrumentation().targetContext

    fun device(): UiDevice = UiDevice.getInstance(instrumentation())

    fun pkg(): String = targetContext().packageName

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(targetContext(), Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Executes a shell command synchronously by draining stdout to EOF before closing.
     * Never invoke `pm revoke` on [pkg] from inside the instrumented process, as Android
     * kills the target UID on runtime permission revocation.
     */
    fun shell(command: String): String =
        try {
            val pfd = instrumentation().uiAutomation.executeShellCommand(command)
            pfd.use { descriptor ->
                android.os.ParcelFileDescriptor
                    .AutoCloseInputStream(descriptor)
                    .bufferedReader()
                    .use { it.readText() }
            }
        } catch (ignored: SecurityException) {
            ""
        } catch (ignored: IOException) {
            ""
        }

    fun grantAllRequestedPermissions() {
        val context = targetContext()
        val packageName = context.packageName
        val info =
            try {
                context.packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            shell("pm grant $packageName $permission")
        }
        shell("appops set $packageName RECORD_AUDIO allow")
    }

    fun launchFresh(
        device: UiDevice,
        grantPermissions: Boolean = true,
    ) {
        if (grantPermissions) {
            grantAllRequestedPermissions()
        }
        val context = targetContext()
        val packageName = context.packageName
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        assertTrue(
            "app $packageName did not come to foreground",
            device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS),
        )
    }

    /**
     * Resumes the existing app task without clearing it so `MainActivity` receives `ON_RESUME`
     * and preserves in-memory / `rememberSaveable` Compose state.
     */
    fun resumeExisting(device: UiDevice) {
        val context = targetContext()
        val packageName = context.packageName
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        assertTrue(
            "app $packageName did not resume to foreground",
            device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS),
        )
    }

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { instrumentation().uiAutomation.clearCache() }
        }
    }

    fun backgroundAndResume(device: UiDevice) {
        device.pressHome()
        if (!device.wait(Until.gone(By.pkg(pkg())), SHORT_TIMEOUT_MS)) {
            val homeIntent =
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            targetContext().startActivity(homeIntent)
            device.wait(Until.gone(By.pkg(pkg())), SHORT_TIMEOUT_MS)
        }
        resumeExisting(device)
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        var found: UiObject2? = null
        waitUntil(timeoutMs) {
            found = device.findObject(By.text(text))
            found != null
        }
        return found
    }

    fun waitTextContains(
        device: UiDevice,
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        var found: UiObject2? = null
        waitUntil(timeoutMs) {
            found = device.findObject(By.textContains(part))
            found != null
        }
        return found
    }

    fun findOrScrollText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        waitText(device, text, minOf(SHORT_TIMEOUT_MS, timeoutMs))?.let { return it }
        repeat(SCROLL_ATTEMPTS) {
            swipeDownList(device)
            waitText(device, text, SCROLL_POLL_TIMEOUT_MS)?.let { return it }
        }
        repeat(SCROLL_ATTEMPTS + 1) {
            swipeUpList(device)
            waitText(device, text, SCROLL_POLL_TIMEOUT_MS)?.let { return it }
        }
        return waitText(device, text, SCROLL_POLL_TIMEOUT_MS)
    }

    fun findOrScrollTextContains(
        device: UiDevice,
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        waitTextContains(device, part, minOf(SHORT_TIMEOUT_MS, timeoutMs))?.let { return it }
        repeat(SCROLL_ATTEMPTS) {
            swipeDownList(device)
            waitTextContains(device, part, SCROLL_POLL_TIMEOUT_MS)?.let { return it }
        }
        repeat(SCROLL_ATTEMPTS + 1) {
            swipeUpList(device)
            waitTextContains(device, part, SCROLL_POLL_TIMEOUT_MS)?.let { return it }
        }
        return waitTextContains(device, part, SCROLL_POLL_TIMEOUT_MS)
    }

    fun assertTextVisible(
        device: UiDevice,
        text: String,
        message: String = "expected text '$text'",
    ): UiObject2 {
        val found = findOrScrollText(device, text)
        assertNotNull(message, found)
        return found!!
    }

    fun assertNoText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = NEGATIVE_TIMEOUT_MS,
        message: String = "unexpected text '$text'",
    ) {
        assertNull(message, device.wait(Until.findObject(By.text(text)), timeoutMs))
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val target = assertTextVisible(device, text, "expected clickable text '$text'")
        target.click()
        device.waitForIdle()
    }

    /**
     * Finds [text] (scrolling if needed), verifies it is enabled, and clicks immediately
     * without sleeping so short-lived statuses (`Loading…`, `Listening…`) can be polled.
     */
    fun clickEnabledTextImmediate(
        device: UiDevice,
        text: String,
    ) {
        val target = assertTextVisible(device, text, "expected enabled control '$text'")
        assertTrue("control '$text' must be enabled", target.isEnabled)
        target.click()
    }

    fun anyOfTexts(
        device: UiDevice,
        texts: List<String>,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): String? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (text in texts) {
                if (device.hasObject(By.text(text)) || device.hasObject(By.textContains(text))) {
                    return text
                }
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return null
    }

    fun waitUntil(
        timeoutMs: Long = SHORT_TIMEOUT_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (condition()) return true
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        return condition()
    }

    fun returnToApp(device: UiDevice) {
        val packageName = pkg()
        repeat(BACK_ATTEMPTS) {
            if (device.currentPackageName == packageName) return
            device.pressBack()
            if (device.wait(Until.hasObject(By.pkg(packageName)), RETURN_POLL_TIMEOUT_MS)) return
        }
        if (device.currentPackageName != packageName) {
            resumeExisting(device)
        }
        assertEquals("expected return to $packageName", packageName, device.currentPackageName)
    }

    fun getSecureSetting(key: String): String? {
        val value = shell("settings get secure $key").trim()
        return value.takeUnless { it.isEmpty() || it == "null" }
    }

    fun setSecureSetting(
        key: String,
        value: String?,
    ) {
        if (value.isNullOrEmpty()) {
            shell("settings delete secure $key")
        } else {
            // UiAutomation.executeShellCommand does not invoke a POSIX shell, so single quotes
            // would be stored literally in Settings.Secure.
            shell("settings put secure $key $value")
        }
    }

    fun withNaturalOrientationRestored(
        device: UiDevice,
        block: () -> Unit,
    ) {
        try {
            block()
        } finally {
            runCatching { device.setOrientationNatural() }
            runCatching { device.unfreezeRotation() }
            device.waitForIdle()
        }
    }

    private fun swipeDownList(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * SWIPE_LOWER_FRACTION).toInt()
        val endY = (device.displayHeight * SWIPE_UPPER_FRACTION).toInt()
        device.swipe(x, startY, x, endY, SWIPE_STEPS)
        device.waitForIdle()
    }

    private fun swipeUpList(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * SWIPE_UPPER_FRACTION).toInt()
        val endY = (device.displayHeight * SWIPE_LOWER_FRACTION).toInt()
        device.swipe(x, startY, x, endY, SWIPE_STEPS)
        device.waitForIdle()
    }

    private const val SCROLL_ATTEMPTS = 3
    private const val SCROLL_POLL_TIMEOUT_MS = 1_200L
    private const val RETURN_POLL_TIMEOUT_MS = 2_000L
    private const val POLL_INTERVAL_MS = 150L
    private const val BACK_ATTEMPTS = 3
    private const val SWIPE_LOWER_FRACTION = 0.78
    private const val SWIPE_UPPER_FRACTION = 0.25
    private const val SWIPE_STEPS = 18
}
