package com.vayunmathur.networklocation.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared UiAutomator, shell, permission, and launch helpers for `:networklocation`
 * instrumentation tests.
 *
 * Uses `UiDevice` polling rather than `compose-test` because Compose's Espresso idle-sync
 * reflects on hidden `InputManager` APIs absent on current Android releases. Selectors for
 * Compose nodes wrapped in `semantics(mergeDescendants = true)` (`FileProgressItem`, `FixCard`,
 * `GeocodeCard`) use substring matching (`By.textContains`) so merged AccessibilityNodeInfo text
 * never breaks exact-text lookups.
 */
internal object NetworkLocationE2eHarness {
    const val TIMEOUT_MS = 20_000L
    const val GATE_MS = 5_000L
    const val POLL_INTERVAL_MS = 200L
    const val SETTLE_MS = 500L
    const val AIRPLANE_TIMEOUT_MS = 5_000L

    const val APP_TITLE = "Network Location"
    const val GATE_TITLE = "Grant Required Permissions"
    const val OFFLINE_TITLE = "Offline databases"
    const val OFFLINE_SUMMARY = "Downloads over Wi-Fi for offline location and geocoding."
    const val ALL_INSTALLED = "All databases installed."
    const val DB_GEOCODER = "Offline geocoder"
    const val DB_WIFI = "Wi-Fi beacon store"
    const val DB_CELL = "Cell beacon store"
    const val DOWNLOAD_BUTTON = "Download offline databases"
    const val DOWNLOADING_BUTTON = "Downloading over Wi-Fi…"
    const val DOWNLOAD_FAILED = "Download failed."
    const val START_FAILED = "Could not start offline database download."
    const val RETRY_BUTTON = "Retry download"
    const val ROW_STATUS_DOWNLOADING = "Downloading"
    const val ROW_STATUS_COMPLETED = "Completed"
    const val PERCENT_ZERO = "0.0%"
    const val PERCENT_FULL = "100.0%"

    const val LIVE_CHECK_TITLE = "Live check"
    const val LOCATION_PERMISSION_NEEDED = "Location permission needed for live status."
    const val PROVIDER_GPS = "GPS"
    const val PROVIDER_NETWORK = "Network location"
    const val PROVIDER_GEOCODER = "Offline geocoder"
    const val WAITING_FOR_GPS = "Waiting for GPS fix…"
    const val WAITING_FOR_NETWORK = "Waiting for network fix…"
    const val GEOCODER_WAITING = "Waiting for GPS."
    const val GEOCODER_LOOKING = "Looking up…"
    const val GEOCODER_NO_MATCH = "No nearby address."
    const val GEOCODER_FAILED_PREFIX = "Lookup failed:"

    const val AIRPLANE_GET = "settings get global airplane_mode_on"

    private const val INSTALL_LOCATION_PROVIDER = "android.permission.INSTALL_LOCATION_PROVIDER"
    private const val QUICK_FIND_MS = 3_000L
    private const val SWIPE_STEPS = 16
    private const val PARENT_WALK_DEPTH = 4

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun instrumentation(): Instrumentation = InstrumentationRegistry.getInstrumentation()

    fun device(): UiDevice = UiDevice.getInstance(instrumentation())

    fun targetContext(): Context = instrumentation().targetContext

    fun packageName(): String = targetContext().packageName

    fun hasInstallLocationProvider(context: Context = targetContext()): Boolean =
        context.checkSelfPermission(INSTALL_LOCATION_PROVIDER) == PackageManager.PERMISSION_GRANTED

    fun grantAllRuntimePermissions(
        uiAutomation: UiAutomation = instrumentation().uiAutomation,
        packageManager: PackageManager = targetContext().packageManager,
        packageName: String = packageName(),
    ) {
        val info =
            try {
                packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            runShellBestEffort(uiAutomation, "pm grant $packageName $permission")
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            runShellBestEffort(uiAutomation, command.format(packageName))
        }
    }

    fun launchMainActivity(
        grantPermissions: Boolean = true,
        clearTask: Boolean = true,
    ): UiDevice {
        val inst = instrumentation()
        val device = UiDevice.getInstance(inst)
        val ctx = inst.targetContext
        val pkg = ctx.packageName
        if (grantPermissions) {
            grantAllRuntimePermissions(inst.uiAutomation, ctx.packageManager, pkg)
        }
        val flags =
            if (clearTask) {
                Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK
            } else {
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            }
        val intent =
            Intent()
                .setComponent(ComponentName(pkg, "$pkg.MainActivity"))
                .addFlags(flags)
        ctx.startActivity(intent)
        if (grantPermissions) {
            assertNull(
                "permission gate is showing; grants did not clear it",
                device.wait(Until.findObject(By.text(GATE_TITLE)), GATE_MS),
            )
        }
        return device
    }

