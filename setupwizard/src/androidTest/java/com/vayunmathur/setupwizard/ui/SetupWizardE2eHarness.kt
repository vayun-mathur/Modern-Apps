package com.vayunmathur.setupwizard.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.setupwizard.R
import com.vayunmathur.setupwizard.platform.SystemSetup
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import java.io.IOException

/**
 * Shared UiAutomator harness for `:setupwizard` instrumented tests.
 *
 * Uses [UiDevice] polling rather than `createComposeRule` because Espresso's
 * idle-sync reflects on hidden `InputManager` APIs absent on current Android
 * releases (see `build-logic/src/main/kotlin/common-conventions-app.gradle.kts`).
 */
internal object SetupWizardE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 3_000L
    const val GATE_TIMEOUT_MS = 4_000L
    const val POLL_INTERVAL_MS = 250L
    const val CLICK_SETTLE_MS = 600L
    const val MAX_ADVANCE_STEPS = 16

    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val PROGRESS_KEY = "setupwizard_progress"
    const val DEBUG_FLAGS_KEY = "setupwizard_debug_flags"
    const val USER_SETUP_COMPLETE_KEY = "user_setup_complete"

    const val WELCOME_TITLE = "Welcome to Modern Apps OS"
    const val WELCOME_PRIMARY_SUBTITLE = "Set up your device in a few steps."
    const val WELCOME_SECONDARY_SUBTITLE = "Set up your profile in a few steps."
    const val ACCESSIBILITY = "Accessibility"
    const val EMERGENCY_CALL = "Emergency call"
    const val CHOOSE_LANGUAGE = "Choose your language"
    const val CANCEL = "Cancel"
    const val NEXT = "Next"
    const val SKIP = "Skip"
    const val LOCATION_TITLE = "Location services"
    const val USE_LOCATION = "Use location"
    const val USE_LOCATION_DESC = "Let permitted apps access your location."
    const val WIFI_SCANNING = "Wi-Fi scanning"
    const val WIFI_SCANNING_DESC = "Improve location accuracy even when Wi-Fi is off."
    const val RESTORE_TITLE = "Restore apps & data"
    const val RESTORE_DESC = "Restore from a previous Modern Apps OS backup."
    const val RESTORE = "Restore"
    const val GESTURES_TITLE = "Swipe to navigate"
    const val GESTURES_DESC = "Learn to go home, go back, and switch apps."
    const val TRY_IT = "Try it"
    const val FINISH_TITLE = "You're all set!"
    const val FINISH_PRIMARY_SUBTITLE = "Your device is ready to use."
    const val FINISH_SECONDARY_SUBTITLE = "Your profile is ready to use."
    const val START = "Start"
    const val DISABLE_OEM_UNLOCKING = "Disable OEM unlocking"
    const val DISABLE_OEM_UNLOCKING_DESC = "Recommended for device security."
    const val OEM_LOCK_TITLE = "Lock your bootloader"
    const val OEM_UNLOCKED_WARNING =
        "Bootloader unlocked. OS isn't verified; attackers can read your data."
    const val OEM_LOCK_GUIDE_INTRO = "Lock guide on another device:"
    const val OEM_LOCK_URL = "grapheneos.org/UBL"
    const val OEM_UNLOCK_DESC = "Don't store sensitive data. Locking later wipes all device data."
    const val REBOOT_TO_BOOTLOADER = "Reboot to bootloader"
    const val CONTINUE_UNLOCKED = "Continue unlocked"
    const val CONTINUE_UNLOCKED_PREFIX = "Continue unlocked ("
    const val OEM_UNLOCK_ACK_RISKS = "I accept the security risks of an unlocked bootloader."
    const val OEM_UNLOCK_COUNTDOWN_READY = "Countdown complete. Accept the risks to continue."
    const val REBOOT_FAILED_MESSAGE = "Couldn't reboot to bootloader."

    private val EXTERNAL_HANDOFF_SKIP_LABELS =
        listOf(
            "Set up without Wi-Fi",
            "Set up offline",
            "Skip",
            "Skip anyway",
            "Not now",
            "Continue",
        )

    fun instrumentation(): Instrumentation = InstrumentationRegistry.getInstrumentation()

    fun device(): UiDevice = UiDevice.getInstance(instrumentation())

    fun targetContext(): Context = instrumentation().targetContext

    fun packageName(): String = targetContext().packageName

    fun expectedLanguageLabel(context: Context = targetContext()): String {
        val locale = SystemSetup(context).currentLocale()
        return locale.getDisplayName(locale).ifBlank {
            context.getString(R.string.english_united_states)
        }
    }

    fun defaultSetupWizardIntent(pkg: String = packageName()): Intent =
        Intent(Intent.ACTION_MAIN)
            .addCategory("android.intent.category.SETUP_WIZARD")
            .addCategory(Intent.CATEGORY_DEFAULT)
            .setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)

    fun grantAllRequestedPermissions() {
        val inst = instrumentation()
        val ctx = inst.targetContext
        val pkg = ctx.packageName
        val ua = inst.uiAutomation
        val info =
            try {
                ctx.packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            runShell(ua, "pm grant $pkg $permission")
        }
        runShell(ua, "appops set $pkg SCHEDULE_EXACT_ALARM allow")
        runShell(ua, "appops set $pkg USE_FULL_SCREEN_INTENT allow")
    }

    fun resetWizardState(
        progress: String? = null,
        debugFlags: String? = null,
    ) {
        val ua = instrumentation().uiAutomation
        if (progress == null) {
            runShell(ua, "settings delete secure $PROGRESS_KEY")
        } else {
            runShell(ua, "settings put secure $PROGRESS_KEY $progress")
        }
        if (debugFlags == null) {
            runShell(ua, "settings delete global $DEBUG_FLAGS_KEY")
        } else {
            runShell(ua, "settings put global $DEBUG_FLAGS_KEY $debugFlags")
        }
        runShell(ua, "settings put secure $USER_SETUP_COMPLETE_KEY 0")
    }

    fun launchWizard(
        intent: Intent = defaultSetupWizardIntent(),
        resetState: Boolean = true,
        progress: String? = null,
        debugFlags: String? = null,
    ): UiDevice {
        val dev = device()
        grantAllRequestedPermissions()
        if (resetState) {
            resetWizardState(progress = progress, debugFlags = debugFlags)
        }
        targetContext().startActivity(intent)
        assertGateAbsent(dev)
        return dev
    }

    fun assertGateAbsent(dev: UiDevice) {
        assertNull(
            "permission gate showing",
            dev.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    fun clearAccessibilityCache() {
        runCatching { instrumentation().uiAutomation.clearCache() }
    }

    fun waitForObject(
        dev: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            clearAccessibilityCache()
            dev.findObject(selector)?.let { return it }
            if (SystemClock.uptimeMillis() >= deadline) return null
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
    }

    fun waitText(
        dev: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(dev, By.text(text), timeoutMs)
        assertNotNull("expected text '$text' never appeared", obj)
        return requireNotNull(obj)
    }

    fun waitTextContains(
        dev: UiDevice,
        substring: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(dev, By.textContains(substring), timeoutMs)
        assertNotNull("expected text containing '$substring' never appeared", obj)
        return requireNotNull(obj)
    }

    fun assertNoText(
        dev: UiDevice,
        text: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (dev.findObject(By.text(text)) == null) return
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        assertNull(
            "unexpected text '$text' is visible",
            dev.findObject(By.text(text)),
        )
    }

    fun waitAnyText(
        dev: UiDevice,
        texts: List<String>,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): String? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (text in texts) {
                if (dev.findObject(By.text(text)) != null) return text
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return null
    }

    fun clickCenter(
        dev: UiDevice,
        obj: UiObject2,
    ) {
        val bounds = obj.visibleBounds
        dev.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun clickText(
        dev: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        clickCenter(dev, waitText(dev, text, timeoutMs))
    }

    fun clickTextIfPresent(
        dev: UiDevice,
        text: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): Boolean {
        val obj = waitForObject(dev, By.text(text), timeoutMs) ?: return false
        clickCenter(dev, obj)
        return true
    }

    fun waitButtonByText(
        dev: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val containers = dev.findObjects(By.clickable(true).hasDescendant(By.text(text))).orEmpty()
            val innermost =
                containers.minByOrNull { node ->
                    val b = node.visibleBounds
                    b.width().toLong() * b.height().toLong()
                }
            if (innermost != null) return innermost
            val direct = dev.findObject(By.text(text).clickable(true))
            if (direct != null) return direct
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        val label = waitText(dev, text, SHORT_TIMEOUT_MS)
        return label.parent ?: label
    }

    fun waitForCondition(
        timeoutMs: Long = SHORT_TIMEOUT_MS,
        predicate: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (predicate()) return true
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        return predicate()
    }

    /**
     * Reads the effective enabled state of a Compose button/row node.
     * Material/Compose often places `enabled` on the clickable ancestor while
     * `By.text` resolves to either the merged node or its child `Text` node.
     */
    fun isEffectivelyEnabled(obj: UiObject2): Boolean {
        var current: UiObject2? = obj
        var depth = 0
        while (current != null && depth < 4) {
            if (!current.isEnabled) return false
            if (current.isClickable || current.isCheckable) return current.isEnabled
            current = current.parent
            depth++
        }
        return obj.isEnabled
    }

    /**
     * Reads the effective checked state of a Compose `toggleable` row node.
     */
    fun isEffectivelyChecked(obj: UiObject2): Boolean? {
        var current: UiObject2? = obj
        var depth = 0
        while (current != null && depth < 4) {
            if (current.isCheckable) return current.isChecked
            current = current.parent
            depth++
        }
        return null
    }

    /**
     * Attempts to advance through an external system handoff (Wi-Fi / lock
     * enrolment) by clicking standard setup skip controls before falling back.
     */
    fun trySkipExternalHandoff(dev: UiDevice): Boolean {
        for (label in EXTERNAL_HANDOFF_SKIP_LABELS) {
            if (clickTextIfPresent(dev, label, timeoutMs = 1_000L)) {
                return true
            }
        }
        return false
    }

    /**
     * Advances forward through wizard steps until one of [markers] appears in
     * this app, or returns null if the step budget is exhausted (e.g. an
     * external system handoff requires user input with no Skip button).
     */
    fun advanceUntil(
        dev: UiDevice,
        markers: List<String>,
    ): String? {
        val pkg = packageName()
        var externalSkipAttempts = 0
        repeat(MAX_ADVANCE_STEPS) {
            for (marker in markers) {
                if (dev.findObject(By.text(marker)) != null) return marker
            }
            if (dev.currentPackageName != pkg) {
                if (trySkipExternalHandoff(dev)) {
                    externalSkipAttempts++
                    return@repeat
                }
                if (externalSkipAttempts > 2) return null
                dev.pressBack()
                Thread.sleep(CLICK_SETTLE_MS)
                externalSkipAttempts++
                return@repeat
            }
            val advanced =
                clickTextIfPresent(dev, NEXT, timeoutMs = 1_500L) ||
                    clickTextIfPresent(dev, SKIP, timeoutMs = 1_500L)
            if (!advanced) {
                Thread.sleep(POLL_INTERVAL_MS)
            }
        }
        for (marker in markers) {
            if (dev.findObject(By.text(marker)) != null) return marker
        }
        return null
    }

    /**
     * Hosts a composable inside [ComponentActivity] (provided by
     * `androidx.compose.ui:ui-test-manifest`) without using Espresso.
     */
    fun hostComposable(content: @Composable () -> Unit): ComponentActivity {
        val inst = instrumentation()
        val ctx = inst.targetContext
        val intent =
            Intent(ctx, ComponentActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val activity = inst.startActivitySync(intent) as ComponentActivity
        inst.runOnMainSync {
            activity.setContent {
                DynamicTheme {
                    content()
                }
            }
        }
        inst.waitForIdleSync()
        return activity
    }

    fun finishHosted(activity: ComponentActivity) {
        val inst = instrumentation()
        inst.runOnMainSync {
            if (!activity.isFinishing && !activity.isDestroyed) {
                activity.finish()
            }
        }
        inst.waitForIdleSync()
    }

    fun runShell(
        ua: UiAutomation,
        command: String,
    ) {
        try {
            ua.executeShellCommand(command).close()
        } catch (_: SecurityException) {
            // Command not grantable/permitted on this build; assertions handle it honestly.
        } catch (_: IOException) {
            // Shell pipe failed; assertions surface any real block.
        }
    }
}
