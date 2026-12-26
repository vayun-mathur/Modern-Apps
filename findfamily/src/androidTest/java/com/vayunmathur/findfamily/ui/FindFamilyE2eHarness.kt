package com.vayunmathur.findfamily.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.findfamily.data.Coord
import com.vayunmathur.findfamily.data.FindFamilyRepository
import com.vayunmathur.findfamily.data.LocationSource
import com.vayunmathur.findfamily.data.LocationValue
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.TemporaryLink
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.data.Waypoint
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Shared UiAutomator + Room harness for `:findfamily` E2E tests.
 *
 * Dismisses auto-pushed `MissingFeaturesDialog` (common on headless emulators
 * lacking Network Location / Geocoder) or `FirstRunSheet` when requested so
 * every test reaches the live `MainPage` host deterministically.
 */
internal class FindFamilyE2eHarness {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice = UiDevice.getInstance(instrumentation)
    val targetContext: Context = instrumentation.targetContext
    val packageName: String = targetContext.packageName
    val repository: FindFamilyRepository get() = FindFamilyRepository.get(targetContext)

    fun grantAllPermissions() {
        val ua: UiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $packageName $p").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (cmd in SPECIAL_ACCESS_COMMANDS) {
            try {
                ua.executeShellCommand(cmd.format(packageName)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    fun launch(dismissAutoDialogs: Boolean = true) {
        grantAllPermissions()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        if (dismissAutoDialogs) {
            dismissStartupOverlaysIfPresent()
        }
    }

    fun launchDeepLink(uriString: String) {
        grantAllPermissions()
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
                setClassName(packageName, "com.vayunmathur.findfamily.MainActivity")
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    fun dismissStartupOverlaysIfPresent() {
        val deadline = SystemClock.uptimeMillis() + 6_000L
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (device.findObject(By.text(MISSING_FEATURES_TITLE)) != null) {
                clickTextIfPresent("OK", SHORT_TIMEOUT_MS)
                continue
            }
            if (device.findObject(By.text(FIRST_RUN_TITLE)) != null) {
                clickTextIfPresent("Later", SHORT_TIMEOUT_MS)
                continue
            }
            if (isHomeReady()) return
            SystemClock.sleep(POLL_MS)
        }
    }

    private fun isHomeReady(): Boolean =
        device.findObject(By.desc(FAB_OPEN_DESC)) != null ||
            device.findObject(By.text(EMPTY_FAMILY_TEXT)) != null ||
            device.findObject(By.text(SAVED_PLACES_HEADER)) != null ||
            device.findObject(By.text("Me")) != null

    /** Waits until `Route.Loading` resolves into the live `MainPage` / `FamilyListSheet` surface. */
    fun waitHome(
        vararg extraMarkers: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (device.findObject(By.text(MISSING_FEATURES_TITLE)) != null) {
                clickTextIfPresent("OK", SHORT_TIMEOUT_MS)
                continue
            }
            if (device.findObject(By.text(FIRST_RUN_TITLE)) != null) {
                clickTextIfPresent("Later", SHORT_TIMEOUT_MS)
                continue
            }
            if (isHomeReady()) return
            for (marker in extraMarkers) {
                if (device.findObject(By.text(marker)) != null) return
            }
            SystemClock.sleep(POLL_MS)
        }
        throw AssertionError("FindFamily home never resolved past Route.Loading")
    }

    fun openAddMenu() {
        if (device.findObject(By.desc(FAB_CLOSE_DESC)) != null) return
        val opened = clickDescIfPresent(FAB_OPEN_DESC, 8_000L) || clickDescIfPresent("Add", 3_000L)
        assertTrue("add menu FAB never opened", opened)
    }

    fun openAddMenuItem(item: String) {
        if (device.findObject(By.text(item)) == null) {
            openAddMenu()
        }
        clickText(item)
    }

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    fun waitFind(
        selector: BySelector,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val found =
                try {
                    device.findObject(selector)
                } catch (_: StaleObjectException) {
                    null
                }
            if (found != null) return found
            SystemClock.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        return try {
            device.findObject(selector)
        } catch (_: StaleObjectException) {
            null
        }
    }

    /**
     * Checks enabled state on [node] and its clickable ancestor container because
     * Material3 Button/IconButton puts `enabled = false` on the outer clickable node.
     */
    fun isControlEnabled(node: UiObject2?): Boolean {
        var current: UiObject2? = node ?: return false
        while (current != null) {
            if (!current.isEnabled) return false
            if (current.isClickable) return true
            current = current.parent
        }
        return true
    }

    fun isImeVisible(): Boolean =
        instrumentation.uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }

    fun dismissImeIfOpen() {
        if (isImeVisible()) {
            device.pressBack()
            SystemClock.sleep(300L)
        }
    }

    fun waitText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitFind(By.text(text), timeoutMs)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    fun waitTextContains(
        substring: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitFind(By.textContains(substring), timeoutMs)
        assertNotNull("never appeared (contains): $substring", obj)
        return obj!!
    }

    fun waitDesc(
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitFind(By.pkg(packageName).desc(desc), timeoutMs)
        assertNotNull("never appeared desc: $desc", obj)
        return obj!!
    }

    fun waitAny(
        vararg texts: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (t in texts) {
                if (device.findObject(By.text(t)) != null) return t
            }
            SystemClock.sleep(POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun clickText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val obj = waitText(text, timeoutMs)
        val clickable = waitFind(By.clickable(true).hasDescendant(By.text(text)), SHORT_TIMEOUT_MS)
        if (clickable != null) {
            clickable.click()
        } else {
            val b = obj.visibleBounds
            device.click(b.centerX(), b.centerY())
        }
        SystemClock.sleep(SETTLE_MS)
    }

    fun clickDesc(
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val obj = waitDesc(desc, timeoutMs)
        val clickable =
            waitFind(By.pkg(packageName).clickable(true).hasDescendant(By.desc(desc)), SHORT_TIMEOUT_MS)
        if (clickable != null) {
            clickable.click()
        } else {
            obj.click()
        }
        SystemClock.sleep(SETTLE_MS)
    }

    fun clickTextIfPresent(
        text: String,
        waitMs: Long = SHORT_TIMEOUT_MS,
    ): Boolean {
        val obj = waitFind(By.text(text), waitMs) ?: return false
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        SystemClock.sleep(SETTLE_MS)
        return true
    }

    fun clickDescIfPresent(
        desc: String,
        waitMs: Long = SHORT_TIMEOUT_MS,
    ): Boolean {
        val obj = waitFind(By.pkg(packageName).desc(desc), waitMs) ?: return false
        obj.click()
        SystemClock.sleep(SETTLE_MS)
        return true
    }

    fun fillField(
        index: Int,
        value: String,
    ) {
        clearAccessibilityCache()
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("no edit fields", fields)
        assertTrue("missing field $index of ${fields!!.size}", fields.size > index)
        fields[index].click()
        fields[index].text = value
        SystemClock.sleep(350L)
        dismissImeIfOpen()
    }

    fun swipeSheetUp() {
        device.swipe(
            device.displayWidth / 2,
            (device.displayHeight * 0.85).toInt(),
            device.displayWidth / 2,
            (device.displayHeight * 0.30).toInt(),
            24,
        )
        SystemClock.sleep(450L)
    }

    fun scrollToText(
        text: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        clearAccessibilityCache()
        device.findObject(By.text(text))?.let { return it }
        repeat(maxSwipes) {
            swipeSheetUp()
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
        }
        return waitText(text, SHORT_TIMEOUT_MS)
    }

    fun scrollToTextContains(
        substring: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        clearAccessibilityCache()
        device.findObject(By.textContains(substring))?.let { return it }
        repeat(maxSwipes) {
            swipeSheetUp()
            clearAccessibilityCache()
            device.findObject(By.textContains(substring))?.let { return it }
        }
        return waitTextContains(substring, SHORT_TIMEOUT_MS)
    }

    fun waitForCondition(
        timeoutMs: Long = TIMEOUT_MS,
        predicate: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val ok =
                try {
                    predicate()
                } catch (_: StaleObjectException) {
                    false
                }
            if (ok) return true
            SystemClock.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        return try {
            predicate()
        } catch (_: StaleObjectException) {
            false
        }
    }

    suspend fun seedUser(
        name: String,
        locationName: String = "Unknown Location",
        requestStatus: RequestStatus = RequestStatus.MUTUAL_CONNECTION,
        id: Long = 0L,
        sendingEnabled: Boolean = true,
    ): Long =
        repository.upsertUser(
            User(
                name = name,
                photo = null,
                locationName = locationName,
                sendingEnabled = sendingEnabled,
                requestStatus = requestStatus,
                lastLocationChangeTime = FIXED_EPOCH_INSTANT,
                id = id,
            ),
        )

    suspend fun seedLocation(
        userId: Long,
        coord: Coord = Coord(37.4220, -122.0841),
        battery: Float = 85f,
        speed: Float = 0f,
        source: LocationSource = LocationSource.LIVE,
        // FIXTURE RELATIVE-TIME EXCEPTION: FindFamilyViewModel trims LocationValue rows older than 7 days against Clock.System.now() on startup
        timestamp: Instant = Clock.System.now() - 5.minutes,
        reportedAt: Instant = timestamp,
    ): Long =
        repository.upsertLocation(
            LocationValue(
                userid = userId,
                coord = coord,
                speed = speed,
                acc = 8f,
                timestamp = timestamp,
                battery = battery,
                reportedAt = reportedAt,
                source = source,
            ),
        )

    suspend fun seedWaypoint(
        name: String,
        range: Double = 100.0,
        coord: Coord = Coord(37.4220, -122.0841),
    ): Long =
        repository.waypointStore.upsert(
            Waypoint(name = name, range = range, coord = coord),
        )

    suspend fun seedTemporaryLink(
        id: Long,
        name: String,
        deleteAt: Instant,
    ): Long =
        repository.temporaryLinkStore.upsert(
            TemporaryLink(
                name = name,
                deleteAt = deleteAt,
                pqcPublicKey = "E2E_FIXED_PQC_PUBLIC_KEY",
                pqcSeed = "E2E_FIXED_PQC_SEED_32_BYTES_0000",
                id = id,
            ),
        )

    suspend fun deleteUsersNamed(vararg names: String) {
        val set = names.toSet()
        repository.getAllUsers().filter { it.name in set }.forEach { repository.deleteUser(it) }
    }

    suspend fun deleteUsersById(vararg ids: Long) {
        val set = ids.toSet()
        repository.getAllUsers().filter { it.id in set }.forEach { repository.deleteUser(it) }
    }

    suspend fun deleteWaypointsNamed(vararg names: String) {
        val set = names.toSet()
        repository.waypointStore
            .getAll()
            .filter { it.name in set }
            .forEach { repository.waypointStore.delete(it) }
    }

    suspend fun deleteLinksNamed(vararg names: String) {
        val set = names.toSet()
        repository.temporaryLinks.first().filter { it.name in set }.forEach {
            repository.temporaryLinkStore.delete(it)
        }
    }

    companion object {
        const val TIMEOUT_MS = 25_000L
        const val GATE_TIMEOUT_MS = 5_000L
        const val SHORT_TIMEOUT_MS = 3_500L
        const val POLL_MS = 250L
        const val SETTLE_MS = 550L

        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        const val MISSING_FEATURES_TITLE = "Required Features Disabled"
        const val FIRST_RUN_TITLE = "Share location with family"
        const val EMPTY_FAMILY_TEXT = "No family yet. Tap + to add a person."
        const val SAVED_PLACES_HEADER = "Saved Places"
        const val FAB_OPEN_DESC = "Open add menu"
        const val FAB_CLOSE_DESC = "Close add menu"
        const val EDIT_TEXT = "android.widget.EditText"

        // Deterministic fixed epoch timestamps for all test fixtures.
        val FIXED_EPOCH_INSTANT: Instant = Instant.fromEpochSeconds(1_760_000_000L)
        val PAST_EXPIRY_INSTANT: Instant = Instant.fromEpochSeconds(1_700_000_000L)
        val FUTURE_EXPIRY_INSTANT: Instant = Instant.fromEpochSeconds(4_102_444_800L)

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