    fun setAirplaneMode(on: Boolean) {
        val ua = instrumentation().uiAutomation
        val cmdMode = if (on) "enable" else "disable"
        val value = if (on) "1" else "0"
        runShellBestEffort(ua, "cmd connectivity airplane-mode $cmdMode")
        runShellBestEffort(ua, "settings put global airplane_mode_on $value")
        runShellBestEffort(ua, "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state $on")
        val deadline = SystemClock.uptimeMillis() + AIRPLANE_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            if (readShell(ua, AIRPLANE_GET).trim() == value) {
                SystemClock.sleep(SETTLE_MS)
                return
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
    }

    fun restoreAirplaneModeOffBestEffort() {
        try {
            setAirplaneMode(on = false)
        } catch (_: SecurityException) {
            // Best-effort cleanup when shell access is unavailable.
        } catch (_: IOException) {
            // Best-effort cleanup when shell pipe fails.
        }
    }

    fun restoreNaturalOrientationBestEffort(device: UiDevice = device()) {
        try {
            device.setOrientationNatural()
            device.unfreezeRotation()
            SystemClock.sleep(SETTLE_MS)
        } catch (_: RuntimeException) {
            // Best-effort cleanup so orientation never leaks across tests.
        }
    }

    fun readShell(
        uiAutomation: UiAutomation = instrumentation().uiAutomation,
        command: String,
    ): String {
        val fd: ParcelFileDescriptor = uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
            input.readBytes().decodeToString()
        }
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val found = device.wait(Until.findObject(By.text(text)), timeoutMs)
        return checkNotNull(found) { "never appeared (exact): $text" }
    }

    fun waitTextContains(
        device: UiDevice,
        substring: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val found = device.wait(Until.findObject(By.textContains(substring)), timeoutMs)
        return checkNotNull(found) { "never appeared (contains): $substring" }
    }

    fun waitTextWithScroll(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val quick = device.wait(Until.findObject(By.text(text)), QUICK_FIND_MS)
        if (quick != null) return quick
        swipeDownOnce(device)
        return waitText(device, text, timeoutMs)
    }

    fun waitAnyText(
        device: UiDevice,
        vararg texts: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            for (candidate in texts) {
                if (device.findObject(By.text(candidate)) != null) return candidate
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        throw AssertionError("none appeared (exact): ${texts.joinToString()}")
    }

    /**
     * Verifies a merged-semantics row or card (`FileProgressItem`, `FixCard`, `GeocodeCard`)
     * contains [anchor] along with every [requiredParts]. Depending on Compose/Android
     * accessibility versions, `semantics(mergeDescendants = true)` either concatenates child
     * text onto one node or groups child `TextView`s under a single container `View`; inspecting
     * the enclosing non-scrollable container keeps every assertion strictly scoped to that row/card.
     */
    fun assertMergedGroupContains(
        device: UiDevice,
        anchor: String,
        vararg requiredParts: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var lastSeenText = ""
        while (SystemClock.uptimeMillis() < deadline) {
            val nodes = device.findObjects(By.textContains(anchor))
            for (node in nodes) {
                val text =
                    try {
                        mergedContainerText(node)
                    } catch (_: StaleObjectException) {
                        continue
                    }
                lastSeenText = text
                if (requiredParts.all { part -> text.contains(part) }) return text
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        throw AssertionError(
            "merged group for '$anchor' never matched [${requiredParts.joinToString()}]; last='$lastSeenText'",
        )
    }

    /**
     * Verifies a merged-semantics card contains [anchor] and satisfies [predicate].
     */
    fun assertMergedCardMatches(
        device: UiDevice,
        anchor: String,
        description: String,
        timeoutMs: Long = TIMEOUT_MS,
        predicate: (String) -> Boolean,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var lastSeenText = ""
        while (SystemClock.uptimeMillis() < deadline) {
            val nodes = device.findObjects(By.textContains(anchor))
            for (node in nodes) {
                val text =
                    try {
                        mergedContainerText(node)
                    } catch (_: StaleObjectException) {
                        continue
                    }
                lastSeenText = text
                if (predicate(text)) return text
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        throw AssertionError("card '$anchor' never satisfied $description; last='$lastSeenText'")
    }

    private fun mergedContainerText(anchorNode: UiObject2): String {
        val own = anchorNode.text.orEmpty()
        val parent = anchorNode.parent ?: return own
        if (parent.isScrollable || parent.className == "android.widget.ScrollView") return own
        val parts = mutableListOf<String>()
        collectNodeTexts(parent, parts)
        return if (parts.isEmpty()) own else parts.joinToString("\n")
    }

    private fun collectNodeTexts(
        node: UiObject2,
        out: MutableList<String>,
    ) {
        node.text?.takeIf { it.isNotEmpty() }?.let(out::add)
        for (child in node.children) {
            collectNodeTexts(child, out)
        }
    }

    fun waitGone(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (device.findObject(By.text(text)) == null) return
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        throw AssertionError("expected text to disappear, still visible: $text")
    }

    fun isNodeOrClickableParentEnabled(node: UiObject2): Boolean {
        if (!node.isEnabled) return false
        var cursor: UiObject2? = node
        repeat(PARENT_WALK_DEPTH) {
            val current = cursor ?: return true
            if (current.isClickable) return current.isEnabled
            cursor = current.parent
        }
        return node.isEnabled
    }

    fun clickButton(
        device: UiDevice,
        label: String,
    ) {
        val node = waitTextWithScroll(device, label)
        assertTrue("expected button '$label' to be enabled before click", isNodeOrClickableParentEnabled(node))
        val bounds = node.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        SystemClock.sleep(SETTLE_MS)
    }

    fun swipeDownOnce(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 3) / 4
        val endY = device.displayHeight / 4
        device.swipe(x, startY, x, endY, SWIPE_STEPS)
        SystemClock.sleep(SETTLE_MS)
    }

    private fun runShellBestEffort(
        uiAutomation: UiAutomation,
        command: String,
    ) {
        try {
            uiAutomation.executeShellCommand(command).close()
        } catch (_: SecurityException) {
            // Privileged/signature permission or protected broadcast unavailable to shell.
        } catch (_: IOException) {
            // Shell pipe failed; downstream state assertions report any real failure.
        }
    }
}
